package sh.omp.app.companion

import android.content.Context
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import sh.omp.app.App
import sh.omp.app.acp.string
import sh.omp.app.mcp.Tool
import sh.omp.app.mcp.ToolResult
import sh.omp.app.mcp.phoneTool

/** Open while [done] is null. */
data class Todo(val id: String, val text: String, val due: LocalDate?, val created: Instant, val done: Instant?)

private const val MAX_OPEN = 200
private const val MAX_TODO = 300

/** Done ones stay this long, only so that the news does not bring them up again. */
internal val DONE_AGE: Duration = Duration.ofDays(7)

/** What the user still has to do. Safe to call from any thread. */
class Todos internal constructor(private val file: File, private val now: () -> Instant) {
    constructor(context: Context) : this(File(context.filesDir, "companion/todos.json"), Instant::now)

    private val list = MutableStateFlow(
        kept(
            file.readJson()?.get("todos").objects().mapNotNull { o ->
                fun instant(key: String) = o[key].string()?.let { runCatching { Instant.parse(it) }.getOrNull() }
                Todo(
                    o["id"].string() ?: return@mapNotNull null,
                    o["text"].string() ?: return@mapNotNull null,
                    o["due"].string()?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                    instant("created") ?: return@mapNotNull null,
                    instant("done"),
                )
            },
        ),
    )

    /** Whether what was kept is there to read, so that an empty list is the user's doing. */
    fun stored() = file.readJson() != null

    /** Oldest first, the done ones of the last days included. */
    val all: StateFlow<List<Todo>> = list

    fun open(): List<Todo> = list.value.filter { it.done == null }

    fun recentlyDone(): List<Todo> = kept(list.value).filter { it.done != null }

    /** Throws [IllegalArgumentException] when there is nothing to keep or no room, [java.io.IOException] when it cannot be saved. */
    @Synchronized
    fun add(text: String, due: LocalDate? = null): Todo {
        require(text.isNotBlank()) { "Say what is to be done" }
        // Nothing open is dropped to make room: the user still counts on it.
        require(open().size < MAX_OPEN) { "There are $MAX_OPEN open to-dos; mark or remove some first" }
        var id: String
        do id = newId() while (list.value.any { it.id == id })
        val todo = Todo(id, text.trim().take(MAX_TODO), due, now(), null)
        save(list.value + todo)
        return todo
    }

    /** Null when there is no open to-do with that id. */
    @Synchronized
    fun done(id: String): Todo? {
        val old = list.value.firstOrNull { it.id == id && it.done == null } ?: return null
        val next = old.copy(done = now())
        save(list.value.map { if (it.id == id) next else it })
        return next
    }

    /** The returned call puts the to-do back in its place. */
    @Synchronized
    fun remove(id: String): () -> Unit {
        val at = list.value.indexOfFirst { it.id == id }
        if (at < 0) return {}
        val todo = list.value[at]
        save(list.value.filter { it.id != id })
        return { synchronized(this) { save(list.value.putBack(at, todo) { it.id == id }) } }
    }

    /** Replaces the whole list in one step, ids kept, for sync. Throws [java.io.IOException] when it cannot be saved. */
    @Synchronized
    fun update(change: (List<Todo>) -> List<Todo>) {
        val next = kept(change(list.value)).sortedBy { it.created }
        if (next != list.value) save(next)
    }

    private fun kept(todos: List<Todo>): List<Todo> {
        val oldest = now() - DONE_AGE
        return todos.filter { it.done == null || it.done > oldest }
    }

    private fun save(todos: List<Todo>) {
        val next = kept(todos)
        val entries = next.map {
            JsonObject(
                listOfNotNull(
                    "id" to JsonPrimitive(it.id),
                    "text" to JsonPrimitive(it.text),
                    it.due?.let { due -> "due" to JsonPrimitive(due.toString()) },
                    "created" to JsonPrimitive(it.created.toString()),
                    it.done?.let { done -> "done" to JsonPrimitive(done.toString()) },
                ).toMap(),
            )
        }
        file.replaceWith(JsonObject(mapOf("todos" to JsonArray(entries))).toString())
        list.value = next
    }
}

/** The assistant's tools for to-dos. */
fun todoTools(app: App): List<Tool> {
    fun tool(name: String, description: String, fields: Map<String, String> = emptyMap(), required: List<String> = emptyList(), call: (JsonObject) -> ToolResult) =
        phoneTool(
            name, description,
            { fields.forEach { (field, about) -> putJsonObject(field) { put("type", "string"); put("description", about) } } },
            required, only = COMPANION,
        ) { arguments -> withContext(Dispatchers.Main) { call(arguments) } }
    return listOf(
        tool(
            "todo_add", "Keep something the user still has to do.",
            mapOf("text" to "What is to be done, complete in itself, at most $MAX_TODO characters", "due" to "YYYY-MM-DD; omit when no day was named"),
            listOf("text"),
        ) { ToolResult("Kept as to-do ${app.todos.add(it.string("text").orEmpty(), it.string("due")?.let(LocalDate::parse)).id}") },
        tool("todo_done", "Mark a to-do as done.", mapOf("id" to "From todo_list"), listOf("id")) {
            requireNotNull(app.todos.done(it.string("id").orEmpty())) { "No open to-do with that id" }
            ToolResult("Marked done")
        },
        tool("todo_list", "The user's open to-dos with their ids, oldest first.") {
            ToolResult(app.todos.open().joinToString("\n") { t -> "${t.id} ${t.text}${t.due?.let { d -> " (due $d)" }.orEmpty()}" }.ifEmpty { "None" })
        },
    )
}
