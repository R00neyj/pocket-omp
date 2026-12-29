package sh.omp.app.env

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

/**
 * One setting of `omp config list`. A null [value] is unset, unless [hidden]: a credential that is set is
 * never held here. [choices] is filled for enums only.
 */
data class OmpSetting(
    val key: String,
    val type: String,
    val description: String,
    val value: JsonElement?,
    val choices: List<String>,
    val group: String,
    val hidden: Boolean = false,
) {
    val secret: Boolean get() = hidden || type !in PLAIN_TYPES && isSecretName(key)

    /** The setting with [next] as its value, withheld if it is a credential. */
    fun withValue(next: JsonElement?): OmpSetting {
        val set = next?.takeUnless { it is JsonNull }
        val withhold = set != null && (type !in PLAIN_TYPES && isSecretName(key)) && !isBlankValue(set)
        return copy(value = set.takeUnless { withhold }, hidden = withhold)
    }

    private companion object {
        val PLAIN_TYPES = setOf("boolean", "number", "enum")
        val SECRET_WORDS = setOf("token", "key", "secret", "password", "credential", "credentials", "apikey")
        val CAMEL = Regex("(?<=[a-z0-9])(?=[A-Z])")

        /** Whether the last word of the key names a credential: `apiKey`, but not `tokenRate`, `maxTokens` or `keybindings`. */
        fun isSecretName(key: String) = key.substringAfterLast('.').split(CAMEL).last().lowercase() in SECRET_WORDS

        fun isBlankValue(value: JsonElement) = when (value) {
            is JsonPrimitive -> value.content.isEmpty()
            is JsonArray -> value.isEmpty()
            is JsonObject -> value.isEmpty()
        }
    }
}

private val ANSI = Regex("\u001B\\[[0-9;]*m")
private val GROUP_LINE = Regex("""^\[([\w-]+)]$""")
private val KEY_LINE = Regex("""^ {2}(\S+) = """)
private val LAST_PARENTHESES = Regex("""\(([^()]*)\)$""")

/**
 * Merges `omp config list --json`, which has the values and descriptions, with the plain `omp config list`,
 * which alone has the `[group]` headings and the choices of enums.
 */
fun parseSettings(json: String, plain: String): List<OmpSetting> {
    val groups = HashMap<String, String>()
    val endings = HashMap<String, String>()
    var group: String? = null
    plain.lineSequence().forEach { raw ->
        val line = (if ('\u001B' in raw) ANSI.replace(raw, "") else raw).trimEnd()
        GROUP_LINE.find(line)?.let { group = it.groupValues[1] }
        val key = KEY_LINE.find(line)?.groupValues?.get(1) ?: return@forEach
        group?.let { groups[key] = it }
        LAST_PARENTHESES.find(line)?.let { endings[key] = it.groupValues[1] }
    }
    return Json.parseToJsonElement(json).jsonObject.map { (key, element) ->
        val entry = element.jsonObject
        val type = entry["type"]?.jsonPrimitive?.content ?: "string"
        val setting = OmpSetting(
            key = key,
            type = type,
            description = entry["description"]?.jsonPrimitive?.content.orEmpty(),
            value = null,
            choices = if (type == "enum") endings[key]?.split('|').orEmpty() else emptyList(),
            group = groups[key] ?: key.substringBefore('.'),
        )
        // omp leaves the value of a set credential out of the JSON and says so.
        if (entry["redacted"]?.jsonPrimitive?.booleanOrNull == true) setting.copy(hidden = true)
        else setting.withValue(entry["value"])
    }
}

private val NUMBER = Regex("""-?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?""")

/**
 * What typed [text] stands for in a setting of [type], or null when it is not that. Strings and unknown
 * types are taken as they are, trimmed.
 */
fun parseInput(type: String, text: String): JsonElement? {
    val typed = text.trim()
    return when (type) {
        "number" -> typed.takeIf { NUMBER.matches(it) && it.toDouble().isFinite() }?.let(::JsonPrimitive)
        "array", "record" -> runCatching { Json.parseToJsonElement(typed) }.getOrNull()?.takeIf {
            (if (type == "array") it is JsonArray else it is JsonObject) && isStrict(it)
        }
        else -> JsonPrimitive(typed)
    }
}

/** The parser lets unquoted words through; omp does not. */
private fun isStrict(element: JsonElement): Boolean = when (element) {
    is JsonArray -> element.all(::isStrict)
    is JsonObject -> element.values.all(::isStrict)
    JsonNull -> true
    is JsonPrimitive -> element.isString || element.booleanOrNull != null || NUMBER.matches(element.content)
}

/** omp's own settings, read and written only through `omp config`. Failures throw [IOException] with omp's words. */
class OmpConfig(private val environment: Environment) {
    suspend fun get(key: String): JsonElement? = Json.parseToJsonElement(run("get", key, "--json")).jsonObject["value"]

    /** Sets or, with a null [value], removes one entry of the record [key] and returns the new record. */
    suspend fun put(key: String, entry: String, value: String?): JsonObject = lock.withLock {
        // The whole record is written back, so entries this app does not know about have to be carried over.
        val current = get(key) as? JsonObject ?: JsonObject(emptyMap())
        val next = JsonObject(if (value == null) current - entry else current + (entry to JsonPrimitive(value)))
        if (next.isEmpty()) run("reset", key) else write(key, next)
        next
    }

    /** Every setting omp has. Parsing is off the main thread too. */
    suspend fun list(): List<OmpSetting> = coroutineScope {
        val json = async { run("list", "--json") }
        val plain = async { run("list") }
        val listed = json.await()
        val printed = plain.await()
        withContext(Dispatchers.Default) { parseSettings(listed, printed) }
    }

    suspend fun set(key: String, value: JsonElement): Unit = lock.withLock { write(key, value) }

    suspend fun reset(key: String): Unit = lock.withLock { run("reset", key) }

    private suspend fun write(key: String, value: JsonElement) {
        // After "--" a value such as "-1" is not read as an option.
        run("set", key, "--", if (value is JsonPrimitive && value.isString) value.content else value.toString())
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
