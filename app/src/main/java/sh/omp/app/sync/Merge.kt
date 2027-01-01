package sh.omp.app.sync

import java.security.MessageDigest
import java.time.Instant
import sh.omp.app.companion.DONE_AGE
import sh.omp.app.companion.MAX_MEMORIES
import sh.omp.app.hideSecrets

/** The other side's content was not wanted; both are hashes, of an absent item the empty text. */
data class Refusal(val theirs: String, val mine: String)

/** A skill changed elsewhere that waits for the user. A null [theirs] is a deletion. */
data class Waiting(val path: String, val theirs: Item.Written?, val mine: Item.Written?)

/** A kind that would be deleted as a whole: lost [here], or gone from the repository. */
data class Emptied(val kind: Kind, val here: Boolean)

internal class Merged(
    /** What this device should hold, and what the repository should. An absent path is deleted. */
    val local: Map<String, Item>,
    val remote: Map<String, Item>,
    val base: Map<String, Item>,
    val waiting: List<Waiting>,
    /** Paths not sent because their text looks like a secret. */
    val held: List<String>,
)

internal fun hash(path: String, item: Item?): String =
    if (item == null) "" else MessageDigest.getInstance("SHA-256").digest(serialize(path, item).toByteArray()).joinToString("") { "%02x".format(it) }

private fun secret(item: Item): Boolean = when (item) {
    is Item.Note -> looksSecret(item.memory.text)
    is Item.Task -> looksSecret(item.todo.text)
    is Item.Written -> looksSecret(item.description) || looksSecret(item.text)
}

private fun looksSecret(text: String) = hideSecrets(text) != text

/** Both sides changed a note or to-do differently. The same answer whichever side asks. */
private fun winner(path: String, a: Item, b: Item): Item {
    if (a is Item.Task && b is Item.Task && (a.todo.done == null) != (b.todo.done == null)) return if (a.todo.done != null) a else b
    // Milliseconds, as far as the PC side reads a time.
    fun time(item: Item) = (if (item is Item.Note) item.memory.at else (item as Item.Task).todo.created).toEpochMilli()
    fun words(item: Item) = if (item is Item.Note) item.memory.text else (item as Item.Task).todo.text
    val order = compareValuesBy(a, b, { time(it) }, { words(it) }, { serialize(path, it) })
    return if (order >= 0) a else b
}

/**
 * What a device drops by itself, which is not the user deleting it. Where the notes in [crowdedOut] are not known yet,
 * those older than all of a full list are taken for them.
 */
private fun droppedByItself(base: Map<String, Item>, mine: Map<String, Item>, now: Instant, crowdedOut: Set<String>?): Map<String, Item> {
    val memories = mine.values.filterIsInstance<Item.Note>()
    val oldest = if (memories.size >= MAX_MEMORIES) memories.minOf { it.memory.at } else null
    return base.filter { (path, item) ->
        path !in mine && when (item) {
            is Item.Note -> if (crowdedOut != null) path in crowdedOut else oldest != null && item.memory.at <= oldest
            is Item.Task -> item.todo.done?.let { it <= now - DONE_AGE } == true
            is Item.Written -> false
        }
    }
}

/**
 * Three-way merge per item. A null [base] is a first connection: everything is a union.
 * [frozen] paths hold something this app cannot read, and are left alone on both sides. [lost] kinds are those
 * whose file on this device is missing or unreadable: their absence here is not the user's deletion. [crowdedOut] are
 * the notes this device had no room for.
 */
internal class Merge(
    base: Map<String, Item>?,
    mine: Map<String, Item>,
    theirs: Map<String, Item>,
    private val frozen: Set<String>,
    private val refused: Map<String, Refusal>,
    now: Instant,
    private val lost: Set<Kind> = emptySet(),
    crowdedOut: Set<String>? = null,
) {
    private val kept = base.orEmpty()
    private val base = kept - frozen
    private val present = mine - frozen
    private val mine = present.let { it + droppedByItself(this.base, it, now, crowdedOut) }
    private val theirs = theirs - frozen

    /**
     * What would delete everything there was; the user is asked before anything happens. What the user deleted
     * on this device is not asked about here. The repository counts as emptied when it has no note and no to-do.
     */
    fun emptied(): List<Emptied> {
        fun has(side: Map<String, Item>, kind: Kind) = side.keys.any { kindOf(it) == kind }
        val here = lost.filter { has(base, it) && !has(present, it) }.map { Emptied(it, here = true) }
        val notes = listOf(Kind.Memories, Kind.Todos)
        val there = if (frozen.any { kindOf(it) in notes } || notes.any { has(theirs, it) } || notes.none { has(mine, it) }) emptyList()
        else notes.filter { has(base, it) }.map { Emptied(it, here = false) }
        return here + there
    }

    /** With [restore], the [emptied] kinds are united again instead of deleted. */
    fun merge(restore: Set<Kind> = emptySet()): Merged {
        val base = base.filterKeys { kindOf(it) !in restore }
        val local = LinkedHashMap<String, Item>()
        val remote = LinkedHashMap<String, Item>()
        val next = LinkedHashMap<String, Item>()
        val waiting = ArrayList<Waiting>()
        val held = ArrayList<String>()
        for (path in (base.keys + mine.keys + theirs.keys).sorted()) {
            val b = base[path]
            val m = mine[path]
            val t = theirs[path]
            var here = m
            var there = t
            var agreed: Item? = b
            if (kindOf(path) != Kind.Skills) {
                val result = when {
                    m == t -> m
                    b == null -> if (m == null) t else if (t == null) m else winner(path, m, t)
                    m == b -> t
                    t == b -> m
                    m == null -> t
                    t == null -> m
                    else -> winner(path, m, t)
                }
                here = result
                there = result
                agreed = result
            } else if (m == t) {
                agreed = m
            } else if (if (b != null) t == b else t == null) {
                there = m
                agreed = m
            } else {
                val refusal = refused[path]
                if (refusal == null || refusal.theirs != hash(path, t)) {
                    waiting += Waiting(path, t as Item.Written?, m as Item.Written?)
                } else if (refusal.mine != hash(path, m)) {
                    // Changed here after having seen theirs.
                    there = m
                    agreed = m
                }
            }
            if (there != null && there != t && secret(there)) {
                held += path
                there = t
                agreed = b
            }
            here?.let { local[path] = it }
            there?.let { remote[path] = it }
            agreed?.let { next[path] = it }
        }
        for (path in frozen) kept[path]?.let { next[path] = it }
        return Merged(local, remote, next, waiting, held)
    }
}
