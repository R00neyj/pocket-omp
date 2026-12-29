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
)

internal class ModelSettings(private val app: App, private val notices: Notices) {
    private val config = OmpConfig(app.environment)
    var roles by mutableStateOf<JsonObject?>(null)
        private set
    private var agents by mutableStateOf<JsonObject?>(null)
    private var failed by mutableStateOf(false)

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
        saves.launch {
            try {
                val next = config.put(slot.key, slot.name, selector?.toString())
                if (slot.key == ROLES) roles = next else agents = next
                app.agent.reload()
            } catch (e: IOException) {
                notices.show(e.message.orEmpty())
            } catch (e: IllegalArgumentException) {
                notices.show(e.message.orEmpty())
            }
        }
    }

    fun view(choices: List<Choice>) = ModelView(choices, roles, agents, failed, { saves.launch { load() } }, ::choose)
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
    val name = if (role != null) t(role.title) else choices.firstOrNull { it.value == selector.model }?.name ?: selector.model
    return selector.effort?.let { "$name · ${effort(it, it)}" } ?: name
}

@Composable
fun ModelPage(view: ModelView, onBack: () -> Unit) {
    var open by remember { mutableStateOf<ModelSlot?>(null) }
    SettingsPage(t("settings.models"), onBack) {
        Text(t("models.hint"), style = Type.caption, color = colors.ink3)
        if (view.failed) OmpButton(t("common.retry"), view.retry, kind = ButtonKind.Quiet)
        @Composable
        fun rows(slots: List<ModelSlot>) = Card(Modifier.fillMaxWidth()) {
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
        ModelSheet(t(slot.title), record?.selector(slot.name), view.choices, { open = null }) { view.choose(slot, it) }
    }
}

@Composable
private fun Section(name: String) =
    Text(name, Modifier.padding(start = space4, top = space4).semantics { heading() }, style = Type.captionStrong, color = colors.ink3)

/** First the model, then how hard it thinks. */
@Composable
private fun ModelSheet(title: String, current: Selector?, choices: List<Choice>, onDismiss: () -> Unit, onPick: (Selector?) -> Unit) {
    var model by remember { mutableStateOf<Choice?>(null) }
    var query by remember { mutableStateOf("") }
    fun pick(selector: Selector?) {
        onPick(selector)
        onDismiss()
    }
    val chosen = model
    PickSheet(chosen?.name ?: title, onDismiss) {
        if (chosen == null) {
            item(key = "") { Choose(t("effort.auto"), null, null, current == null) { pick(null) } }
            if (choices.isEmpty()) item {
                Text(t("models.connect_first"), Modifier.padding(space12), style = Type.caption, color = colors.ink3)
            }
            if (choices.size > SEARCH_FROM) searchRow(query) { query = it }
            items(choices.matching(query), key = { it.value }) {
                Choose(it.name, it.value, null, it.value == current?.model) { model = it }
            }
        } else {
            val set = current?.takeIf { it.model == chosen.value }
            item { Choose(t("effort.auto"), null, null, set != null && set.effort == null) { pick(Selector(chosen.value)) } }
            items(EFFORT_CHOICES) {
                Choose(effort(it, it), null, null, set?.effort == it) { pick(Selector(chosen.value, it)) }
            }
        }
    }
}
