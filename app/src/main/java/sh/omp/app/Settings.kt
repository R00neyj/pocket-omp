package sh.omp.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var project: String?
        get() = store.getString("project", null)
        set(value) = store.edit().putString("project", value).apply()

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

    /** The empty conversation made ahead for the hub, by session id. */
    var freshSession: String?
        get() = store.getString("fresh_session", null)
        set(value) = store.edit().putString("fresh_session", value).apply()

    /** Names for conversations omp has not titled, by session id. */
    fun title(session: String): String? = store.getString("title.$session", null)
    fun setTitle(session: String, title: String) = store.edit().putString("title.$session", title).apply()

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
