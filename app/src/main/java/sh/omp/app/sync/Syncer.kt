package sh.omp.app.sync

import java.time.Instant

/** Whether the repository may receive the user's notes. */
enum class Privacy { Private, Public, Unknown }

sealed interface Outcome {
    data object Done : Outcome
    /** Nothing was changed; the user says whether to delete or bring back. */
    data class Ask(val emptied: List<Emptied>) : Outcome
    data object Public : Outcome
    /** Whether it is private could not be checked, so nothing was sent. */
    data object Unchecked : Outcome
    /** Written by a newer app. */
    data object Newer : Outcome
    /** Holds something else where this app's files belong. */
    data object Unreadable : Outcome
    /** Others kept pushing meanwhile. */
    data object Busy : Outcome
}

private const val ATTEMPTS = 3

/** One round: fetch, merge, change this device, and push on top of what was fetched. */
internal class Syncer(
    private val git: Git,
    private val stores: Stores,
    private val state: SyncStateFile,
    private val privacy: () -> Privacy,
    private val now: () -> Instant = Instant::now,
) {
    /**
     * What the last [run] that was [Outcome.Done] left on this device. What is there when it ends may be something else
     * already, which is still to be sent.
     */
    var left: Map<String, Item>? = null
        private set

    /**
     * [restore] answers [Outcome.Ask]: true brings the emptied kinds back, false deletes them on the other side.
     * Throws [java.io.IOException] when git or saving fails.
     */
    fun run(restore: Boolean? = null): Outcome {
        // At the first connection a public repository is refused before anything is read.
        if (!state.load().connected) check()?.let { return it }
        git.start()
        repeat(ATTEMPTS) {
            val before = state.load()
            val head = git.fetch()
            val tree = head?.let(git::tree).orEmpty()
            val paths = tree.mapTo(HashSet()) { it.path }
            val marker = tree.firstOrNull { it.path == MARKER }
            // A file or link where a folder of ours belongs would be replaced by writing into it.
            if (FOLDERS.any { it in paths } || tree.any { it.path.startsWith("skills/") && it.path.count { c -> c == '/' } == 1 && !it.regular }) return Outcome.Unreadable
            if (marker != null) {
                if (!marker.regular || marker.size > MAX_FILE) return Outcome.Unreadable
                val format = utf8(git.read(listOf(marker.sha))[0])?.let(::markerFormat) ?: return Outcome.Unreadable
                if (format > FORMAT) return Outcome.Newer
                if (format < FORMAT) return Outcome.Unreadable
            } else if (MARKER in paths.map { it.substringBefore('/') }) return Outcome.Unreadable

            val ours = tree.filter { kindOf(it.path) != null }
            val readable = ours.filter { it.regular && it.size <= MAX_FILE }
            val contents = git.read(readable.map { it.sha })
            val theirs = LinkedHashMap<String, Item>()
            readable.forEachIndexed { i, entry -> utf8(contents[i])?.let { parse(entry.path, it) }?.let { theirs[entry.path] = it } }
            val mine = stores.items()
            val frozen = HashSet<String>()
            ours.forEach { if (it.path !in theirs) frozen += it.path }
            // A folder where a file of ours belongs cannot be written over either.
            for (path in paths) {
                var slash = path.lastIndexOf('/')
                while (slash > 0) {
                    val parent = path.substring(0, slash)
                    if (kindOf(parent) != null) frozen += parent
                    slash = parent.lastIndexOf('/')
                }
            }
            frozen += stores.unusable(theirs.keys)

            val merge = Merge(before.base, mine, theirs, frozen, before.refused, now(), stores.lost(), stores.crowdedOut())
            val emptied = merge.emptied()
            if (emptied.isNotEmpty() && restore == null) return Outcome.Ask(emptied)
            val merged = merge.merge(if (restore == true) emptied.mapTo(HashSet()) { it.kind } else emptySet())

            val changes = LinkedHashMap<String, String?>()
            if (marker == null) changes[MARKER] = MARKER_CONTENT
            for (path in theirs.keys + merged.remote.keys) {
                if (path in frozen) continue
                val next = merged.remote[path]
                if (next != theirs[path]) changes[path] = next?.let { serialize(path, it) }
            }
            val commit = if (changes.isEmpty()) null else git.commit(head, changes)

            // What was fetched is applied here first, and is then what both sides have had, whether or not the
            // push works. A change still to be sent stays a difference from it.
            val fetched = LinkedHashMap(merged.base)
            for (path in changes.keys) {
                val had = when (kindOf(path)) {
                    null -> continue
                    Kind.Skills -> before.base?.get(path)
                    else -> theirs[path]
                }
                if (had == null) fetched -= path else fetched[path] = had
            }
            // The frozen ones are not in the result, which is not a deletion.
            stores.apply(mine - frozen, merged.local)
            val applied = before.copy(
                base = fetched,
                refused = before.refused.filterKeys { it in theirs || it in merged.base },
                waiting = merged.waiting,
                held = merged.held,
                skipped = frozen.size,
            )
            state.save(applied)
            if (commit != null) {
                check()?.let { return it }
                if (!git.push(commit)) return@repeat
            }
            state.save(applied.copy(connected = true, base = merged.base, last = now()))
            // What this device had no room for or dropped for its age stays in the repository alone.
            left = mine.filterKeys { it in frozen } + merged.local.filterKeys { it in mine || theirs[it] != before.base?.get(it) }
            return Outcome.Done
        }
        return Outcome.Busy
    }

    private fun check(): Outcome? = when (privacy()) {
        Privacy.Private -> null
        Privacy.Public -> Outcome.Public
        Privacy.Unknown -> Outcome.Unchecked
    }

    /**
     * The user's answer to a waiting skill. False when there is no room for another skill.
     * The next [run] sends what follows from it.
     */
    fun answer(waiting: Waiting, save: Boolean): Boolean {
        val before = state.load()
        if (waiting !in before.waiting) return true
        val path = waiting.path
        val left = before.waiting - waiting
        if (save) {
            if (waiting.theirs != null && !stores.fits(path)) return false
            stores.save(path, waiting.theirs)
            val base = before.base.orEmpty()
            val theirs = waiting.theirs
            state.save(before.copy(base = if (theirs == null) base - path else base + (path to theirs), refused = before.refused - path, waiting = left))
        } else {
            val mine = stores.items()[path]
            state.save(before.copy(refused = before.refused + (path to Refusal(hash(path, waiting.theirs), hash(path, mine))), waiting = left))
        }
        return true
    }

    private companion object {
        val FOLDERS = listOf("memories", "todos", "skills", "skill-changes")
    }
}
