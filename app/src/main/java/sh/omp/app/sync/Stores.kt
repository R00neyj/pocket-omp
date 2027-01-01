package sh.omp.app.sync

import sh.omp.app.companion.MAX_OWN_SKILLS
import sh.omp.app.companion.Memories
import sh.omp.app.companion.Memory
import sh.omp.app.companion.Skills
import sh.omp.app.companion.Todo
import sh.omp.app.companion.Todos

/** The app's notes, to-dos and skills as repository items. */
internal class Stores(private val memories: Memories, private val todos: Todos, private val skills: Skills) {
    /** As the repository would hold them, so that both compare alike. */
    fun items(): Map<String, Item> = notes(memories.all.value) + tasks(todos.all.value) +
        skills.written().mapNotNull { own ->
            val path = if (own.builtin) changePath(own.name) else skillPath(own.name)
            item(path, Item.Written(own.description, own.text))
        }

    /** The kinds whose file is not there or cannot be read. */
    fun lost(): Set<Kind> = setOfNotNull(
        Kind.Memories.takeUnless { memories.stored() },
        Kind.Todos.takeUnless { todos.stored() },
        Kind.Skills.takeUnless { skills.stored() },
    )

    /** The notes that had to make room here; null while that is not known. */
    fun crowdedOut(): Set<String>? = memories.crowdedOut?.mapTo(HashSet(), ::memoryPath)

    private fun item(path: String, value: Item): Pair<String, Item>? =
        if (kindOf(path) == null) null else parse(path, serialize(path, value))?.let { path to it }

    private fun notes(list: List<Memory>) = list.mapNotNull { item(memoryPath(it.id), Item.Note(it)) }.toMap()

    private fun tasks(list: List<Todo>) = list.mapNotNull { item(todoPath(it.id), Item.Task(it)) }.toMap()

    /** Paths that name a skill this app cannot hold: a built-in's name for the user's own, or changes to no built-in. */
    fun unusable(paths: Collection<String>): Set<String> = paths.filter { path ->
        val (name, change) = skillOf(path) ?: return@filter false
        skills.isBuiltin(name) != change || !sh.omp.app.companion.validSkillName(name)
    }.toSet()

    /**
     * Applies to notes and to-dos what differs between [before] and [after]. What the user changed since [before]
     * stays as they left it. Skills are applied only by [save].
     */
    fun apply(before: Map<String, Item>, after: Map<String, Item>) {
        memories.update { current ->
            changed(current, before, after, Kind.Memories, { memoryPath(it.id) }, { Item.Note(it) }, { (it as Item.Note).memory })
        }
        todos.update { current ->
            changed(current, before, after, Kind.Todos, { todoPath(it.id) }, { Item.Task(it) }, { (it as Item.Task).todo })
        }
    }

    private fun <T> changed(
        current: List<T>,
        before: Map<String, Item>,
        after: Map<String, Item>,
        kind: Kind,
        path: (T) -> String,
        wrap: (T) -> Item,
        unwrap: (Item) -> T,
    ): List<T> {
        val now = current.associateByTo(LinkedHashMap(), path)
        for (key in before.keys + after.keys) {
            if (kindOf(key) != kind || before[key] == after[key]) continue
            val held = now[key]?.let { item(key, wrap(it))?.second }
            if (held != before[key]) continue
            val next = after[key]
            if (next == null) now.remove(key) else now[key] = unwrap(next)
        }
        return now.values.toList()
    }

    /** Whether there is room for this skill; false only for a new one of the user's own. */
    fun fits(path: String): Boolean {
        val (name, change) = skillOf(path)!!
        return change || skills.find(name) != null || skills.written().count { !it.builtin } < MAX_OWN_SKILLS
    }

    /** The other device's skill, after the user's press; null removes it. Throws [java.io.IOException]. */
    fun save(path: String, value: Item.Written?) {
        val (name, _) = skillOf(path)!!
        if (value == null) skills.remove(name) else skills.save(name, value.description, value.text)
    }
}
