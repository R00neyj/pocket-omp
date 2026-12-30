package sh.omp.app.companion

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.time.Instant
import java.util.UUID

data class Memory(val id: String, val text: String, val at: Instant)

private const val MAX_MEMORIES = 200
private const val MAX_MEMORY = 500

/** What omp keeps for later. The oldest entry makes room for a new one. Safe to call from any thread. */
class Memories internal constructor(private val file: File, private val now: () -> Instant) {
    constructor(context: Context) : this(File(context.filesDir, "companion/memories.json"), Instant::now)

    private val list = MutableStateFlow(
        file.readJson()?.get("memories").objects().mapNotNull { o ->
            val at = o["at"].string()?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return@mapNotNull null
            Memory(o["id"].string() ?: return@mapNotNull null, o["text"].string() ?: return@mapNotNull null, at)
        },
    )

    /** Oldest first. */
    val all: StateFlow<List<Memory>> = list

    /** Throws [java.io.IOException] when it cannot be saved. */
    @Synchronized
    fun add(text: String): Memory {
        var id: String
        do id = UUID.randomUUID().toString().take(6) while (list.value.any { it.id == id })
        val memory = Memory(id, text.trim().take(MAX_MEMORY), now())
        save((list.value + memory).takeLast(MAX_MEMORIES))
        return memory
    }

    /** The returned call puts the memory back in its place. */
    @Synchronized
    fun remove(id: String): () -> Unit {
        val at = list.value.indexOfFirst { it.id == id }
        if (at < 0) return {}
        val memory = list.value[at]
        save(list.value.filter { it.id != id })
        return { synchronized(this) { save(list.value.putBack(at, memory) { it.id == id }) } }
    }

    private fun save(next: List<Memory>) {
        val entries = next.map {
            JsonObject(mapOf("id" to JsonPrimitive(it.id), "text" to JsonPrimitive(it.text), "at" to JsonPrimitive(it.at.toString())))
        }
        file.replaceWith(JsonObject(mapOf("memories" to JsonArray(entries))).toString())
        list.value = next
    }
}
