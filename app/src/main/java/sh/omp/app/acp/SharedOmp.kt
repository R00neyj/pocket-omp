package sh.omp.app.acp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import sh.omp.app.env.Environment
import sh.omp.app.i18n.say
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * A terminal omp nobody looks at, holding one conversation and sharing it the way omp does on a computer
 * (`collab.autoStart`). The process shares nothing else: omp's sharing would show every conversation of its process.
 * The conversation must be closed in any other omp meanwhile.
 */
internal class SharedOmp private constructor(private val process: Process, /** Opens omp's web page for guests. */ val link: String) {
    val alive get() = process.isAlive

    /** Returns once omp is gone and the conversation can be opened again. */
    suspend fun stop() = withContext(Dispatchers.IO) { end(process) }

    companion object {
        private const val START_MS = 45_000L
        private const val LOOK_MS = 1_000L
        private const val END_SECONDS = 10L

        private fun end(process: Process) {
            process.destroy()
            if (!process.waitFor(END_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly()
        }

        /** [command] is the omp command line; [settings] turns sharing on. */
        suspend fun start(
            environment: Environment, command: List<String>, folder: File, session: String, view: Boolean, variables: Map<String, String>,
        ): SharedOmp = withContext(Dispatchers.IO) {
            // omp draws only into a terminal, which `script` makes.
            val process = environment.process(listOf(environment.binary("script").path, "-qfec", terminalCommand(command), "/dev/null"), folder, variables)
                .redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
            var started = false
            try {
                val omp = environment.binary("omp").path
                fun ask(vararg args: String): JsonObject? {
                    val answer = environment.process(listOf(omp, "collab") + args, folder, variables).redirectError(File("/dev/null")).start()
                    val said = answer.inputStream.bufferedReader().readText()
                    answer.waitFor()
                    return try {
                        Json.parseToJsonElement(said) as? JsonObject
                    } catch (_: SerializationException) {
                        null
                    }
                }
                val until = System.currentTimeMillis() + START_MS
                while (process.isAlive && System.currentTimeMillis() < until) {
                    delay(LOOK_MS)
                    val host = ask("list", "--json")?.objects("hosts")?.firstOrNull { it.string("sessionId") == session && it.bool("relayConnected") == true } ?: continue
                    val id = host.string("instanceId") ?: continue
                    val link = ask(*listOfNotNull("link", id, "--json", "--view".takeIf { view }).toTypedArray())?.string("url") ?: continue
                    started = true
                    return@withContext SharedOmp(process, link)
                }
                throw IOException(say("collab.no_answer"))
            } finally {
                if (!started) end(process)
            }
        }
    }
}

/** One shell line that gives the terminal a size and runs [command] in place of the shell. */
internal fun terminalCommand(command: List<String>) = "stty cols 100 rows 40; exec " + command.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }
