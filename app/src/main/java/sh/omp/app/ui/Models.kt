package sh.omp.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.omp.app.App
import sh.omp.app.acp.Choice
import sh.omp.app.acp.ModelInfo
import sh.omp.app.acp.shortModel
import sh.omp.app.env.OmpConfig
import sh.omp.app.env.Selector
import sh.omp.app.i18n.t
import java.io.IOException

private const val ROLES = "modelRoles"
private const val AGENTS = "task.agentModelOverrides"

/** A use of a model: entry [name] of the omp setting [key]. */
class ModelSlot(val key: String, val name: String, val title: String)

private val NEW_CHAT = ModelSlot(ROLES, "default", "models.default")
private val SUBAGENTS = listOf(
    ModelSlot(AGENTS, "task", "models.task"),
    ModelSlot(AGENTS, "scout", "models.scout"),
    ModelSlot(AGENTS, "reviewer", "models.reviewer"),
    ModelSlot(AGENTS, "security-reviewer", "models.security"),
    ModelSlot(AGENTS, "sonic", "models.sonic"),
)
private val BACKGROUND = listOf(
    ModelSlot(ROLES, "smol", "models.smol"),
    ModelSlot(ROLES, "slow", "models.slow"),
    ModelSlot(ROLES, "plan", "models.plan"),
)
internal val MODEL_SLOTS = listOf(NEW_CHAT) + SUBAGENTS + BACKGROUND

private val EFFORT_CHOICES = listOf("minimal", "low", "medium", "high", "xhigh")

/** Saving goes on after the page is left. */
private val saves = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/** What the model page shows. [roles] and [agents] are null until read. */
class ModelView(
    val choices: List<Choice>,
    val roles: JsonObject?,
    val agents: JsonObject?,
    val failed: Boolean,
    val retry: () -> Unit,
    val choose: (ModelSlot, Selector?) -> Unit,
    val catalog: Map<String, ModelInfo> = emptyMap(),
)

internal class ModelSettings(private val app: App, private val notices: Notices) {
    private val config = OmpConfig(app.environment)
    var roles by mutableStateOf<JsonObject?>(null)
        private set
    private var agents by mutableStateOf<JsonObject?>(null)
    private var failed by mutableStateOf(false)
    /** Choices not saved yet, and whether one of them could not be. */
    private var saving = 0
    private var lost = false

    suspend fun load() {
        failed = false
        try {
            roles = config.get(ROLES) as? JsonObject ?: JsonObject(emptyMap())
            agents = config.get(AGENTS) as? JsonObject ?: JsonObject(emptyMap())
        } catch (e: IOException) {
            report(e)
        } catch (e: IllegalArgumentException) {
            // Not JSON.
            report(e)
        }
    }

    private fun report(e: Exception) {
        failed = true
        notices.show(e.message.orEmpty())
    }

    private fun choose(slot: ModelSlot, selector: Selector?) {
        // Shown before it is saved: the next choice builds on it, and saving takes a while.
        val shown = (if (slot.key == ROLES) roles else agents).orEmpty()
        val next = JsonObject(if (selector == null) shown - slot.name else shown + (slot.name to JsonPrimitive(selector.toString())))
        if (slot.key == ROLES) roles = next else agents = next
        saving++
        saves.launch {
            try {
                config.put(slot.key, slot.name, selector?.toString())
                app.agent.reload()
            } catch (e: IOException) {
                lost = true
                notices.show(e.message.orEmpty())
            } catch (e: IllegalArgumentException) {
                lost = true
                notices.show(e.message.orEmpty())
            }
            if (--saving == 0 && lost) {
                lost = false
                load()
            }
        }
    }

    fun view(choices: List<Choice>) = ModelView(choices, roles, agents, failed, { saves.launch { load() } }, ::choose, app.agent.models)
}

/** The models omp offers. The last list is kept while omp restarts, when it has none for a moment. */
@Composable
internal fun modelChoices(app: App): List<Choice> {
    val now = (app.agent.fresh?.transcript ?: app.agent.transcript).options.firstOrNull { it.id == "model" }?.choices.orEmpty()
    val last = remember { arrayOf(now) }
    if (now.isNotEmpty()) last[0] = now
    return last[0]
}

internal fun JsonObject.selector(name: String): Selector? =
    (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.let { Selector.parse(it.content) }

/** The model's name and effort, or "automatic" when nothing is set. */
@Composable
internal fun modelLabel(selector: Selector?, choices: List<Choice>): String {
    if (selector == null) return t("effort.auto")
    val role = BACKGROUND.firstOrNull { "@${it.name}" == selector.model }
    val name = if (role != null) t(role.title) else choices.firstOrNull { it.value == selector.model }?.name?.let(::shortModel) ?: selector.model
    return selector.effort?.let { "$name · ${effort(it, it)}" } ?: name
}

@Composable
fun ModelPage(view: ModelView, onBack: () -> Unit) {
    var open by remember { mutableStateOf<ModelSlot?>(null) }
    SettingsPage(t("settings.models"), onBack) {
        Text(t("models.hint"), style = Type.caption, color = colors.ink3)
        if (view.failed) OmpButton(t("common.retry"), view.retry, kind = ButtonKind.Quiet)
        @Composable
        fun rows(slots: List<ModelSlot>) = RowCard {
            slots.forEach { slot ->
                val record = if (slot.key == ROLES) view.roles else view.agents
                val value = if (record != null) modelLabel(record.selector(slot.name), view.choices)
                else if (view.failed) null else t("field.checking")
                NavRow(t(slot.title), value, { open = slot }, enabled = record != null)
            }
        }
        rows(listOf(NEW_CHAT))
        Section(t("models.subagents"))
        rows(SUBAGENTS)
        Section(t("models.background"))
        rows(BACKGROUND)
    }
    open?.let { slot ->
        val record = if (slot.key == ROLES) view.roles else view.agents
        ModelSheet(t(slot.title), record?.selector(slot.name), view.choices, view.catalog, { open = null }) { view.choose(slot, it) }
    }
}

@Composable
internal fun Section(name: String) =
    Text(name, Modifier.padding(start = space4, top = space4).semantics { heading() }, style = Type.captionStrong, color = colors.ink3)

@Composable
private fun ModelSheet(title: String, current: Selector?, choices: List<Choice>, catalog: Map<String, ModelInfo>, onDismiss: () -> Unit, onPick: (Selector?) -> Unit) {
    val efforts = current?.let { listOf("auto") + (catalog[it.model]?.efforts?.ifEmpty { null } ?: EFFORT_CHOICES) }.orEmpty()
    ModelPicker(
        title, choices, catalog, current?.model, current?.effort ?: "auto", efforts,
        { model -> onPick(model?.let { Selector(it, current?.effort?.takeIf { effort -> catalog[model]?.efforts?.contains(effort) != false }) }) },
        { effort -> if (current != null) onPick(Selector(current.model, effort.takeIf { it != "auto" })) },
        onDismiss, automatic = t("effort.auto"),
    )
}
