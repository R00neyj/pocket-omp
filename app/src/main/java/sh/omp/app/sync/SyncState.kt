package sh.omp.app.sync

import java.io.File
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.omp.app.companion.readJson
import sh.omp.app.companion.replaceWith
import sh.omp.app.companion.string

/** What sync remembers between runs. */
data class SyncState(
    /** "owner/name" on GitHub. The push address is built from this, never from a git config. */
    val repository: String? = null,
    val connected: Boolean = false,
    /** What both sides last had; null before the first run. */
    val base: Map<String, Item>? = null,
    val refused: Map<String, Refusal> = emptyMap(),
    val waiting: List<Waiting> = emptyList(),
    val held: List<String> = emptyList(),
    val skipped: Int = 0,
    val last: Instant? = null,
)

internal class SyncStateFile(private val file: File) {
    fun load(): SyncState {
        val root = file.readJson() ?: return SyncState()
        fun contents(key: String) = (root[key] as? JsonObject)?.mapNotNull { (path, value) ->
            val content = value.string() ?: return@mapNotNull null
            path to (parse(path, content) ?: return@mapNotNull null)
        }?.toMap()
        return SyncState(
            repository = root["repository"].string(),
            connected = (root["connected"] as? JsonPrimitive)?.content == "true",
            base = contents("base"),
            refused = (root["refused"] as? JsonObject)?.mapNotNull { (path, value) ->
                val pair = value as? JsonArray ?: return@mapNotNull null
                path to Refusal(pair.getOrNull(0).string() ?: return@mapNotNull null, pair.getOrNull(1).string() ?: return@mapNotNull null)
            }?.toMap().orEmpty(),
            waiting = (root["waiting"] as? JsonObject)?.mapNotNull { (path, value) ->
                val sides = value as? JsonArray ?: return@mapNotNull null
                fun side(i: Int) = sides.getOrNull(i).string()?.let { parse(path, it) as? Item.Written }
                Waiting(path, side(0), side(1))
            }.orEmpty(),
            held = (root["held"] as? JsonArray)?.mapNotNull { it.string() }.orEmpty(),
            skipped = (root["skipped"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
            last = root["last"].string()?.let { runCatching { Instant.parse(it) }.getOrNull() },
        )
    }

    /** Throws [java.io.IOException] when it cannot be saved. */
    fun save(state: SyncState) {
        fun content(path: String, item: Item?): JsonElement = if (item == null) JsonNull else JsonPrimitive(serialize(path, item))
        val fields = LinkedHashMap<String, JsonElement>()
        state.repository?.let { fields["repository"] = JsonPrimitive(it) }
        fields["connected"] = JsonPrimitive(state.connected)
        state.base?.let { base -> fields["base"] = JsonObject(base.mapValues { content(it.key, it.value) }) }
        fields["refused"] = JsonObject(state.refused.mapValues { JsonArray(listOf(JsonPrimitive(it.value.theirs), JsonPrimitive(it.value.mine))) })
        fields["waiting"] = JsonObject(state.waiting.associate { it.path to JsonArray(listOf(content(it.path, it.theirs), content(it.path, it.mine))) })
        fields["held"] = JsonArray(state.held.map(::JsonPrimitive))
        fields["skipped"] = JsonPrimitive(state.skipped)
        state.last?.let { fields["last"] = JsonPrimitive(it.toString()) }
        file.replaceWith(JsonObject(fields).toString())
    }
}
