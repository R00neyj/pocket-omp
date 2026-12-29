package sh.omp.app.acp

import sh.omp.app.i18n.say
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.omp.app.env.Environment
import java.io.IOException

/** Reads what `omp login` prints. Prompts are the text it leaves without a line break. */
class LoginOutput {
    sealed interface Event
    data class Providers(val names: List<String>) : Event
    data class Url(val url: String) : Event
    data class Question(val text: String) : Event
    data class Message(val text: String) : Event

    private val partial = StringBuilder()
    private val choices = ArrayList<String>()
    private var urlNext = false

    fun feed(chunk: String): List<Event> {
        val events = ArrayList<Event>()
        for (c in chunk) if (c == '\n') line(partial.toString().also { partial.clear() }, events) else partial.append(c)
        if (partial.endsWith(": ")) {
            val prompt = partial.toString().trim().removeSuffix(":")
            partial.clear()
            events += if (choices.isNotEmpty()) Providers(choices.toList()).also { choices.clear() } else Question(prompt)
        }
        return events
    }

    private fun line(raw: String, events: MutableList<Event>) {
        val text = raw.replace(ANSI, "").trim()
        val choice = CHOICE.matchEntire(text)
        when {
            text.isEmpty() || text == "Select a provider:" || text.startsWith("Local shortcut") -> Unit
            text == "Open this URL in your browser:" -> urlNext = true
            urlNext -> {
                urlNext = false
                events += Url(text)
            }
            choice != null -> choices += choice.groupValues[1]
            else -> events += Message(text)
        }
    }

    private companion object {
        val ANSI = Regex("\u001B\\[[0-9;]*m")
        val CHOICE = Regex("\\d+\\. (.+)")
    }
}

/**
 * Signs in to model providers by driving `omp login`. ACP cannot do it, and omp's RPC mode does not
 * start until some provider is already signed in. Main thread only.
 */
class OmpLogin(
    private val scope: CoroutineScope,
    private val environment: Environment,
    private val openUrl: (String) -> Unit,
    private val onSignedIn: () -> Unit,
) {
    var providers by mutableStateOf<List<String>?>(null)
        private set
    var question by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var url by mutableStateOf<String?>(null)
        private set
    var chosen by mutableStateOf<String?>(null)
        private set

    private var process: Process? = null

    fun open() {
        close()
        message = null
        scope.launch {
            try {
                val started = withContext(Dispatchers.IO) {
                    environment.process(listOf(environment.binary("omp").path, "login"), environment.projects).redirectErrorStream(true).start()
                }
                process = started
                Thread({ read(started) }, "login-reader").apply { isDaemon = true }.start()
            } catch (e: IOException) {
                message = e.message
            }
        }
    }

    fun close() {
        process?.destroy()
        process = null
        providers = null
        question = null
        url = null
        chosen = null
    }

    fun login(index: Int) {
        chosen = providers?.get(index)
        send("${index + 1}")
    }

    fun answer(value: String) {
        question = null
        send(value)
    }

    fun openAgain() {
        url?.let(openUrl)
    }

    private fun send(line: String) {
        val output = process?.outputStream ?: return
        scope.launch(Dispatchers.IO) {
            try {
                output.write("$line\n".toByteArray())
                output.flush()
            } catch (_: IOException) {
                // The reader reports the exit.
            }
        }
    }

    private fun read(source: Process) {
        val output = LoginOutput()
        try {
            val reader = source.inputStream.reader()
            val buffer = CharArray(4096)
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                val events = output.feed(String(buffer, 0, count))
                scope.launch { if (process === source) events.forEach(::handle) }
            }
        } catch (_: IOException) {
            // Closed with the process.
        }
        val ok = source.waitFor() == 0
        scope.launch {
            if (process !== source) return@launch
            val name = chosen
            close()
            if (ok) {
                message = say("ai.done", "name" to name.orEmpty())
                onSignedIn()
            }
        }
    }

    private fun handle(event: LoginOutput.Event) {
        when (event) {
            is LoginOutput.Providers -> providers = event.names
            is LoginOutput.Question -> question = event.text
            is LoginOutput.Url -> {
                url = event.url
                openUrl(event.url)
            }
            is LoginOutput.Message -> {
                // Output after a prompt means the flow went on without it.
                question = null
                message = event.text
            }
        }
    }
}
