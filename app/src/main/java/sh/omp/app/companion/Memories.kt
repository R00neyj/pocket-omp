package sh.omp.app.companion

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class Memory(val id: String, val text: String, val at: Instant)

/**
 * What became of a note without the user's own press: [before] is null for a new one, [after] for one taken away.
 * [run] is the id of the news that tells of it, [into] the note that took this one in.
 */
data class MemoryChange(val before: Memory?, val after: Memory?, val at: Instant, val run: String?, val into: String? = null) {
    val id get() = (after ?: before)!!.id
}

/** What a night wants done to the notes, by id. [remove] says into which other note each was merged, if it was. */
internal data class NoteEdits(val add: List<String> = emptyList(), val change: Map<String, String> = emptyMap(), val remove: Map<String, String?> = emptyMap())

internal const val MAX_MEMORIES = 200
internal const val MAX_MEMORY = 500
private const val MAX_PAST = 300
private val PAST_AGE: Duration = Duration.ofDays(30)

/** Whether [change] can still be taken back: not when the note was changed again, or there is no room for it. */
internal fun undoable(change: MemoryChange, memories: List<Memory>): Boolean =
    memories.firstOrNull { it.id == change.id }?.text == change.after?.text && (change.after != null || memories.size < MAX_MEMORIES)

/** Long enough that two devices do not make the same one. */
internal fun newId() = UUID.randomUUID().toString().replace("-", "").take(16)

/** What omp keeps for later. The oldest entry makes room for a new one. Safe to call from any thread. */
class Memories internal constructor(private val file: File, private val now: () -> Instant) {
    constructor(context: Context) : this(File(context.filesDir, "companion/memories.json"), Instant::now)

    private val list: MutableStateFlow<List<Memory>>
    private val changes: MutableStateFlow<List<MemoryChange>>

    /**
     * The ids of notes that had to make room, which other devices may still have: nobody forgot them. Null until the
     * first sync, which finds out.
     */
    @Volatile
    internal var crowdedOut: Set<String>? = null
        private set

    init {
        val root = file.readJson()
        list = MutableStateFlow(root?.get("memories").objects().mapNotNull(::memory))
        crowdedOut = (root?.get("crowdedOut") as? JsonArray)?.mapNotNullTo(HashSet()) { it.string() }
        changes = MutableStateFlow(recent(root?.get("past").objects().mapNotNull { o ->
            val before = (o["before"] as? JsonObject)?.let(::memory)
            val after = (o["after"] as? JsonObject)?.let(::memory)
            if (before == null && after == null) null
            else MemoryChange(before, after, instant(o) ?: return@mapNotNull null, o["run"].string(), o["into"].string())
        }))
    }

    /** Whether what was kept is there to read, so that an empty list is the user's doing. */
    fun stored() = file.readJson() != null

    /** Oldest first. */
    val all: StateFlow<List<Memory>> = list

    /** What was changed in the last 30 days, oldest first, so that it can be taken back. */
    val past: StateFlow<List<MemoryChange>> = changes

    /** Throws [java.io.IOException] when it cannot be saved. */
    @Synchronized
    fun add(text: String): Memory {
        var id: String
        do id = newId() while (list.value.any { it.id == id })
        val memory = Memory(id, text.trim().take(MAX_MEMORY), now())
        val kept = newest(list.value, MAX_MEMORIES - 1)
        save(kept + memory, crowdedOut = crowdedOut?.plus(ids(list.value) - ids(kept)))
        return memory
    }

    /** Replaces the whole list in one step, ids kept, for sync. Throws [java.io.IOException] when it cannot be saved. */
    @Synchronized
    fun update(change: (List<Memory>) -> List<Memory>) {
        val all = change(list.value)
        val next = newest(all, MAX_MEMORIES)
        // Sync brings back all that had to make room, so what does not fit now is all there is.
        val out = ids(all) - ids(next)
        if (next == list.value && out == crowdedOut) return
        // Forgotten on another device is forgotten here too.
        val gone = ids(list.value) - ids(next)
        save(next, changes.value - gone.flatMapTo(HashSet(), ::earlier), out)
    }

    /** Puts [text] in place of what the note says and keeps the earlier text. Null when there is no such note. Throws [java.io.IOException]. */
    @Synchronized
    fun change(id: String, text: String): Memory? {
        val old = list.value.firstOrNull { it.id == id } ?: return null
        val new = old.copy(text = text.trim().take(MAX_MEMORY), at = now())
        if (new.text == old.text) return old
        fit(list.value - old + new, changes.value + MemoryChange(old, new, new.at, null))
        return new
    }

    /**
     * Applies [edits], made from the notes as [shown], in one step and keeps what was before. Null, with nothing changed,
     * when one of the notes is no longer as shown: a note may count on another it was merged into. Throws [java.io.IOException].
     */
    @Synchronized
    internal fun tidy(shown: List<Memory>, edits: NoteEdits, run: String): List<MemoryChange>? {
        val before = shown.associateBy { it.id }
        val current = list.value.associateBy { it.id }
        if ((edits.change.keys + edits.remove.keys).any { current[it] == null || current[it]?.text != before[it]?.text }) return null
        val at = now()
        val made = edits.remove.map { (id, into) -> MemoryChange(current.getValue(id), null, at, run, into) } +
            edits.change.map { (id, text) -> MemoryChange(current.getValue(id), Memory(id, text, at), at, run) } +
            edits.add.take(MAX_MEMORIES - list.value.size + edits.remove.size).map { MemoryChange(null, Memory(newId(), it, at), at, run) }
        if (made.isEmpty()) return made
        val touched = made.mapTo(HashSet()) { it.id }
        fit(list.value.filterNot { it.id in touched } + made.mapNotNull { it.after }, changes.value + made)
        return made
    }

    /** Takes [change] back; false when it is no longer [undoable]. Throws [java.io.IOException]. */
    @Synchronized
    fun undo(change: MemoryChange): Boolean {
        if (change !in changes.value || !undoable(change, list.value)) return false
        fit(list.value.filterNot { it.id == change.id } + listOfNotNull(change.before), changes.value - change)
        return true
    }

    /** By time: what sync brought in does not arrive in order. */
    private fun newest(memories: List<Memory>, limit: Int) = memories.sortedBy { it.at }.takeLast(limit)

    private fun ids(memories: List<Memory>): Set<String> = memories.mapTo(HashSet()) { it.id }

    /** Saves as many of [memories] as there is room for. */
    private fun fit(memories: List<Memory>, past: List<MemoryChange>) {
        val next = newest(memories, MAX_MEMORIES)
        save(next, past, crowdedOut?.plus(ids(memories) - ids(next)))
    }

    /** The changes that still hold what the note [id] said, also of notes merged into it. */
    private fun earlier(id: String): Set<MemoryChange> {
        val ids = hashSetOf(id)
        do {
            val found = changes.value.filter { it.into in ids }.map { it.id }
        } while (ids.addAll(found))
        return changes.value.filterTo(LinkedHashSet()) { it.id in ids }
    }

    /** Also drops its earlier texts: what is to be forgotten is not kept elsewhere. The returned call puts the memory back in its place. */
    @Synchronized
    fun remove(id: String): () -> Unit {
        val at = list.value.indexOfFirst { it.id == id }
        if (at < 0) return {}
        val memory = list.value[at]
        val earlier = earlier(id)
        save(list.value.filter { it.id != id }, changes.value - earlier)
        return { synchronized(this) { save(list.value.putBack(at, memory) { it.id == id }, (changes.value + earlier).sortedBy { it.at }) } }
    }

    private fun recent(past: List<MemoryChange>) = past.filter { it.at > now() - PAST_AGE }.takeLast(MAX_PAST)

    private fun save(next: List<Memory>, past: List<MemoryChange> = changes.value, crowdedOut: Set<String>? = this.crowdedOut) {
        val kept = recent(past)
        val root = mapOf("memories" to JsonArray(next.map(::entry)), "past" to JsonArray(kept.map { change ->
            JsonObject(buildMap {
                change.before?.let { put("before", entry(it)) }
                change.after?.let { put("after", entry(it)) }
                put("at", JsonPrimitive(change.at.toString()))
                change.run?.let { put("run", JsonPrimitive(it)) }
                change.into?.let { put("into", JsonPrimitive(it)) }
            })
        })) + listOfNotNull(crowdedOut?.let { out -> "crowdedOut" to JsonArray(out.map(::JsonPrimitive)) })
        file.replaceWith(JsonObject(root).toString())
        this.crowdedOut = crowdedOut
        list.value = next
        changes.value = kept
    }

    private fun entry(memory: Memory) =
        JsonObject(mapOf("id" to JsonPrimitive(memory.id), "text" to JsonPrimitive(memory.text), "at" to JsonPrimitive(memory.at.toString())))

    private fun instant(o: JsonObject) = o["at"].string()?.let { runCatching { Instant.parse(it) }.getOrNull() }

    private fun memory(o: JsonObject): Memory? = Memory(o["id"].string() ?: return null, o["text"].string() ?: return null, instant(o) ?: return null)
}
