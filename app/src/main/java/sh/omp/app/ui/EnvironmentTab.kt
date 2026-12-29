package sh.omp.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import sh.omp.app.App
import sh.omp.app.acp.OmpLogin
import sh.omp.app.env.Bundle
import sh.omp.app.env.Environment
import sh.omp.app.env.InstallException
import sh.omp.app.i18n.t

/** Installs outlive the screen that started them. */
private val installs = CoroutineScope(SupervisorJob() + Dispatchers.Main)

private class Installer(private val app: App) {
    /** Packages whose setup did not finish; null until an install ends. */
    var failed by mutableStateOf<List<String>?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun install(names: List<String>, refresh: Boolean = false, restart: Boolean = false) {
        failed = null
        error = null
        installs.launch {
            try {
                val result = app.environment.install(names, refresh)
                if (restart) app.agent.restart()
                failed = result
            } catch (e: InstallException) {
                error = e.message
            }
        }
    }
}

@Composable
private fun InstallState(app: App, installer: Installer) {
    val progress by app.environment.progress.collectAsState()
    progress?.let { ProgressBar(it.fraction, it.label) }
    installer.failed?.let {
        Muted(if (it.isEmpty()) t("tools.done") else t("tools.partial", "names" to it.joinToString()))
    }
    installer.error?.let { Text(it, style = Type.caption, color = colors.red) }
}

@Composable
fun SetupScreen(app: App) {
    val installer = remember { Installer(app) }
    val progress by app.environment.progress.collectAsState()
    var chosen by remember { mutableStateOf(setOf("base", "node", "python")) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("π", fontSize = 44.sp, color = Palette.accent)
        Text("개발 환경 설치", fontSize = 22.sp)
        Muted("필요한 도구를 고르면 이 폰에 바로 설치합니다. 나중에 설정의 개발 도구에서 추가할 수도 있습니다. 기본 구성은 약 170MB를 내려받으니 Wi-Fi 연결을 권장합니다.")
        Environment.BUNDLES.forEach { bundle ->
            BundleRow(bundle) {
                Checkbox(bundle.id in chosen, { on -> chosen = if (on) chosen + bundle.id else chosen - bundle.id }, enabled = !bundle.required && progress == null)
            }
        }
        InstallState(app, installer)
        Button(
            { installer.install(Environment.BUNDLES.filter { it.id in chosen }.flatMap { it.packages }, restart = true) },
            Modifier.fillMaxWidth(), enabled = progress == null,
        ) { Text("설치 시작") }
    }
}

@Composable
private fun BundleRow(bundle: Bundle, action: @Composable () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(bundle.title, style = Type.body)
        // The Go detail is the one that is a sentence rather than command names.
        Muted(if (bundle.id == "go") t("tools.go_detail") else bundle.detail)
    }
    action()
}

@Composable
fun ToolsSettings(app: App) {
    val installer = remember { Installer(app) }
    val installed by app.environment.installed.collectAsState()
    val progress by app.environment.progress.collectAsState()
    val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    Card(Modifier.fillMaxWidth()) {
        Heading(t("settings.tools"))
        Environment.BUNDLES.filter { !it.required }.forEach { bundle ->
            BundleRow(bundle) {
                if (app.environment.has(bundle, installed)) Muted(t("tools.installed"))
                else OmpButton(t("tools.install"), { installer.install(bundle.packages) }, Modifier.width(IntrinsicSize.Max), ButtonKind.Quiet, progress == null)
            }
        }
        InstallState(app, installer)
    }
    Card(Modifier.fillMaxWidth()) {
        Heading("omp ${installed["omp"].orEmpty()}")
        Muted(t("tools.update_help"))
        OmpButton(t("tools.update"), { installer.install(installed.keys.toList(), refresh = true, restart = true) }, kind = ButtonKind.Quiet, enabled = progress == null && !app.agent.busy)
        OmpButton(t("tools.restart"), { app.agent.restart() }, kind = ButtonKind.Quiet, enabled = !app.agent.busy)
    }
    Card(Modifier.fillMaxWidth()) {
        Heading(t("tools.storage"))
        Muted(t("tools.storage_help"))
        OmpButton(t("tools.storage_allow"), {
            storage.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }, kind = ButtonKind.Quiet)
    }
}

@Composable
fun AiSettings(app: App) {
    LoginPanel(app)
    KeysPanel(app)
}

@Composable
private fun LoginPanel(app: App) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val login = remember {
        OmpLogin(scope, app.environment, openUrl = { url ->
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: ActivityNotFoundException) {
                // No browser: the message panel still tells the user to finish there.
            }
        }, onSignedIn = { app.agent.restart() })
    }
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    DisposableEffect(login) { onDispose { login.close() } }
    val models = modelChoices(app)
    Card(Modifier.fillMaxWidth()) {
        Heading(t("ai.login"))
        val names = models.map { it.value.substringBefore('/') }.distinct()
        Muted(if (names.isEmpty()) t("ai.none") else t("ai.connected", "names" to names.joinToString(), "count" to models.size))
        OmpButton(t(if (open) "ai.close" else "ai.open"), { open = !open; if (open) login.open() else login.close() }, kind = ButtonKind.Quiet)
        if (!open) return@Card
        login.message?.let { Muted(it) }
        val providers = login.providers
        val chosen = login.chosen
        when {
            chosen != null -> {
                Text(chosen, style = Type.bodyStrong)
                if (login.url != null) {
                    Muted(t("ai.browser_help"))
                    OmpButton(t("ai.browser_again"), { login.openAgain() }, kind = ButtonKind.Quiet)
                }
                OmpButton(t("ai.other"), { login.open() }, kind = ButtonKind.Text)
            }
            providers == null && login.message == null -> Muted(t("field.checking"))
            providers == null -> OmpButton(t("common.retry"), { login.open() }, kind = ButtonKind.Quiet)
            else -> {
                SearchField(query, { query = it }, t("conversation.search"))
                val shown = providers.withIndex().filter { it.value.contains(query.trim(), true) }
                if (shown.isEmpty()) Muted(t("field.no_match", "query" to query.trim()))
                shown.forEach { (index, name) -> NavRow(name, null, { login.login(index) }) }
            }
        }
    }
    login.question?.let { question ->
        var value by remember(question) { mutableStateOf("") }
        // Only the cancel button ends a sign-in; a stray tap outside must not.
        Ask(t("ai.question"), onDismiss = {}) {
            Text(question, style = Type.body, color = colors.ink2)
            if (login.url != null) Muted(t("ai.question_help"))
            Field(value, { value = it }, t("ai.answer"), kind = FieldKind.Code)
            if (login.url != null) OmpButton(t("ai.browser_again"), { login.openAgain() }, kind = ButtonKind.Text)
            OmpButton(t("ai.ok"), { login.answer(value.trim()) }, enabled = value.isNotBlank())
            OmpButton(t("ai.cancel"), { login.open() }, kind = ButtonKind.Quiet)
        }
    }
}

@Composable
private fun Ask(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) = Dialog(onDismiss) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(space4), Arrangement.spacedBy(space8)) {
            Text(title, style = Type.heading, color = colors.ink)
            content()
        }
    }
}

private val KEY_NAMES = listOf("ANTHROPIC_API_KEY", "OPENAI_API_KEY", "GEMINI_API_KEY", "OPENROUTER_API_KEY", "GH_TOKEN")

@Composable
private fun KeysPanel(app: App) {
    val variables by app.settings.variables.collectAsState()
    var editing by remember { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Heading(t("ai.keys"))
        (KEY_NAMES + variables.keys).distinct().forEach { name ->
            key(name) { NavRow(name, t(if (name in variables) "ai.saved" else "ai.unset"), { editing = name }, titleStyle = Type.code) }
        }
        OmpButton(t("ai.add"), { editing = "" }, kind = ButtonKind.Text)
    }
    editing?.let { initial ->
        var name by remember(initial) { mutableStateOf(initial) }
        var value by remember(initial) { mutableStateOf("") }
        fun save(next: String?) {
            app.settings.setVariable(name, next)
            editing = null
            app.agent.restart()
        }
        Ask(initial.ifEmpty { t("ai.variable") }, onDismiss = { editing = null }) {
            if (initial.isEmpty()) Field(name, { name = it.trim() }, t("ai.name"), kind = FieldKind.Code)
            Field(value, { value = it }, t("ai.value"), kind = FieldKind.Secret)
            Muted(t("ai.restart_note"))
            OmpButton(t("ai.save"), { save(value.trim()) }, enabled = value.isNotBlank() && ENV_NAME.matches(name) && !app.agent.busy)
            if (name in variables) OmpButton(t("ai.delete"), { save(null) }, kind = ButtonKind.Quiet, enabled = !app.agent.busy)
            else OmpButton(t("ai.cancel"), { editing = null }, kind = ButtonKind.Quiet)
        }
    }
}

private val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
