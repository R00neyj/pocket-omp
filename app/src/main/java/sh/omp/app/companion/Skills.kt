package sh.omp.app.companion

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import sh.omp.app.App
import sh.omp.app.KeepAliveService
import sh.omp.app.acp.string
import sh.omp.app.env.deleteTree
import sh.omp.app.i18n.say
import sh.omp.app.mcp.Tool
import sh.omp.app.mcp.ToolResult
import sh.omp.app.mcp.phoneTool
import java.io.File
import java.io.IOException
import java.nio.file.Files

internal val BUILTIN_SKILLS = listOf("setup", "briefing", "follow-up", "watching", "skill-maker")
internal const val MAX_OWN_SKILLS = 30
internal const val MAX_SKILL_TEXT = 4000
internal const val MAX_SKILL_DESCRIPTION = 200
private const val MAX_SKILL_NAME = 40
private val SKILL_NAME = Regex("[a-z0-9]+(-[a-z0-9]+)*")
/** Characters that do not show, or reorder what does: the user must see all of what they approve. */
private val UNSEEN = Regex("[\\p{Cc}\\p{Cf}&&[^\n\t]]")
private const val QUESTION_MS = 2 * 60_000L

internal fun validSkillName(name: String) = name.length <= MAX_SKILL_NAME && SKILL_NAME.matches(name)

internal fun cleanText(text: String) = text.replace("\r\n", "\n").replace(UNSEEN, "").trim()

internal fun cleanDescription(description: String) = cleanText(description.replace(Regex("\\s+"), " "))

/** A skill that came with the app. */
data class BuiltinSkill(val name: String, val description: String, val body: String)

internal fun parseBuiltin(source: String): BuiltinSkill {
    val text = source.replace("\r\n", "\n")
    val head = text.removePrefix("---\n").substringBefore("\n---\n")
    fun field(key: String) = head.lineSequence().first { it.startsWith("$key: ") }.substringAfter(": ").trim()
    return BuiltinSkill(field("name"), field("description"), text.substringAfter("\n---\n").trim())
}

/** [text] is the user's own: all of their skill, or their changes on top of a built-in one. */
data class Skill(val name: String, val description: String, val text: String?, val on: Boolean, val builtin: BuiltinSkill?) {
    /** What omp is told, the built-in first so that an update reaches it and the user's changes stay. */
    val effective: String?
        get() = when {
            builtin == null -> text
            text == null -> builtin.body
            else -> "${builtin.body}\n\n## The user's changes\n\nWhere they differ from the above, follow these.\n\n$text"
        }
}

/** What the user is asked to approve. A null [text] removes their changes, or the whole skill when it is their own. */
data class SkillChange(val name: String, val description: String, val text: String?, val before: String?, val builtin: Boolean, val on: Boolean) {
    val remove get() = text == null
    val new get() = !builtin && before == null
}

/** Something the user wrote: a skill of their own, or with [builtin] their changes to one of the app's. */
data class OwnText(val name: String, val description: String, val text: String, val builtin: Boolean)

class SkillQuestion(val change: SkillChange, val answer: CompletableDeferred<Boolean>)

private data class Kept(val name: String, val description: String, val text: String?, val off: Boolean)

/**
 * The user's skills and their changes to the built-in ones, mirrored into [home]/.omp/skills, where omp finds
 * them for the assistant only. Safe to call from any thread.
 */
class Skills internal constructor(private val file: File, private val builtins: List<BuiltinSkill>, private val home: File) {
    constructor(context: Context, home: File) : this(
        companionFile(context, "skills.json"),
        BUILTIN_SKILLS.map { name -> parseBuiltin(context.assets.open("skills/$name/SKILL.md").bufferedReader().use { it.readText() }) },
        home,
    )

    private val kept = MutableStateFlow(load())
    private val list = MutableStateFlow(merged(kept.value))

    /** The user's own first, then the built-in ones. */
    val all: StateFlow<List<Skill>> = list

    private val question = MutableStateFlow<SkillQuestion?>(null)
    /** What the user is being asked about now; the app shows it. */
    val asked: StateFlow<SkillQuestion?> = question
    private val asking = Mutex()

    fun find(name: String): Skill? = list.value.firstOrNull { it.name == name }

    /** Whether what was kept is there to read, so that having none is the user's doing. */
    fun stored() = file.readJson() != null

    fun isBuiltin(name: String) = builtins.any { it.name == name }

    /** All the user's text there is, on or off, for sync. */
    fun written(): List<OwnText> = kept.value.mapNotNull { OwnText(it.name, if (isBuiltin(it.name)) "" else it.description, it.text ?: return@mapNotNull null, isBuiltin(it.name)) }

    /** The effective instructions of a skill, or null if there is none or it is turned off. */
    fun text(name: String): String? = find(name)?.takeIf { it.on }?.effective

    /** Checks what the agent asks to save. Throws [IllegalArgumentException] with what is wrong. */
    fun proposal(name: String, description: String, text: String): SkillChange {
        require(validSkillName(name)) { "A skill name is lowercase letters, digits and single hyphens, at most $MAX_SKILL_NAME characters" }
        val body = cleanText(text)
        require(body.isNotEmpty()) { "Give the text of the skill; to remove one, use skill_remove" }
        require(body.length <= MAX_SKILL_TEXT) { "The text is ${body.length} characters; at most $MAX_SKILL_TEXT fit" }
        val old = find(name)
        val builtin = old?.builtin
        val about = builtin?.description ?: cleanDescription(description).ifEmpty { old?.description.orEmpty() }
        require(about.isNotEmpty()) { "Give a description that says when to use the skill" }
        require(about.length <= MAX_SKILL_DESCRIPTION || builtin != null) { "Keep the description to $MAX_SKILL_DESCRIPTION characters" }
        require(old != null || list.value.count { it.builtin == null } < MAX_OWN_SKILLS) { "There are $MAX_OWN_SKILLS skills of the user's own already; remove some first" }
        return SkillChange(name, about, body, old?.text, builtin != null, old?.on ?: true)
    }

    fun removal(name: String): SkillChange {
        val old = requireNotNull(find(name)) { "No skill named $name" }
        require(old.builtin == null || old.text != null) { "$name is built in and the user changed nothing in it. They can turn it off on your settings page." }
        return SkillChange(name, old.description, null, old.text, old.builtin != null, old.on)
    }

    /** Asks the user, and applies [change] only on their press. Null when they did not answer in time, false when they said no. */
    suspend fun ask(change: SkillChange, wait: Long = QUESTION_MS): Boolean? = asking.withLock {
        val answer = CompletableDeferred<Boolean>()
        question.value = SkillQuestion(change, answer)
        try {
            val yes = withTimeoutOrNull(wait) { answer.await() }
            if (yes == true) apply(change)
            yes
        } finally {
            question.value = null
        }
    }

    private fun apply(change: SkillChange) {
        if (change.text == null) remove(change.name) else save(change.name, change.description, change.text)
    }

    /** The user's own [text] for a skill, new or not. Throws [IOException] when it cannot be saved. */
    @Synchronized
    fun save(name: String, description: String, text: String) {
        require(validSkillName(name))
        val old = kept.value.firstOrNull { it.name == name }
        val own = builtins.none { it.name == name }
        val next = Kept(name, if (own) cleanDescription(description).take(MAX_SKILL_DESCRIPTION) else "", cleanText(text).take(MAX_SKILL_TEXT).ifEmpty { null }, old?.off ?: false)
        store(if (old == null) kept.value + next else kept.value.map { if (it.name == name) next else it })
    }

    @Synchronized
    fun setOn(name: String, on: Boolean) {
        val old = kept.value.firstOrNull { it.name == name }
        if (old != null) store(kept.value.map { if (it.name == name) it.copy(off = !on) else it })
        else if (builtins.any { it.name == name }) store(kept.value + Kept(name, "", null, !on))
    }

    /** Removes the user's changes to a built-in skill, or their own skill. The returned call puts them back. */
    @Synchronized
    fun remove(name: String): () -> Unit {
        val at = kept.value.indexOfFirst { it.name == name }
        if (at < 0) return {}
        val old = kept.value[at]
        if (builtins.any { it.name == name }) {
            store(kept.value.map { if (it.name == name) it.copy(text = null) else it })
            return {
                synchronized(this) {
                    val now = kept.value.firstOrNull { it.name == name }
                    if (now != null && now.text == null) store(kept.value.map { if (it.name == name) it.copy(text = old.text) else it })
                }
            }
        }
        store(kept.value.filter { it.name != name })
        return { synchronized(this) { store(kept.value.putBack(at, old) { it.name == name }) } }
    }

    /**
     * Writes the skills that are on where omp looks for them, and drops everything else there, so that what was
     * written there by hand does not last. No link is followed. Throws [IOException] when that cannot be done.
     */
    @Synchronized
    fun write() {
        val dot = File(home, ".omp")
        for (folder in listOf(home, dot)) if (Files.isSymbolicLink(folder.toPath())) Files.delete(folder.toPath())
        val root = File(dot, "skills")
        if (!deleteTree(root)) throw IOException("Cannot clear $root")
        for (skill in list.value) {
            if (!skill.on) continue
            val body = skill.effective ?: continue
            val folder = File(root, skill.name)
            if (!folder.mkdirs()) throw IOException("Cannot create $folder")
            // A JSON string is a YAML string too, so nothing in it can end the frontmatter or become another type.
            File(folder, "SKILL.md").writeText(
                "---\nname: ${JsonPrimitive(skill.name)}\ndescription: ${JsonPrimitive(skill.description)}\n---\n\n$body\n",
            )
        }
    }

    private fun load(): List<Kept> = file.readJson()?.get("skills").objects().mapNotNull { o ->
        val name = o["name"].string()?.takeIf(::validSkillName) ?: return@mapNotNull null
        Kept(
            name,
            cleanDescription(o["description"].string().orEmpty()).take(MAX_SKILL_DESCRIPTION),
            o["text"].string()?.let(::cleanText)?.take(MAX_SKILL_TEXT)?.ifEmpty { null },
            (o["off"] as? JsonPrimitive)?.content == "true",
        )
    }.distinctBy { it.name }

    private fun merged(entries: List<Kept>): List<Skill> {
        val byName = entries.associateBy { it.name }
        val own = entries.filter { entry -> entry.text != null && builtins.none { it.name == entry.name } }.take(MAX_OWN_SKILLS)
        return own.map { Skill(it.name, it.description, it.text, !it.off, null) } +
            builtins.map { Skill(it.name, it.description, byName[it.name]?.text, byName[it.name]?.off != true, it) }
    }

    private fun store(next: List<Kept>) {
        val entries = next.map {
            JsonObject(
                mapOf(
                    "name" to JsonPrimitive(it.name), "description" to JsonPrimitive(it.description),
                    "text" to (it.text?.let(::JsonPrimitive) ?: JsonNull), "off" to JsonPrimitive(it.off),
                ),
            )
        }
        file.replaceWith(JsonObject(mapOf("skills" to JsonArray(entries))).toString())
        kept.value = next
        list.value = merged(next)
        write()
    }
}

/** The assistant's tools for skills. Nothing is changed without a press of the user in the app. */
fun skillTools(app: App): List<Tool> {
    suspend fun propose(change: () -> SkillChange): ToolResult = withContext(Dispatchers.Main) {
        val proposed = change()
        val away = !app.agent.visible
        if (away) KeepAliveService.alert(app, say("skills.waiting_title"), say("skills.waiting_why"))
        val yes = try {
            app.skills.ask(proposed)
        } finally {
            if (away) KeepAliveService.clearAlert(app)
        }
        when (yes) {
            null -> ToolResult("The user did not answer; nothing was saved. Do not ask again unless they bring it up.", isError = true)
            false -> ToolResult("The user did not approve; nothing was saved. Do not ask again unless they bring it up.", isError = true)
            true -> ToolResult(
                when {
                    proposed.remove -> "Removed."
                    proposed.on -> "Saved. Read skill://${proposed.name} to use it now."
                    else -> "Saved, but the skill is turned off. Only the user can turn it on, on your settings page."
                },
            )
        }
    }
    return listOf(
        phoneTool(
            "skill_save",
            "Ask the user to save a skill: a new one, or their changes to a built-in one. The app shows them the text and saves it only if they press save; " +
                "this call waits for that. `text` replaces the user's whole earlier text of this skill (see skill_list); for a built-in skill give only what differs.",
            {
                putJsonObject("name") { put("type", "string"); put("description", "Lowercase letters, digits and hyphens, at most $MAX_SKILL_NAME characters") }
                putJsonObject("description") { put("type", "string"); put("description", "One line saying when to use it; ignored for a built-in skill") }
                putJsonObject("text") { put("type", "string"); put("description", "The instructions in Markdown, at most $MAX_SKILL_TEXT characters") }
            },
            listOf("name", "description", "text"), only = COMPANION,
        ) { arguments ->
            propose { app.skills.proposal(arguments.string("name").orEmpty(), arguments.string("description").orEmpty(), arguments.string("text").orEmpty()) }
        },
        phoneTool(
            "skill_list", "The skills there are. With a name, also the user's own text of that skill.",
            { putJsonObject("name") { put("type", "string") } }, emptyList(), only = COMPANION,
        ) { arguments ->
            val name = arguments.string("name")
            val skills = app.skills.all.value.filter { name == null || it.name == name }
            require(name == null || skills.isNotEmpty()) { "No skill named $name" }
            ToolResult(
                skills.joinToString("\n") {
                    "${it.name} (${if (it.builtin == null) "the user's" else if (it.text == null) "built in" else "built in, changed by the user"}" +
                        "${if (it.on) "" else ", turned off"}): ${it.description}" + if (name != null && it.text != null) "\n\n${it.text}" else ""
                },
            )
        },
        phoneTool(
            "skill_remove", "Ask the user to remove their changes to a built-in skill, or a skill of their own. Removed only if they press the button in the app.",
            { putJsonObject("name") { put("type", "string") } }, listOf("name"), only = COMPANION,
        ) { arguments -> propose { app.skills.removal(arguments.string("name").orEmpty()) } },
    )
}
