package sh.omp.app

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.omp.app.acp.Standing

/** Raise it when the notice changes, to show it again. */
private const val NOTICE_VERSION = 4

class Settings(private val store: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("settings", Context.MODE_PRIVATE))

    var project: String?
        get() = store.getString("project", null)
        set(value) = store.edit().putString("project", value).apply()

    /** False until the first-start notice is agreed to. No agent process starts before that. */
    private val _noticeAgreed = MutableStateFlow(store.getInt("notice_version", 0) >= NOTICE_VERSION)
    val noticeAgreed: StateFlow<Boolean> = _noticeAgreed

    fun agreeToNotice() {
        _noticeAgreed.value = true
        store.edit().putInt("notice_version", NOTICE_VERSION).apply()
    }

    /** False until the AI step of the first setup is passed. An install from before that step counts as past it once used. */
    private val _setupDone = MutableStateFlow(
        store.getBoolean("setup_done", false) || store.all.keys.any { it == "project" || it.startsWith("title.") },
    )
    val setupDone: StateFlow<Boolean> = _setupDone

    fun finishSetup() {
        _setupDone.value = true
        store.edit().putBoolean("setup_done", true).apply()
    }

    /** Which commands run without asking. */
    enum class Approval { Auto, Ask, All }

    private val _approval = MutableStateFlow(Approval.entries.find { it.name == store.getString("approval", null) } ?: Approval.Auto)
    val approval: StateFlow<Approval> = _approval

    fun setApproval(value: Approval) {
        _approval.value = value
        store.edit().putString("approval", value.name).apply()
    }

    /** Apps the user let the agent see and touch, by package name. */
    private val _allowedApps = MutableStateFlow(store.getStringSet("allowed_apps", null).orEmpty().toSet())
    val allowedApps: StateFlow<Set<String>> = _allowedApps

    fun setAllowed(app: String, allowed: Boolean) {
        _allowedApps.value = if (allowed) _allowedApps.value + app else _allowedApps.value - app
        store.edit().putStringSet("allowed_apps", _allowedApps.value).apply()
    }

    /** Commands allowed for good, each in its project. They count only while [Approval.Auto] is chosen. */
    private val _standing = MutableStateFlow(
        store.getStringSet("standing", null).orEmpty().filter { '\n' in it }.map { Standing(it.substringBefore('\n'), it.substringAfter('\n')) }.toSet(),
    )
    val standing: StateFlow<Set<Standing>> = _standing

    fun setStanding(rule: Standing, allowed: Boolean) {
        _standing.value = if (allowed) _standing.value + rule else _standing.value - rule
        store.edit().putStringSet("standing", _standing.value.mapTo(HashSet()) { "${it.project}\n${it.command}" }).apply()
    }

    /** The empty conversation each engine keeps ready for the hub, by session id. */
    fun freshSession(engine: String): String? = store.getString(freshKey(engine), null)
    fun setFreshSession(engine: String, session: String?) = store.edit().putString(freshKey(engine), session).apply()
    private fun freshKey(engine: String) = if (engine == "omp") "fresh_session" else "fresh_session.$engine"

    /** Which engine the hub's next session uses, by [sh.omp.app.acp.AgentEngine.id]. */
    private val _engine = MutableStateFlow(store.getString("engine", null) ?: "omp")
    val engine: StateFlow<String> = _engine

    fun setEngine(value: String) {
        _engine.value = value
        store.edit().putString("engine", value).apply()
    }

    /** What the user calls the assistant; null for the language's own name for it. */
    private val _companionName = MutableStateFlow(store.getString("companion_name", null))
    val companionName: StateFlow<String?> = _companionName

    fun setCompanionName(name: String?) {
        _companionName.value = name
        store.edit().putString("companion_name", name).apply()
    }

    /** False until the user has been through what the assistant can use. */
    private val _companionIntroduced = MutableStateFlow(store.getBoolean("companion_introduced", false))
    val companionIntroduced: StateFlow<Boolean> = _companionIntroduced

    fun introduceCompanion() {
        _companionIntroduced.value = true
        store.edit().putBoolean("companion_introduced", true).apply()
    }

    /** The assistant's conversation, by session id. */
    var companion: String?
        get() = store.getString("companion", null)
        set(value) = store.edit().putString("companion", value).apply()

    /** Messages of the assistant's chat the user agreed to delete, until that is done. */
    var toErase: Set<String>
        get() = store.getStringSet("to_erase", null)?.toSet().orEmpty()
        set(value) = store.edit().putStringSet("to_erase", value).apply()

    /** After how many of the user's messages a news card stands in the assistant's chat. */
    fun newsPlace(id: String): Int? = store.getInt("news.$id", -1).takeIf { it >= 0 }
    fun setNewsPlace(id: String, after: Int) = store.edit().putInt("news.$id", after).apply()

    /** When the user last looked at the assistant's chat. */
    private val _newsSeen = MutableStateFlow(store.getLong("news_seen", 0))
    val newsSeen: StateFlow<Long> = _newsSeen

    fun setNewsSeen(at: Long) {
        _newsSeen.value = at
        store.edit().putLong("news_seen", at).apply()
    }

    /** How many replies in each conversation the user has not seen, by session id. */
    private val _unread = MutableStateFlow(
        store.getStringSet("unread", null).orEmpty().mapNotNull { line -> line.substringAfter(' ').toIntOrNull()?.let { line.substringBefore(' ') to it } }.toMap(),
    )
    val unread: StateFlow<Map<String, Int>> = _unread

    fun setUnread(session: String, count: Int) {
        if ((_unread.value[session] ?: 0) == count) return
        _unread.value = if (count > 0) _unread.value + (session to count) else _unread.value - session
        store.edit().putStringSet("unread", _unread.value.mapTo(HashSet()) { "${it.key} ${it.value}" }).apply()
    }

    /** When each conversation now at work began, by session id. What a start of the app finds here was cut off with its last process. */
    private var working = store.getStringSet("working", null).orEmpty()
        .mapNotNull { line -> line.substringAfter(' ').toLongOrNull()?.let { line.substringBefore(' ') to it } }.toMap()

    /** Why work in a conversation was cut off, as a string key by session id, until the user goes on with it. */
    private val _cutOff = MutableStateFlow(
        store.getStringSet("cut_off", null).orEmpty().associate { it.substringBefore(' ') to it.substringAfter(' ') },
    )
    val cutOff: StateFlow<Map<String, String>> = _cutOff

    /** [since] is null once the work ended in a way the user was told of. */
    fun setWorking(session: String, since: Long?) {
        working = if (since == null) working - session else working + (session to since)
        store.edit().putStringSet("working", working.mapTo(HashSet()) { "${it.key} ${it.value}" }).apply()
        if (since != null) forgetCutOff(session)
    }

    fun forgetCutOff(session: String) {
        if (session in _cutOff.value) keepCutOff(_cutOff.value - session)
    }

    /** Once, as the app starts: [cause] tells why work begun at a time was cut off. */
    fun findCutOff(cause: (Long) -> String) {
        if (working.isEmpty()) return
        keepCutOff(_cutOff.value + working.mapValues { cause(it.value) })
        working = emptyMap()
        store.edit().remove("working").apply()
    }

    private fun keepCutOff(next: Map<String, String>) {
        _cutOff.value = next
        store.edit().putStringSet("cut_off", next.mapTo(HashSet()) { "${it.key} ${it.value}" }).apply()
    }

    private val _hideKeyboard = MutableStateFlow(store.getBoolean("hide_keyboard", false))
    /** Whether sending a message puts the keyboard away. */
    val hideKeyboard: StateFlow<Boolean> = _hideKeyboard

    fun setHideKeyboard(on: Boolean) {
        _hideKeyboard.value = on
        store.edit().putBoolean("hide_keyboard", on).apply()
    }

    /** Sessions put away from the hub's list, by id. Only this device knows; the conversations stay as they are. */
    private val _archived = MutableStateFlow(store.getStringSet("archived", null).orEmpty().toSet())
    val archived: StateFlow<Set<String>> = _archived

    fun setArchived(session: String, archived: Boolean) {
        if (session in _archived.value == archived) return
        _archived.value = if (archived) _archived.value + session else _archived.value - session
        store.edit().putStringSet("archived", _archived.value).apply()
    }

    /** Names for conversations omp has not titled, by session id. */
    fun title(session: String): String? = store.getString("title.$session", null)
    fun setTitle(session: String, title: String?) = store.edit().putString("title.$session", title).apply()

    /** Names the user gave to conversations of an engine that cannot keep them itself. They stand over the engine's own. */
    fun name(session: String): String? = store.getString("name.$session", null)
    fun setName(session: String, name: String) = store.edit().putString("name.$session", name).apply()

    /** Environment variables for the agent, such as provider API keys. */
    private val _variables = MutableStateFlow(
        store.getString("variables", null)
            ?.let { Json.parseToJsonElement(it).jsonObject.mapValues { entry -> entry.value.jsonPrimitive.content } }
            .orEmpty(),
    )
    val variables: StateFlow<Map<String, String>> = _variables

    fun setVariable(name: String, value: String?) {
        val next = if (value == null) _variables.value - name else _variables.value + (name to value)
        _variables.value = next
        store.edit().putString("variables", JsonObject(next.mapValues { JsonPrimitive(it.value) }).toString()).apply()
    }
}
