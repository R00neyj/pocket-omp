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
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.t
import sh.omp.app.screen.ScreenService
import sh.omp.app.update.Updates
import sh.omp.app.update.compareVersions
import java.io.File

internal enum class Sub { List, Ai, AddAi, Models, Instructions, Commands, Screen, Companion, Connections, Sync, Usage, Storage, Tools, Advanced, Appearance, About, Notice }

/** A page the search finds and the rows on it, by title key. The first row is the page itself, listed [under] another. */
internal class PageRows(val page: Sub, val rows: List<String>, val under: String = "settings.title")

/** Add a row here together with the row on its page, or the search does not find it. */
internal val SETTINGS_INDEX: List<PageRows> by lazy {
    listOf(
        PageRows(Sub.Ai, listOf("settings.ai", "ai.accounts", "ai.add_ai", "agy.login", "ai.keys")),
        PageRows(Sub.Models, listOf("settings.models") + MODEL_SLOTS.map { it.title }),
        PageRows(Sub.Instructions, listOf("settings.instructions")),
        PageRows(Sub.Commands, listOf("settings.commands") + Approval.entries.map { it.title } + "standing.title"),
        PageRows(Sub.Screen, listOf("settings.screen", "screen_control.access_title", "screen_control.allowed", "screen_control.notes")),
        PageRows(
            Sub.Companion,
            listOf(
                "settings.companion", "companion.name", "companion.morning", "companion.morning_time", "companion.calendar",
                "companion.notices", "companion.apps", "companion.notices_forget", "reach.widget", "reach.tile", "reach.assist",
                "companion.planned", "skills.title", "companion.memories",
            ),
        ),
        PageRows(Sub.Connections, listOf("settings.connections", "connections.add")),
        PageRows(Sub.Sync, listOf("sync.title", "sync.now", "sync.disconnect")),
        PageRows(Sub.Usage, listOf("settings.usage", "usage.limits", "usage.projects", "usage.sessions")),
        PageRows(Sub.Storage, listOf("settings.storage", "storage.installed", "storage.temporary", "storage.projects")),
        PageRows(
            Sub.Tools,
            listOf("settings.tools") + Environment.BUNDLES.filterNot { it.required }.map { it.title } +
                listOf("agy.name", "tools.update", "tools.restart", "tools.storage"),
        ),
        PageRows(Sub.Advanced, listOf("settings.advanced")),
        PageRows(Sub.Appearance, listOf("settings.appearance", "language.title", "keyboard.hide", "brightness.title", "language.add")),
        PageRows(Sub.About, listOf("settings.about", "update.app", "update.omp", "update.update", "about.licenses")),
        PageRows(Sub.Notice, listOf("notice.title"), under = "settings.about"),
    )
}

/** What the settings list shows next to each name; a null value is left out. */
class SettingsValues(
    val ai: String?,
    val model: String?,
    val commands: String,
    val screen: String,
    val tools: String?,
    val language: String,
    val version: String,
    val companion: String,
    val connections: String?,
    val sync: String?,
)

/** Pages a conversation opens; leaving one opened so goes back there. */
internal val Sub.fromChat get() = this == Sub.Companion || this == Sub.Connections

/** Starts at the page [first]. With [serviceSearch], the page of services starts at the search for one to add. */
@Composable
internal fun SettingsScreen(app: App, first: Sub, serviceSearch: String?, onSearched: () -> Unit, onBack: () -> Unit) {
    var sub by rememberSaveable { mutableStateOf(first) }
    val scroll = rememberScrollState()
    val models = remember { ModelSettings(app, appNotices) }
    LaunchedEffect(Unit) { models.load() }
    val toList = { sub = Sub.List }
    val leave = if (first.fromChat && sub == first) onBack else toList
    BackHandler(sub != Sub.List) { if (sub == Sub.AddAi) sub = Sub.Ai else leave() }

    val choices = modelChoices(app)
    val approval by app.settings.approval.collectAsState()
    val name by app.settings.companionName.collectAsState()
    val accounts by app.connections.accounts.collectAsState()
    val services by app.connections.services.collectAsState()
    val connected by ScreenService.connected.collectAsState()
    val control by ScreenService.control.collectAsState()
    val installed by app.environment.installed.collectAsState()
    val sync by app.sync.view.collectAsState()
    val version = appVersion()
    val updates = remember { Updates.of(app) }
    val found by updates.state.collectAsState()
    LaunchedEffect(Unit) { updates.check(force = false) }
    val newer = found.app?.takeIf { compareVersions(it, version) > 0 }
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
                    commands = t(approval.title),
                    screen = t(if (!connected) "settings.screen.needs_access" else if (control) "settings.screen.on" else "settings.screen.off"),
                    tools = installed["omp"]?.let { "omp $it" },
                    language = LocalLanguage.current.name,
                    version = newer?.let { t("update.new_version", "version" to it) } ?: version,
                    companion = name ?: t("omp.name"),
                    connections = services.filter { it.id in accounts }.joinToString { it.name }.ifEmpty { t("settings.ai.none") },
                    sync = t(if (sync.problem != null) "sync.row_failed" else if (sync.state.waiting.isNotEmpty() || sync.emptied.isNotEmpty()) "sync.row_waiting" else if (sync.state.connected) "sync.row_on" else "sync.row_off"),
                ),
                scroll, query, { query = it }, searched.view(), onBack,
            ) { page, prefill ->
                advancedQuery = prefill
                sub = page
            }
            Sub.Ai -> SettingsPage(t("settings.ai"), toList) { AiSettings(app) { sub = Sub.AddAi } }
            Sub.AddAi -> SettingsPage(t("ai.add_ai"), { sub = Sub.Ai }) { AddAi(app) { sub = Sub.Ai } }
            Sub.Models -> ModelPage(models.view(choices), toList)
            Sub.Instructions -> InstructionsPage(app, toList)
            Sub.Commands -> SettingsPage(t("settings.commands"), toList) {
                ApprovalChoices(approval) {
                    app.settings.setApproval(it)
                    app.agents.forEach { agent -> agent.reload() }
                }
                val standing by app.settings.standing.collectAsState()
                StandingRules(standing) { app.settings.setStanding(it, false) }
            }
            Sub.Screen -> SettingsPage(t("settings.screen"), toList) { ScreenSettings(app) }
            Sub.Companion -> CompanionSettings(app, leave)
            Sub.Connections -> ConnectionsPage(app, serviceSearch, onSearched, leave)
            Sub.Sync -> SyncPage(app, toList)
            Sub.Usage -> UsageSettings(app, toList)
            Sub.Storage -> StorageSettings(app, toList)
            Sub.Tools -> SettingsPage(t("settings.tools"), toList) { ToolsSettings(app) }
            Sub.Advanced -> AdvancedSettings(app, toList, advancedQuery)
            Sub.Appearance -> LanguageSettings(appearance, app.settings, toList)
            Sub.About -> AboutPage(version, installed["omp"], toList)
            Sub.Notice -> NoticePage(toList)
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
            Arrangement.spacedBy(space12),
        ) {
            fun open(page: Sub) = { onOpen(page, "") }
            Card(Modifier.fillMaxWidth()) {
                NavRow(t("settings.ai"), values.ai, open(Sub.Ai))
                NavRow(t("settings.models"), values.model, open(Sub.Models))
                NavRow(t("settings.instructions"), t("settings.instructions_detail"), open(Sub.Instructions), valueLines = 2)
            }
            Card(Modifier.fillMaxWidth()) {
                NavRow(t("settings.commands"), values.commands, open(Sub.Commands))
                NavRow(t("settings.screen"), values.screen, open(Sub.Screen))
            }
            Card(Modifier.fillMaxWidth()) {
                NavRow(t("settings.companion", "name" to values.companion), t("settings.companion_detail"), open(Sub.Companion))
                NavRow(t("settings.connections"), values.connections, open(Sub.Connections))
                NavRow(t("sync.title"), values.sync, open(Sub.Sync))
            }
            Card(Modifier.fillMaxWidth()) {
                NavRow(t("settings.usage"), t("settings.usage_detail"), open(Sub.Usage), valueLines = 2)
                NavRow(t("settings.storage"), t("settings.storage_detail"), open(Sub.Storage), valueLines = 2)
            }
            Card(Modifier.fillMaxWidth()) {
                NavRow(t("settings.tools"), values.tools, open(Sub.Tools))
                NavRow(t("settings.advanced"), t("settings.advanced_detail"), open(Sub.Advanced), valueLines = 3)
            }
            Card(Modifier.fillMaxWidth()) { NavRow(t("settings.appearance"), values.language, open(Sub.Appearance)) }
            Card(Modifier.fillMaxWidth()) { NavRow(t("settings.about"), values.version, open(Sub.About)) }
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
fun ApprovalChoices(current: Approval, onChoose: (Approval) -> Unit) = Card(Modifier.fillMaxWidth()) {
    Approval.entries.forEach {
        MarkRow(Mark.Radio, t(it.title), t(it.detail), it == current, { on -> if (on) onChoose(it) })
    }
}
