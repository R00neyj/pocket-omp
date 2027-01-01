package sh.omp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import sh.omp.app.App
import sh.omp.app.env.Environment
import sh.omp.app.env.Progress
import sh.omp.app.i18n.t

/** First setup, one thing at a time: the tools, then an AI. docs/design/screens/setup.md has the rules. */
@Composable
fun SetupScreen(app: App) {
    val installer = remember { Installer(app) }
    val installed by app.environment.installed.collectAsState()
    if (remember(installed) { app.environment.ready }) {
        AiSetup(app, installer.failed.orEmpty())
        return
    }
    val progress by app.environment.progress.collectAsState()
    var chosen by rememberSaveable { mutableStateOf(listOf("node", "python")) }
    ToolsStep(chosen, { id, on -> chosen = if (on) chosen + id else chosen - id }, progress, installer.error) {
        installer.install(Environment.BUNDLES.filter { it.required || it.id in chosen }.flatMap { it.packages }, restart = true)
    }
}

@Composable
private fun AiSetup(app: App, unfinished: List<String>) {
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var signedIn by rememberSaveable { mutableStateOf<String?>(null) }
    var keys by rememberSaveable { mutableStateOf(false) }
    val login = rememberLogin(app) {
        signedIn = picked
        app.agent.restart()
    }
    val models = modelChoices(app)
    // The name just picked reads better than a model's prefix, and is there before the agent is back.
    val names = signedIn?.let(::listOf) ?: models.map { it.value.substringBefore('/') }.distinct()
    val connected = names.isNotEmpty()
    // No extra press: the providers are what this step is for.
    LaunchedEffect(connected) { if (connected) login.close() else login.open() }
    AiStep(names, unfinished, keys, { keys = !keys }, app.settings::finishSetup, keyList = { KeysPanel(app) }) {
        LoginFlow(login) { picked = it }
    }
}

@Composable
internal fun ToolsStep(
    chosen: List<String>,
    onChoose: (String, Boolean) -> Unit,
    progress: Progress?,
    error: String?,
    onInstall: () -> Unit,
) = SetupPage(
    if (progress != null) PlanetState.Run else PlanetState.Idle,
    t("setup.tools_title"),
    t("setup.tools_body"),
    footer = {
        if (progress != null) {
            ProgressBar(progress.fraction, progress.label)
            Muted(t("setup.stay_open"))
        } else {
            if (error != null) Text(error, style = Type.caption, color = colors.red, maxLines = 6, overflow = TextOverflow.Ellipsis)
            OmpButton(t(if (error != null) "common.retry" else "setup.install"), onInstall)
        }
    },
) {
    Card(Modifier.fillMaxWidth()) {
        Environment.BUNDLES.forEach { bundle ->
            if (bundle.required) Column(Modifier.padding(vertical = space8)) {
                Text(t(bundle.title), style = Type.body, color = colors.ink)
                Text(t(bundle.detail), style = Type.caption, color = colors.ink3)
            } else MarkRow(
                Mark.Check, t(bundle.title), t(bundle.detail), bundle.id in chosen, { onChoose(bundle.id, it) },
                enabled = progress == null,
            )
        }
    }
    Muted(t("setup.tools_size"))
}

/** [names] are the connected providers; empty while there is none yet, and then [login] is shown. */
@Composable
internal fun AiStep(
    names: List<String>,
    unfinished: List<String>,
    keys: Boolean,
    onKeys: () -> Unit,
    onDone: () -> Unit,
    keyList: @Composable ColumnScope.() -> Unit,
    login: @Composable ColumnScope.() -> Unit,
) {
    val connected = names.isNotEmpty()
    SetupPage(
        PlanetState.Idle,
        t(if (connected) "setup.connected_title" else "setup.ai_title"),
        t(if (connected) "setup.connected_body" else "setup.ai_body"),
        footer = {
            if (connected) OmpButton(t("setup.start"), onDone)
            else OmpButton(t("setup.later"), onDone, kind = ButtonKind.Text)
        },
    ) {
        if (unfinished.isNotEmpty()) Muted(t("tools.partial", "names" to unfinished.joinToString()))
        if (connected) Card(Modifier.fillMaxWidth()) {
            names.forEach { Text(it, Modifier.padding(vertical = space4), style = Type.bodyStrong, color = colors.ink) }
        } else {
            Card(Modifier.fillMaxWidth(), login)
            OmpButton(t(if (keys) "setup.key_close" else "setup.key"), onKeys, kind = ButtonKind.Text)
            if (keys) keyList()
        }
    }
}

/** The hub's planet, a title and a sentence over [content]; [footer] stays at the bottom while they scroll. */
@Composable
internal fun SetupPage(
    planet: PlanetState,
    title: String,
    body: String,
    footer: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    val pane = colors.pane
    val bar = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    Column(Modifier.fillMaxSize().thinSides().background(pane).navigationBarsPadding().imePadding()) {
        Column(
            Modifier.weight(1f).drawWithContent {
                drawContent()
                // The planet thins out under the clock by itself; text would run into it.
                if (scroll.value > 0) drawRect(pane, size = Size(size.width, bar))
            }.verticalScroll(scroll),
        ) {
            HeroPlanet(planet, colors.isLight)
            Column(Modifier.padding(start = space16, end = space16, bottom = space16), Arrangement.spacedBy(space12)) {
                Text(title, Modifier.semantics { heading() }, style = Type.title, color = colors.ink)
                Text(body, style = Type.body, color = colors.ink2)
                content()
            }
        }
        Column(Modifier.padding(horizontal = space16, vertical = space8), Arrangement.spacedBy(space8), content = footer)
    }
}
