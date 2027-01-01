package sh.omp.app.sync

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.omp.app.companion.MAX_SKILL_DESCRIPTION
import sh.omp.app.companion.MAX_SKILL_TEXT
import sh.omp.app.companion.Memory
import sh.omp.app.companion.Todo
import sh.omp.app.companion.cleanDescription
import sh.omp.app.companion.cleanText

/** Repository format 1, shared with the PC extension; see docs/sync.md. */
internal const val FORMAT = 1
internal const val MARKER = "omp-sync.json"
internal const val MAX_FILE = 64 * 1024
private const val MAX_SYNCED_TEXT = 500

enum class Kind { Memories, Todos, Skills }

sealed interface Item {
    data class Note(val memory: Memory) : Item
    data class Task(val todo: Todo) : Item
    /** A skill of the user's own, or with an empty [description] their changes to a built-in one. */
    data class Written(val description: String, val text: String) : Item
}

private const val ID = "[A-Za-z0-9-]{4,64}"
private const val NAME = "[a-z0-9][a-z0-9-]{0,39}"
private val MEMORY_PATH = Regex("memories/($ID)\\.json")
private val TODO_PATH = Regex("todos/($ID)\\.json")
private val SKILL_PATH = Regex("skills/($NAME)/SKILL\\.md")
private val CHANGE_PATH = Regex("skill-changes/($NAME)\\.md")

internal fun memoryPath(id: String) = "memories/$id.json"
internal fun todoPath(id: String) = "todos/$id.json"
internal fun skillPath(name: String) = "skills/$name/SKILL.md"
internal fun changePath(name: String) = "skill-changes/$name.md"

/** Null when the path is none of the synced ones. */
internal fun kindOf(path: String): Kind? = when {
    MEMORY_PATH.matches(path) -> Kind.Memories
    TODO_PATH.matches(path) -> Kind.Todos
    SKILL_PATH.matches(path) || CHANGE_PATH.matches(path) -> Kind.Skills
    else -> null
}

/** The skill's name, and whether the path holds changes to a built-in one. */
internal fun skillOf(path: String): Pair<String, Boolean>? =
    SKILL_PATH.matchEntire(path)?.let { it.groupValues[1] to false } ?: CHANGE_PATH.matchEntire(path)?.let { it.groupValues[1] to true }

/** A JSON string exactly as JavaScript's JSON.stringify writes it, which the PC side uses; a YAML string too. */
private fun quote(value: String): String = buildString(value.length + 2) {
    append('"')
    var i = 0
    while (i < value.length) {
        val c = value[i]
        when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\b' -> append("\\b")
            c == '\u000c' -> append("\\f")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c.isHighSurrogate() && i + 1 < value.length && value[i + 1].isLowSurrogate() -> append(c).append(value[++i])
            // A lone surrogate has no UTF-8 form.
            c < ' ' || c.isSurrogate() -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> append(c)
        }
        i++
    }
    append('"')
}

private fun text(value: String?) = value?.let(::quote) ?: "null"

/** As JSON.stringify(x, null, 2) writes an object, with a final newline. */
private fun pretty(vararg fields: Pair<String, String>) =
    fields.joinToString(",\n", "{\n", "\n}\n") { (key, value) -> "  ${quote(key)}: $value" }

internal val MARKER_CONTENT = pretty("format" to FORMAT.toString())

internal fun serialize(path: String, item: Item): String = when (item) {
    is Item.Note -> item.memory.run { pretty("id" to text(id), "text" to text(this.text), "at" to text(at.toString())) }
    is Item.Task -> item.todo.run {
        pretty("id" to text(id), "text" to text(this.text), "due" to text(due?.toString()), "created" to text(created.toString()), "done" to text(done?.toString()))
    }
    is Item.Written -> {
        val (name, change) = skillOf(path)!!
        if (change) item.text + "\n"
        else "---\nname: ${quote(name)}\ndescription: ${quote(item.description)}\n---\n\n${item.text}\n"
    }
}

/** UTF-8 text, or null when it is not. */
internal fun utf8(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    null
}

/** The item of a repository file, or null when it does not follow the format. */
internal fun parse(path: String, content: String): Item? {
    MEMORY_PATH.matchEntire(path)?.let { match ->
        val o = element(content) as? JsonObject ?: return null
        return Item.Note(Memory(o.id(match.groupValues[1]) ?: return null, o.body() ?: return null, o.instant("at") ?: return null))
    }
    TODO_PATH.matchEntire(path)?.let { match ->
        val o = element(content) as? JsonObject ?: return null
        val due = if (o["due"] == JsonNull) null else o.string("due")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        val done = if (o["done"] == JsonNull) null else o.instant("done") ?: return null
        return Item.Task(Todo(o.id(match.groupValues[1]) ?: return null, o.body() ?: return null, due, o.instant("created") ?: return null, done))
    }
    val (name, change) = skillOf(path) ?: return null
    val source = content.replace("\r\n", "\n")
    if (change) return written("", cleanText(source))
    if (!source.startsWith("---\n")) return null
    val end = source.indexOf("\n---\n", 4)
    if (end < 0) return null
    val head = source.substring(4, end).split('\n')
    if (head.size != 2 || quoted(head[0], "name") != name) return null
    val body = source.substring(end + 5)
    if (!body.startsWith("\n")) return null
    val description = cleanDescription(quoted(head[1], "description") ?: return null)
    if (description.isEmpty() || description.length > MAX_SKILL_DESCRIPTION) return null
    return written(description, cleanText(body))
}

private fun written(description: String, body: String) =
    if (body.isEmpty() || body.length > MAX_SKILL_TEXT) null else Item.Written(description, body)

private fun quoted(line: String, key: String): String? =
    if (!line.startsWith("$key: \"")) null else element(line.substring(key.length + 2))?.let { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }

private fun element(source: String): JsonElement? = try {
    Json.parseToJsonElement(source)
} catch (_: SerializationException) {
    null
}

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.id(expected: String) = string("id")?.takeIf { it == expected }

private fun JsonObject.body() = string("text")?.takeIf { it.length <= MAX_SYNCED_TEXT }

private val INSTANT = Regex("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d(:\\d\\d(\\.\\d{1,9})?)?Z")

private fun JsonObject.instant(key: String) =
    string(key)?.takeIf(INSTANT::matches)?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

/** The format of the marker file, or null when it cannot be read. */
internal fun markerFormat(content: String): Int? = ((element(content) as? JsonObject)?.get("format") as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()
