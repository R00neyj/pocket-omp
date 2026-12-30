package sh.omp.app.companion

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Something omp tells first. A proposal is only text: nothing runs until the user hands it over. */
data class News(
    val id: String,
    val at: Instant,
    val title: String,
    val body: String,
    val proposals: List<Proposal>,
    val late: Duration?,
    val schedule: String?,
    /** The user has dealt with it, so it is not brought up again. */
    val handled: Boolean = false,
)

data class Proposal(val title: String, val prompt: String, val done: Boolean)

/** Every instance shows the same list. Main thread only. */
class NewsStore(context: Context) {
    private val file = companionFile(context, "news.json")
    private val state = shared ?: MutableStateFlow(read(file)).also { shared = it }

    /** Newest first. */
    val all: StateFlow<List<News>> get() = state

    /** Also replaces the news with the same id, keeping its place. */
    fun add(n: News) {
        val old = state.value
        state.value = if (old.any { it.id == n.id }) old.map { if (it.id == n.id) n else it } else (listOf(n) + old).take(KEPT)
        writeAtomic(file, JsonObject(mapOf("news" to kotlinx.serialization.json.JsonArray(state.value.map(::encode)))).toString())
    }

    private companion object {
        const val KEPT = 100
        var shared: MutableStateFlow<List<News>>? = null

        fun read(file: File): List<News> = readObject(file)?.get("news")?.jsonArray?.map { decode(it.jsonObject) }.orEmpty()

        fun encode(n: News): JsonElement = buildJsonObject {
            put("id", n.id)
            put("at", n.at.toEpochMilli())
            put("title", n.title)
            put("body", n.body)
            putJsonArray("proposals") {
                for (p in n.proposals) add(buildJsonObject { put("title", p.title); put("prompt", p.prompt); put("done", p.done) })
            }
            n.late?.let { put("late", it.toMillis()) }
            n.schedule?.let { put("schedule", it) }
            if (n.handled) put("handled", true)
        }

        fun decode(o: JsonObject) = News(
            id = o.string("id"),
            at = Instant.ofEpochMilli(o.getValue("at").jsonPrimitive.long),
            title = o.string("title"),
            body = o.string("body"),
            proposals = o.getValue("proposals").jsonArray.map {
                val p = it.jsonObject
                Proposal(p.string("title"), p.string("prompt"), p.getValue("done").jsonPrimitive.boolean)
            },
            late = (o["late"] as? JsonPrimitive)?.let { Duration.ofMillis(it.long) },
            schedule = (o["schedule"] as? JsonPrimitive)?.content,
            handled = (o["handled"] as? JsonPrimitive)?.boolean == true,
        )
    }
}

internal fun companionFile(context: Context, name: String) = File(context.filesDir, "companion/$name")

internal fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content

/** Null when there is no file, or it is not JSON: the agent can edit any file of this app. */
internal fun readObject(file: File): JsonObject? {
    if (!file.exists()) return null
    return try {
        Json.parseToJsonElement(file.readText()) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal fun writeAtomic(file: File, text: String) {
    file.parentFile!!.mkdirs()
    val next = File(file.path + ".new")
    next.writeText(text)
    Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}
