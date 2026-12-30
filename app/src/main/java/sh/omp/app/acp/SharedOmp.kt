package sh.omp.app.acp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
 * The conversation must be closed in any other omp meanwhile. Whoever spawns one must [stop] it: it shares from
 * the start, before its link is known.
 */
internal class SharedOmp private constructor(private val process: Process) {
    val alive get() = process.isAlive

    /** Returns once omp is gone and the conversation can be opened again. */
    suspend fun stop() = withContext(Dispatchers.IO) {
        process.destroy()
        if (!process.waitFor(END_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly()
        // `script` leaves at once; omp, which it ran, may still be saving.
        delay(SETTLE_MS)
    }

    /** The address of omp's web page for guests, once the relay has the room. */
    suspend fun link(
        environment: Environment, folder: File, session: String, view: Boolean, variables: Map<String, String>,
    ): String = withContext(Dispatchers.IO) {
        val omp = environment.binary("omp").path
        suspend fun ask(vararg args: String): JsonObject? {
            val said = answerOf(environment.process(listOf(omp, "collab") + args, folder, variables).redirectError(File("/dev/null")).start(), ANSWER_MS) ?: return null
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
            return@withContext ask(*listOfNotNull("link", id, "--json", "--view".takeIf { view }).toTypedArray())?.string("url") ?: continue
        }
        throw IOException(say("collab.no_answer"))
    }

    companion object {
        private const val START_MS = 45_000L
        private const val LOOK_MS = 1_000L
        private const val ANSWER_MS = 15_000L
        private const val END_SECONDS = 10L
        private const val SETTLE_MS = 2_500L

        /** [command] is the omp command line, with settings that turn sharing on. */
        fun spawn(environment: Environment, command: List<String>, folder: File, variables: Map<String, String>) = SharedOmp(
            // omp draws only into a terminal, which `script` makes.
            environment.process(listOf(environment.binary("script").path, "-qfec", terminalCommand(command), "/dev/null"), folder, variables)
                .redirectErrorStream(true).redirectOutput(File("/dev/null")).start(),
        )
    }
}

/**
 * What [process] printed, or null if it did not end within [limit] ms. It is looked at rather than read to its end:
 * a blocked read cannot be cancelled, and whoever ends the sharing waits for this. Only for answers that fit in a pipe.
 */
internal suspend fun answerOf(process: Process, limit: Long): String? = try {
    withTimeoutOrNull(limit) {
        while (process.isAlive) delay(50)
        process.inputStream.bufferedReader().readText()
    }
} finally {
    process.destroyForcibly()
}

/** One shell line that gives the terminal a size and runs [command] in place of the shell. */
internal fun terminalCommand(command: List<String>) = "stty cols 100 rows 40; exec " + command.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }
