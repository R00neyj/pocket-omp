package sh.omp.app.acp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.omp.app.env.Agy
import sh.omp.app.env.Environment
import sh.omp.app.i18n.say
import java.io.IOException

/**
 * Signs in to Google by driving `agy acp --login`: it prints an address, waits for the code of the page that
 * address ends on, and exits with 0. agy keeps the token; the app never sees it. Main thread only.
 */
class AgyLogin(
    private val scope: CoroutineScope,
    private val environment: Environment,
    private val agy: Agy,
    private val openUrl: (String) -> Unit,
    private val onSignedIn: () -> Unit,
) {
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
            if (ok) onSignedIn()
        }
    }

    private companion object {
        val URL_IN_LINE = Regex("https://[^\\s\\u001B]+")
    }
}
