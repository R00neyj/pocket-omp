package sh.omp.app.acp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import sh.omp.app.env.Agy
import sh.omp.app.env.Environment
import sh.omp.app.i18n.say
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Signs in to Google by driving `agy acp --login`: it prints an address, waits for the code of the page that
 * address ends on, and exits with 0. agy keeps the token; the app never sees it. Main thread only.
 */
class AgyLogin(
    private val scope: CoroutineScope,
    private val environment: Environment,
    private val agy: Agy,
    private val openUrl: (String) -> Unit,
    /** Another account, or none, is signed in from now on. */
    private val onChange: () -> Unit,
) {
    /** Whether an account is signed in, by agy's own word; null while that is not known. */
    var signedIn by mutableStateOf<Boolean?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var url by mutableStateOf<String?>(null)
        private set
    /** The code is being waited for. */
    var asking by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var running by mutableStateOf(false)
        private set

    private var process: Process? = null

    fun open() {
        close()
        message = null
        running = true
        scope.launch {
            try {
                val started = withContext(Dispatchers.IO) {
                    environment.process(listOf(agy.binary.path, "acp", "--login"), environment.projects, AGY_VARIABLES).redirectErrorStream(true).start()
                }
                process = started
                Thread({ read(started) }, "agy-login-reader").apply { isDaemon = true }.start()
            } catch (e: IOException) {
                running = false
                message = e.message
            }
        }
    }

    fun check() {
        checking = true
        scope.launch {
            try {
                look()
            } finally {
                checking = false
            }
        }
    }

    private suspend fun look() {
        signedIn = when (ask("login", "--status")) {
            0 -> true
            1 -> false
            else -> null
        }
    }

    /** agy forgets the account itself. Leaving the page does not stop it halfway. */
    fun signOut() {
        message = null
        scope.launch {
            withContext(NonCancellable) {
                val ok = ask("logout") == 0
                look()
                if (ok) onChange() else message = say("agy.logout_failed")
            }
        }
    }

    /** How a short command of agy's ended; null when it did not end by itself. */
    private suspend fun ask(vararg command: String): Int? = withContext(Dispatchers.IO) {
        try {
            val asked = environment.process(listOf(agy.binary.path) + command, environment.projects, AGY_VARIABLES)
                .redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
            try {
                asked.outputStream.close()
                if (runInterruptible { asked.waitFor(ASK_SECONDS, TimeUnit.SECONDS) }) asked.exitValue() else null
            } finally {
                asked.destroy()
            }
        } catch (_: IOException) {
            null
        }
    }

    fun close() {
        process?.destroy()
        process = null
        url = null
        asking = false
        running = false
    }

    fun answer(code: String) {
        asking = false
        val output = process?.outputStream ?: return
        scope.launch(Dispatchers.IO) {
            try {
                output.write("$code\n".toByteArray())
                output.flush()
            } catch (_: IOException) {
                // The reader reports the exit.
            }
        }
    }

    fun openAgain() {
        url?.let(openUrl)
    }

    private fun read(source: Process) {
        var last = ""
        try {
            source.inputStream.bufferedReader().forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                last = line.trim()
                val found = URL_IN_LINE.find(line)?.value ?: return@forEachLine
                scope.launch {
                    if (process !== source || url != null) return@launch
                    url = found
                    asking = true
                    openUrl(found)
                }
            }
        } catch (_: IOException) {
            // Closed with the process.
        }
        val ok = source.waitFor() == 0
        scope.launch {
            if (process !== source) return@launch
            close()
            message = if (ok) say("ai.done", "name" to "Antigravity") else listOf(say("agy.login_failed"), last).filter { it.isNotEmpty() }.joinToString("\n")
            if (ok) {
                signedIn = true
                onChange()
            }
        }
    }

    private companion object {
        const val ASK_SECONDS = 20L
        val URL_IN_LINE = Regex("https://[^\\s\\u001B]+")
    }
}
