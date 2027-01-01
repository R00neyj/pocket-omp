package sh.omp.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.omp.app.App
import sh.omp.app.acp.providerName
import sh.omp.app.acp.Standing
import sh.omp.app.Settings.Approval
import sh.omp.app.env.Environment
import sh.omp.app.i18n.Appearance
import sh.omp.app.i18n.t
import sh.omp.app.screen.BackScreen
import sh.omp.app.screen.ScreenService
import sh.omp.app.update.Updates
import sh.omp.app.update.compareVersions
import java.io.File

internal enum class Sub { List, Ai, AddAi, Models, Instructions, Usage, Companion, Notes, Access, Commands, Screen, Background, Connections, Sync, Appearance, System, Tools, Storage, Advanced, About, Notice }

/** A page the search finds and the rows on it, by title key. The first row is the page itself, listed [under] another. */
internal class PageRows(val page: Sub, val rows: List<String>, val under: String = "settings.title")

/** Add a row here together with the row on its page, or the search does not find it. */
internal val SETTINGS_INDEX: List<PageRows> by lazy {
    listOf(
        PageRows(Sub.Ai, listOf("settings.ai", "ai.accounts", "ai.add_ai", "agy.name", "agy.login", "ai.keys")),
        PageRows(Sub.Models, listOf("settings.models") + MODEL_SLOTS.map { it.title }),
        PageRows(Sub.Instructions, listOf("settings.instructions")),
        PageRows(Sub.Usage, listOf("settings.usage", "usage.limits", "usage.projects", "usage.sessions")),
        PageRows(
            Sub.Companion,
            listOf(
                "settings.companion", "companion.name", "companion.morning", "companion.morning_time", "companion.care", "dream.switch", "dream.now",
                "reach.widget", "reach.tile", "reach.assist",
            ),
        ),
        PageRows(Sub.Notes, listOf("settings.notes", "companion.planned", "companion.todos", "companion.memories", "dream.outline", "skills.title")),
        PageRows(Sub.Access, listOf("settings.access", "companion.calendar", "companion.notices", "companion.apps", "companion.notices_forget", "tools.storage")),
        PageRows(Sub.Commands, listOf("settings.commands") + Approval.entries.map { it.title } + "standing.title", under = "settings.access"),
        PageRows(Sub.Screen, listOf("settings.screen", "screen_control.access_title", "screen_control.allowed", "screen_control.notes"), under = "settings.access"),
        PageRows(Sub.Background, listOf("back_screen.title", "back_screen.switch", "back_screen.helper"), under = "settings.screen"),
        PageRows(Sub.Connections, listOf("settings.connections", "connections.add")),
        PageRows(Sub.Sync, listOf("sync.title", "sync.now", "sync.disconnect")),
        PageRows(Sub.Appearance, listOf("settings.appearance", "language.title", "keyboard.hide", "brightness.title", "language.add")),
        PageRows(Sub.System, listOf("settings.system")),
        PageRows(
            Sub.Tools,
            listOf("settings.tools") + Environment.BUNDLES.filterNot { it.required }.map { it.title } + listOf("tools.update", "tools.restart"),
            under = "settings.system",
        ),
        PageRows(Sub.Storage, listOf("settings.storage", "storage.installed", "storage.temporary", "storage.projects"), under = "settings.system"),
        PageRows(Sub.Advanced, listOf("settings.advanced"), under = "settings.system"),
        PageRows(Sub.About, listOf("settings.about", "update.app", "update.omp", "update.update", "about.licenses")),
        PageRows(Sub.Notice, listOf("notice.title"), under = "settings.about"),
    )
}

/** What the settings list shows next to each name; a null value is left out. */
class SettingsValues(
    val ai: String?,
    val model: String?,
    val version: String,
    val companion: String,
    val connections: String?,
    val sync: String?,
)

/** Pages a conversation opens; leaving one opened so goes back there. */
internal val Sub.fromChat get() = this == Sub.Companion || this == Sub.Connections || this == Sub.Usage

/** Starts at the page [first]. With [serviceSearch], the page of services starts at the search for one to add. */
@Composable
internal fun SettingsScreen(app: App, first: Sub, serviceSearch: String?, onSearched: () -> Unit, onBack: () -> Unit) {
    // The pages opened on the way to the one shown, which is the last. Back goes through them.
    var trail by rememberSaveable { mutableStateOf(if (first == Sub.List || first.fromChat) listOf(first) else listOf(Sub.List, first)) }
    val sub = trail.last()
    val open = { page: Sub -> trail = trail + page }
    val back = { if (trail.size > 1) trail = trail.dropLast(1) else onBack() }
    val scroll = rememberScrollState()
    val companionScroll = rememberScrollState()
    val models = remember { ModelSettings(app, appNotices) }
    LaunchedEffect(Unit) { models.load() }
    BackHandler(sub != Sub.List, back)

    val choices = modelChoices(app)
    val approval by app.settings.approval.collectAsState()
    val name by app.settings.companionName.collectAsState()
    val accounts by app.connections.accounts.collectAsState()
    val services by app.connections.services.collectAsState()
    val connected by ScreenService.connected.collectAsState()
    val hidden by BackScreen.enabled.collectAsState()
    val control by ScreenService.control.collectAsState()
    val installed by app.environment.installed.collectAsState()
    val sync by app.sync.view.collectAsState()
    val version = appVersion()
    val updates = remember { Updates.of(app) }
    val found by updates.state.collectAsState()
    LaunchedEffect(Unit) { updates.check(force = false) }
    val newer = found.app?.takeIf { compareVersions(it, version) > 0 }
    val helperBehind = helperBehind(helperVersion(app), version, found.app)
    val appearance = remember { Appearance.of(app) }
    var query by rememberSaveable { mutableStateOf("") }
    var advancedQuery by rememberSaveable { mutableStateOf("") }
    // Read for the search only, at the first query; the advanced page reads its own each visit.
    val searched = remember { AdvancedSettingsModel(app) }
    LaunchedEffect(query.isNotBlank()) { if (query.isNotBlank() && searched.view().settings == null) searched.load() }

    Box(Modifier.fillMaxSize()) {
        when (sub) {
            Sub.List -> SettingsList(
                SettingsValues(
                    ai = choices.map { it.value.substringBefore('/') }.distinct().joinToString { providerName(it) }.ifEmpty { t("settings.ai.none") },
                    model = models.roles?.let { modelLabel(it.selector("default"), choices) },
                    version = newer?.let { t("update.new_version", "version" to it) } ?: if (helperBehind) t("back_screen.state.outdated") else version,
                    companion = name ?: t("omp.name"),
                    connections = services.filter { it.id in accounts }.joinToString { it.name }.ifEmpty { t("settings.ai.none") },
                    sync = t(if (sync.problem != null) "sync.row_failed" else if (sync.state.waiting.isNotEmpty() || sync.emptied.isNotEmpty()) "sync.row_waiting" else if (sync.state.connected) "sync.row_on" else "sync.row_off"),
                ),
                scroll, query, { query = it }, searched.view(), onBack,
            ) { page, prefill ->
                advancedQuery = prefill
                open(page)
            }
            Sub.Ai -> SettingsPage(t("settings.ai"), back) { AiSettings(app) { open(Sub.AddAi) } }
            Sub.AddAi -> SettingsPage(t("ai.add_ai"), back) { AddAi(app, back) }
            Sub.Models -> ModelPage(models.view(choices), back)
            Sub.Instructions -> InstructionsPage(app, back)
            Sub.Access -> AccessPage(app, back) {
                RowCard {
                    NavRow(t("settings.commands"), t(approval.title), { open(Sub.Commands) })
                    NavRow(t("settings.screen"), t(if (!connected && !hidden) "settings.screen.needs_access" else if (control) "settings.screen.on" else "settings.screen.off"), { open(Sub.Screen) })
                }
            }
            Sub.Commands -> SettingsPage(t("settings.commands"), back) {
                ApprovalChoices(approval) {
                    app.settings.setApproval(it)
                    app.agents.forEach { agent -> agent.reload() }
                }
                val standing by app.settings.standing.collectAsState()
                StandingRules(standing) { app.settings.setStanding(it, false) }
            }
            Sub.Screen -> SettingsPage(t("settings.screen"), back) { ScreenSettings(app) { open(Sub.Background) } }
            Sub.Background -> SettingsPage(t("back_screen.title"), back) { BackScreenSettings(app) }
            Sub.Companion -> CompanionSettings(app, companionScroll, open, back)
            Sub.Notes -> NotesPage(app, back)
            Sub.Connections -> ConnectionsPage(app, serviceSearch, onSearched, back)
            Sub.Sync -> SyncPage(app, back)
            Sub.Usage -> UsageSettings(app, back)
            Sub.System -> SettingsPage(t("settings.system"), back) {
                RowCard {
                    NavRow(t("settings.tools"), t("settings.tools_detail"), { open(Sub.Tools) })
                    NavRow(t("settings.storage"), t("settings.storage_detail"), { open(Sub.Storage) }, valueLines = 2)
                    NavRow(t("settings.advanced"), t("settings.advanced_detail"), { advancedQuery = ""; open(Sub.Advanced) }, valueLines = 3)
                }
            }
            Sub.Storage -> StorageSettings(app, back)
            Sub.Tools -> SettingsPage(t("settings.tools"), back) { ToolsSettings(app) }
            Sub.Advanced -> AdvancedSettings(app, back, advancedQuery)
            Sub.Appearance -> LanguageSettings(appearance, app.settings, back)
            Sub.About -> AboutPage(version, installed["omp"], back)
            Sub.Notice -> NoticePage(back)
        }
        Notice(appNotices, Modifier.align(Alignment.BottomCenter).systemBarsPadding().imePadding().padding(space16))
    }
}

/** A page under the top bar that scrolls as a whole. */
@Composable
internal fun SettingsPage(title: String, onBack: () -> Unit, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) =
    Framed(title, onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(space16), Arrangement.spacedBy(space12), content = content)
    }

/** The search field over the list of pages, or over the results once something is typed. */
@Composable
internal fun SettingsList(
    values: SettingsValues,
    scroll: ScrollState,
    query: String,
    onQuery: (String) -> Unit,
    advanced: AdvancedView,
    onBack: () -> Unit,
    onOpen: (Sub, query: String) -> Unit,
) {
    val clear = { onQuery("") }
    BackHandler(query.isNotEmpty(), clear)
    Framed(t("settings.title"), if (query.isEmpty()) onBack else clear) {
        SearchField(query, onQuery, t("advanced.search"), Modifier.padding(horizontal = space16, vertical = space8))
        if (query.isBlank()) Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = space16, vertical = space8),
            Arrangement.spacedBy(space8),
        ) {
            fun open(page: Sub) = { onOpen(page, "") }
            Section(t("settings.group.ai"))
            RowCard {
                NavRow(t("settings.ai"), values.ai, open(Sub.Ai))
                NavRow(t("settings.models"), values.model, open(Sub.Models))
                NavRow(t("settings.instructions"), t("settings.instructions_detail"), open(Sub.Instructions), valueLines = 2)
                NavRow(t("settings.usage"), t("settings.usage_detail"), open(Sub.Usage), valueLines = 2)
            }
            Section(t("settings.group.agent"))
            RowCard {
                NavRow(values.companion, t("settings.companion_detail"), open(Sub.Companion), valueLines = 2)
                NavRow(t("settings.notes"), t("settings.notes_detail"), open(Sub.Notes), valueLines = 2)
            }
            Section(t("settings.group.access"))
            RowCard {
                NavRow(t("settings.access"), t("settings.access_detail"), open(Sub.Access), valueLines = 2)
                NavRow(t("settings.connections"), values.connections, open(Sub.Connections))
                NavRow(t("sync.title"), values.sync, open(Sub.Sync))
            }
            Section(t("settings.group.app"))
            RowCard {
                NavRow(t("settings.appearance"), t("settings.appearance_detail"), open(Sub.Appearance), valueLines = 2)
                NavRow(t("settings.system"), t("settings.system_detail"), open(Sub.System), valueLines = 2)
                NavRow(t("settings.about"), values.version, open(Sub.About))
            }
        } else SearchResults(query, values.companion, advanced) { onOpen(it.page, it.query) }
    }
}

/** A name, the current value under it and a chevron; the whole row opens something. */
@Composable
internal fun NavRow(
    title: String,
    value: String?,
    onClick: () -> Unit,
    enabled: Boolean = true,
    titleStyle: TextStyle = Type.body,
    valueLines: Int = 1,
) = Row(
    Modifier.fillMaxWidth().pressable(onClick, enabled = enabled, shape = RowShape, role = Role.Button)
        .heightIn(min = 48.dp).padding(vertical = space8),
    Arrangement.spacedBy(space12), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = titleStyle, color = colors.ink)
        if (value != null) Text(value, style = Type.caption, color = colors.ink3, maxLines = valueLines, overflow = TextOverflow.Ellipsis)
    }
    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(22.dp), tint = colors.ink3)
}

private val Approval.title
    get() = when (this) {
        Approval.Auto -> "settings.approval.auto"
        Approval.Ask -> "settings.approval.ask"
        Approval.All -> "settings.approval.all"
    }

private val Approval.detail
    get() = when (this) {
        Approval.Auto -> "settings.approval.auto_detail"
        Approval.Ask -> "settings.approval.ask_detail"
        Approval.All -> "settings.approval.all_detail"
    }

/** Written to the file omp reads for every conversation, so a user's own edit of it shows here too. */
@Composable
private fun InstructionsPage(app: App, onBack: () -> Unit) = SettingsPage(t("settings.instructions"), onBack) {
    val saved = remember { app.environment.readInstructions() }
    var text by rememberSaveable { mutableStateOf(saved) }
    Field(text, { text = it }, t("settings.instructions"), kind = FieldKind.Lines, hint = t("instructions.hint"), help = t("instructions.help"))
    OmpButton(t("companion.save"), {
        app.environment.writeInstructions(text)
        app.agent.reload()
        onBack()
    }, enabled = text.trim() != saved)
}

@Composable
private fun StandingRules(rules: Set<Standing>, onRemove: (Standing) -> Unit) = Card(Modifier.fillMaxWidth()) {
    Text(t("standing.title"), style = Type.bodyStrong, color = colors.ink)
    Text(t(if (rules.isEmpty()) "standing.empty" else "standing.detail"), style = Type.caption, color = colors.ink3)
    for (rule in rules.sortedWith(compareBy({ it.project }, { it.command }))) key(rule) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(space8), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(rule.command, style = Type.code, color = colors.ink)
                Text(File(rule.project).name, style = Type.caption, color = colors.ink3)
            }
            OmpIconButton(Icons.Outlined.Close, t("screen_control.remove"), { onRemove(rule) })
        }
    }
}

@Composable
fun ApprovalChoices(current: Approval, onChoose: (Approval) -> Unit) = RowCard {
    Approval.entries.forEach {
        MarkRow(Mark.Radio, t(it.title), t(it.detail), it == current, { on -> if (on) onChoose(it) })
    }
}
