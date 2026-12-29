package sh.omp.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import sh.omp.app.Settings.Approval
import sh.omp.app.i18n.Appearance
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.t
import sh.omp.app.screen.ScreenService
import sh.omp.app.update.Updates
import sh.omp.app.update.compareVersions

private enum class Sub { List, Ai, AddAi, Models, Commands, Screen, Companion, Tools, Advanced, Appearance, About }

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
)

@Composable
fun SettingsScreen(app: App, ai: Boolean = false, onBack: () -> Unit) {
    var sub by rememberSaveable { mutableStateOf(if (ai) Sub.Ai else Sub.List) }
    val scroll = rememberScrollState()
    val notices = remember { Notices() }
    val models = remember { ModelSettings(app, notices) }
    LaunchedEffect(Unit) { models.load() }
    val toList = { sub = Sub.List }
    BackHandler(sub != Sub.List) { sub = if (sub == Sub.AddAi) Sub.Ai else Sub.List }

    val choices = modelChoices(app)
    val approval by app.settings.approval.collectAsState()
    val name by app.settings.companionName.collectAsState()
    val connected by ScreenService.connected.collectAsState()
    val control by ScreenService.control.collectAsState()
    val installed by app.environment.installed.collectAsState()
    val version = appVersion()
    val updates = remember { Updates.of(app) }
    val found by updates.state.collectAsState()
    LaunchedEffect(Unit) { updates.check(force = false) }
    val newer = found.app?.takeIf { compareVersions(it, version) > 0 }
    val appearance = remember { Appearance.of(app) }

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
                ),
                scroll, onBack,
                { sub = Sub.Ai }, { sub = Sub.Models }, { sub = Sub.Commands }, { sub = Sub.Screen }, { sub = Sub.Companion }, { sub = Sub.Tools },
                { sub = Sub.Advanced }, { sub = Sub.Appearance }, { sub = Sub.About },
            )
            Sub.Ai -> SettingsPage(t("settings.ai"), toList) { AiSettings(app) { sub = Sub.AddAi } }
            Sub.AddAi -> SettingsPage(t("ai.add_ai"), { sub = Sub.Ai }) { AddAi(app) { sub = Sub.Ai } }
            Sub.Models -> ModelPage(models.view(choices), toList)
            Sub.Commands -> SettingsPage(t("settings.commands"), toList) {
                ApprovalChoices(approval) {
                    app.settings.setApproval(it)
                    app.agents.forEach { agent -> agent.reload() }
                }
            }
            Sub.Screen -> SettingsPage(t("settings.screen"), toList) { ScreenSettings(app) }
            Sub.Companion -> CompanionSettings(app, toList)
            Sub.Tools -> SettingsPage(t("settings.tools"), toList) { ToolsSettings(app) }
            Sub.Advanced -> AdvancedSettings(app, toList)
            Sub.Appearance -> LanguageSettings(appearance, toList)
            Sub.About -> AboutPage(version, installed["omp"], toList)
        }
        Notice(notices, Modifier.align(Alignment.BottomCenter).padding(space16))
    }
}

/** A page under the top bar that scrolls as a whole. */
@Composable
internal fun SettingsPage(title: String, onBack: () -> Unit, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) =
    Framed(title, onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(space16), Arrangement.spacedBy(space12), content = content)
    }

@Composable
fun SettingsList(
    values: SettingsValues,
    scroll: ScrollState,
    onBack: () -> Unit,
    onAi: () -> Unit,
    onModels: () -> Unit,
    onCommands: () -> Unit,
    onScreen: () -> Unit,
    onCompanion: () -> Unit,
    onTools: () -> Unit,
    onAdvanced: () -> Unit,
    onAppearance: () -> Unit,
    onAbout: () -> Unit,
) = SettingsPage(t("settings.title"), onBack, scroll) {
    Card(Modifier.fillMaxWidth()) {
        NavRow(t("settings.ai"), values.ai, onAi)
        NavRow(t("settings.models"), values.model, onModels)
    }
    Card(Modifier.fillMaxWidth()) {
        NavRow(t("settings.commands"), values.commands, onCommands)
        NavRow(t("settings.screen"), values.screen, onScreen)
    }
    Card(Modifier.fillMaxWidth()) { NavRow(t("settings.companion", "name" to values.companion), t("settings.companion_detail"), onCompanion) }
    Card(Modifier.fillMaxWidth()) {
        NavRow(t("settings.tools"), values.tools, onTools)
        NavRow(t("settings.advanced"), t("settings.advanced_detail"), onAdvanced, valueLines = 3)
    }
    Card(Modifier.fillMaxWidth()) { NavRow(t("settings.appearance"), values.language, onAppearance) }
    Card(Modifier.fillMaxWidth()) { NavRow(t("settings.about"), values.version, onAbout) }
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

@Composable
fun ApprovalChoices(current: Approval, onChoose: (Approval) -> Unit) = Card(Modifier.fillMaxWidth()) {
    Approval.entries.forEach {
        MarkRow(Mark.Radio, t(it.title), t(it.detail), it == current, { on -> if (on) onChoose(it) })
    }
}
