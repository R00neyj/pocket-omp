package sh.omp.app.env

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A model as omp writes it in settings: `provider/model`, optionally followed by `:effort`. */
data class Selector(val model: String, val effort: String? = null) {
    override fun toString() = if (effort == null) model else "$model:$effort"

    companion object {
        private val EFFORTS = setOf("off", "minimal", "low", "medium", "high", "xhigh", "max", "auto", "inherit")

        /** A model id may contain ':' itself, so only a known effort is split off. */
        fun parse(text: String): Selector {
            val at = text.lastIndexOf(':')
            val effort = if (at > 0) text.substring(at + 1) else null
            return if (effort in EFFORTS) Selector(text.substring(0, at), effort) else Selector(text)
        }
    }
}

/** omp's own settings, read and written only through `omp config`. Failures throw [IOException] with omp's words. */
class OmpConfig(private val environment: Environment) {
    suspend fun get(key: String): JsonElement? = Json.parseToJsonElement(run("get", key, "--json")).jsonObject["value"]

    /** Sets or, with a null [value], removes one entry of the record [key] and returns the new record. */
    suspend fun put(key: String, entry: String, value: String?): JsonObject = lock.withLock {
        // The whole record is written back, so entries this app does not know about have to be carried over.
        val current = get(key) as? JsonObject ?: JsonObject(emptyMap())
        val next = JsonObject(if (value == null) current - entry else current + (entry to JsonPrimitive(value)))
        if (next.isEmpty()) reset(key) else set(key, next)
        next
    }

    private suspend fun set(key: String, value: JsonObject) {
        run("set", key, value.toString())
    }

    private suspend fun reset(key: String) {
        run("reset", key)
    }

    private suspend fun run(vararg arguments: String): String = withContext(Dispatchers.IO) {
        val temporary = File(environment.prefix, "tmp").apply { mkdirs() }
        // Files instead of pipes: a full pipe would stall omp while this waits for it to end.
        val output = File.createTempFile("config", ".out", temporary)
        val errors = File.createTempFile("config", ".err", temporary)
        try {
            val process = environment.process(listOf(environment.binary("omp").path, "config") + arguments, environment.projects)
                .redirectOutput(output).redirectError(errors).start()
            try {
                process.outputStream.close()
                if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) throw IOException("omp config: timeout")
                if (process.exitValue() != 0) {
                    throw IOException(errors.readText().ifBlank { output.readText() }.trim().ifEmpty { "omp config: ${process.exitValue()}" })
                }
                output.readText()
            } finally {
                process.destroyForcibly()
            }
        } finally {
            output.delete()
            errors.delete()
        }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 20L
        val lock = Mutex()
    }
}
