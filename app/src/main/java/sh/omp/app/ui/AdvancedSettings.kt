package sh.omp.app.ui

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import sh.omp.app.App
import sh.omp.app.env.OmpConfig
import sh.omp.app.env.OmpSetting
import sh.omp.app.env.parseInput
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.SettingText
import sh.omp.app.i18n.t
import java.io.IOException

/** Decided by 설정 > 명령 허용: the app passes its own values over these. */
private val POLICY_KEYS = setOf("tools.approvalMode", "tools.approval", "tools.commands", "bash.patterns")

/** A write omp refused: its message, and what was typed so that it is not lost. */
class WriteError(val message: String, val draft: String?)

class AdvancedView(
    val settings: List<OmpSetting>?,
    val failure: String?,
    val pending: Set<String>,
    val errors: Map<String, WriteError>,
    val retry: () -> Unit,
    /** A null value resets; [draft] is kept if the write fails. */
    val write: (OmpSetting, JsonElement?, draft: String?) -> Unit,
)

/** The settings of one visit of the page. Writes outlive the page, so leaving it cannot cut one off. */
@Stable
class AdvancedSettingsModel(private val app: App) {
    private val config = OmpConfig(app.environment)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var settings by mutableStateOf<List<OmpSetting>?>(null)
    private var failure by mutableStateOf<String?>(null)
    private val pending = mutableStateMapOf<String, Unit>()
    private val errors = mutableStateMapOf<String, WriteError>()
    private var changed = false

    fun view() = AdvancedView(settings, failure, pending.keys, errors, ::load, ::write)

    fun load() {
        failure = null
        scope.launch {
            try {
                settings = config.list()
            } catch (e: IOException) {
                failure = e.message.orEmpty()
            } catch (e: IllegalArgumentException) {
                // Output that is not the expected JSON.
                failure = e.message.orEmpty()
            }
        }
    }

    private fun write(setting: OmpSetting, value: JsonElement?, draft: String?) {
        val key = setting.key
        if (key in pending) return
        pending[key] = Unit
        errors.remove(key)
        scope.launch {
            try {
                if (value == null) config.reset(key) else config.set(key, value)
                changed = true
                val next = setting.withValue(config.get(key))
                settings = settings?.map { if (it.key == key) next else it }
            } catch (e: IOException) {
                errors[key] = WriteError(e.message.orEmpty(), draft)
            } catch (e: IllegalArgumentException) {
                errors[key] = WriteError(e.message.orEmpty(), draft)
            } finally {
                pending.remove(key)
            }
        }
    }

    /** Restarts omp once, after the last write, if anything was changed. */
    fun leave() {
        val running = scope.coroutineContext[Job]!!.children.toList()
        scope.launch {
            running.joinAll()
            if (changed) {
                changed = false
                app.agent.reload()
            }
        }
    }
}

@Composable
fun AdvancedSettings(app: App, onBack: () -> Unit, query: String = "") {
    val model = remember { AdvancedSettingsModel(app).also { it.load() } }
    DisposableEffect(model) { onDispose { model.leave() } }
    AdvancedPage(model.view(), onBack, query)
}

@Composable
fun AdvancedPage(view: AdvancedView, onBack: () -> Unit, initialQuery: String = "") {
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val language = LocalLanguage.current
    val toGroups = { group = null }
    BackHandler(group != null, toGroups)

    val settings = view.settings
    val groups = remember(settings) { settings.orEmpty().groupBy { it.group } }
    val found = remember(settings, query, language) {
        val words = query.split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) null else settings.orEmpty().filter { setting ->
            val text = language.setting(setting.key)
            words.all {
                setting.key.contains(it, true) || setting.description.contains(it, true) ||
                    text?.label?.contains(it, true) == true || text?.description?.contains(it, true) == true
            }
        }
    }
    // The group list keeps its place while a sub list is open.
    val groupsState = rememberLazyListState()

    Framed(group?.let { groupName(it) } ?: t("settings.advanced"), if (group == null) onBack else toGroups) {
        if (settings == null) {
            val failure = view.failure
            if (failure == null) Empty(t("advanced.loading"))
            else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Empty(t("advanced.failed") + "\n" + failure, t("common.retry"), view.retry)
            }
            return@Framed
        }
        val open = group
        if (open != null) {
            key(open) { Settings(view, groups[open].orEmpty(), rememberLazyListState()) { editing = it } }
            return@Framed
        }
        SearchField(query, { query = it }, t("advanced.search"), Modifier.padding(horizontal = space16, vertical = space8))
        Text(t("advanced.applies"), Modifier.padding(horizontal = space16, vertical = space4), style = Type.caption, color = colors.ink3)
        if (found != null) {
            if (found.isEmpty()) Empty(t("advanced.none"))
            else key(query) { Settings(view, found, rememberLazyListState()) { editing = it } }
        } else LazyColumn(Modifier.fillMaxSize(), groupsState, PaddingValues(horizontal = space16, vertical = space8)) {
            items(groups.keys.toList(), key = { it }) { name ->
                NavRow(groupName(name), Format.count(groups.getValue(name).size), { group = name })
            }
        }
    }

    val edited = editing?.let { key -> settings?.firstOrNull { it.key == key } }
    if (edited != null) {
        val close = { editing = null }
        if (edited.type == "enum" && edited.choices.isNotEmpty()) ChoiceSheet(view, edited, close)
        else key(edited.key) { ValueSheet(view, edited, close) }
    }
}

/** omp may add a group the language files do not know yet. */
@Composable
private fun groupName(group: String): String {
    val key = "advanced.group.$group"
    return t(key).let { if (it == key) group else it }
}

/** The key of a translated setting, small under its label. */
@Composable
private fun Key(key: String) = Text(wrapsAtDots(key), style = Type.code, color = colors.ink3)

@Composable
private fun Settings(view: AdvancedView, settings: List<OmpSetting>, state: LazyListState, onOpen: (String) -> Unit) =
    LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(horizontal = space16, vertical = space8)) {
        items(settings, key = { it.key }) { SettingRow(view, it, onOpen) }
    }

/** A switch for a boolean, else the row opens a sheet. */
@Composable
private fun SettingRow(view: AdvancedView, setting: OmpSetting, onOpen: (String) -> Unit) {
    val policy = setting.key in POLICY_KEYS
    val pending = setting.key in view.pending
    val error = view.errors[setting.key]
    val toggle = setting.type == "boolean"
    val on = toggle && (setting.value as? JsonPrimitive)?.booleanOrNull == true
    val enabled = !policy && !pending
    val haptics = LocalView.current
    val click = {
        if (toggle) {
            haptics.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            view.write(setting, JsonPrimitive(!on), null)
        } else onOpen(setting.key)
    }
    val language = LocalLanguage.current
    val text = language.setting(setting.key)
    val label = text?.label
    Row(
        Modifier.fillMaxWidth()
            .pressable(click, enabled = enabled, shape = RowShape, role = if (toggle) Role.Switch else Role.Button)
            .then(if (toggle) Modifier.semantics { toggleableState = ToggleableState(on) } else Modifier)
            .heightIn(min = 48.dp).padding(vertical = space8),
        Arrangement.spacedBy(space12), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label ?: wrapsAtDots(setting.key), style = if (label != null) Type.body else Type.code,
                color = if (policy) colors.ink3 else colors.ink,
            )
            if (label != null) Key(setting.key)
            val description = text?.description ?: setting.description
            if (description.isNotEmpty()) {
                Text(description, style = Type.caption, color = colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (text?.description != null && setting.description.isNotEmpty() && language.showsOriginalSetting(setting.key)) {
                Text(setting.description, style = Type.caption, color = colors.ink3)
            }
            val status = when {
                policy -> t("advanced.policy")
                pending -> t("advanced.saving")
                error != null -> error.message
                toggle -> if (setting.value == null) t("advanced.default") else null
                else -> shownValue(setting, text)
            }
            if (status != null) Text(
                status, style = Type.caption, color = if (error != null && !policy && !pending) colors.red else colors.ink2,
                maxLines = if (error != null) 3 else 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (toggle) MarkIcon(Mark.Switch, on, enabled)
    }
}

/** A break opportunity after every dot, so that a long key wraps between its parts. */
private fun wrapsAtDots(key: String) = key.replace(".", ".\u200B")

@Composable
private fun shownValue(setting: OmpSetting, text: SettingText?): String {
    val value = setting.value
    val option = if (setting.type == "enum") (value as? JsonPrimitive)?.content?.let { text?.options?.get(it)?.label } else null
    return when {
        option != null -> "$option · ${(value as JsonPrimitive).content}"
        setting.hidden -> "••••••"
        value == null -> t("advanced.default")
        // One line is shown, so the rest of a huge value need not be laid out.
        else -> ((value as? JsonPrimitive)?.content ?: value.toString()).take(200).replace('\n', ' ')
            .ifEmpty { t("advanced.empty") }
    }
}

@Composable
private fun ChoiceSheet(view: AdvancedView, setting: OmpSetting, onDismiss: () -> Unit) {
    val current = (setting.value as? JsonPrimitive)?.content
    val reset = t("advanced.reset")
    val text = LocalLanguage.current.setting(setting.key)
    PickSheet(text?.label ?: wrapsAtDots(setting.key), onDismiss) {
        if (text?.label != null) item(key = "\u0000key") { Box(Modifier.padding(horizontal = space12)) { Key(setting.key) } }
        items(setting.choices, key = { it }) {
            val option = text?.options?.get(it)
            val label = option?.label
            val detail = listOfNotNull(it.takeIf { _ -> label != null }, option?.description).joinToString(" · ")
            Choose(label ?: it, detail, null, it == current) {
                view.write(setting, JsonPrimitive(it), null)
                onDismiss()
            }
        }
        item(key = "\u0000reset") {
            Choose(reset, null, null, false) {
                view.write(setting, null, null)
                onDismiss()
            }
        }
    }
}

private val Pretty = Json { prettyPrint = true }

/** A number, a string, or an array or record as JSON. A credential starts empty and stays masked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ValueSheet(view: AdvancedView, setting: OmpSetting, onDismiss: () -> Unit) {
    val json = setting.type == "array" || setting.type == "record"
    val secret = setting.secret
    val start = view.errors[setting.key]?.draft ?: when (val value = setting.value) {
        null -> ""
        else -> if (secret) "" else if (json) Pretty.encodeToString(JsonElement.serializer(), value) else (value as? JsonPrimitive)?.content ?: value.toString()
    }
    // A typed credential is not written into the saved instance state.
    var text by if (secret) remember { mutableStateOf(start) } else rememberSaveable { mutableStateOf(start) }
    val parsed = if (secret && text.isBlank()) null else parseInput(setting.type, text)
    val error = if (parsed != null || text.isBlank()) null else when (setting.type) {
        "number" -> t("advanced.not_number")
        "array" -> t("advanced.not_array")
        "record" -> t("advanced.not_record")
        else -> null
    }
    fun save(value: JsonElement?, draft: String?) {
        view.write(setting, value, draft)
        onDismiss()
    }
    ModalBottomSheet(
        onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = space16, end = space16, bottom = space12),
            Arrangement.spacedBy(space12),
        ) {
            val language = LocalLanguage.current
            val translated = language.setting(setting.key)
            Text(translated?.label ?: wrapsAtDots(setting.key), Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
            if (translated?.label != null) Key(setting.key)
            val description = translated?.description ?: setting.description
            if (description.isNotEmpty()) Text(description, style = Type.caption, color = colors.ink3)
            if (translated?.description != null && setting.description.isNotEmpty() && language.showsOriginalSetting(setting.key)) {
                Text(setting.description, style = Type.caption, color = colors.ink3)
            }
            CompositionLocalProvider(LocalOnCard provides true) {
                Field(
                    text, { text = it }, t("advanced.value"),
                    kind = when {
                        secret -> FieldKind.Secret
                        json -> FieldKind.CodeLines
                        else -> FieldKind.Line
                    },
                    help = if (setting.hidden) t("advanced.hidden") else null,
                    error = error,
                )
            }
            OmpButton(t("advanced.save"), { save(parsed, text) }, enabled = parsed != null)
            OmpButton(t("advanced.reset"), { save(null, null) }, kind = ButtonKind.Text)
        }
    }
}
