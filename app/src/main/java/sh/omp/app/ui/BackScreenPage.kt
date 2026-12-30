package sh.omp.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import sh.omp.app.App
import sh.omp.app.i18n.t
import sh.omp.app.screen.BackState
import sh.omp.app.screen.Connecting

private const val SHIZUKU = "https://github.com/RikkaApps/Shizuku/releases"
private const val AGENT_VSCREEN = "https://github.com/kilolonion/agent-vscreen/releases"

/** The experiment of working on Agent-VScreen's invisible screen. */
@Composable
internal fun BackScreenSettings(app: App) {
    val link = app.background
    val connected by link.connected.collectAsState()
    val enabled by link.enabled.collectAsState()
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<BackState?>(null) }
    var checks by remember { mutableIntStateOf(0) }
    // The user comes back from Agent-VScreen or Shizuku with something changed.
    LifecycleResumeEffect(connected, checks) {
        val job = scope.launch { state = link.state() }
        onPauseOrDispose { job.cancel() }
    }

    Card(Modifier.fillMaxWidth()) {
        Text(t("screen_control.background.about_title"), style = Type.bodyStrong, color = colors.ink)
        Text(t("screen_control.background.about"), style = Type.body, color = colors.ink2)
        Text(t("screen_control.background.needs"), style = Type.caption, color = colors.ink3)
        OmpButton(t("screen_control.background.get_shizuku") + " ↗", { uri.openUri(SHIZUKU) }, kind = ButtonKind.Text)
        OmpButton(t("screen_control.background.get_app") + " ↗", { uri.openUri(AGENT_VSCREEN) }, kind = ButtonKind.Text)
    }
    Card(Modifier.fillMaxWidth()) {
        Text(t("screen_control.background.state"), style = Type.bodyStrong, color = colors.ink)
        val now = state
        val lines = when {
            now == null -> listOf("checking")
            !now.installed -> listOf("not_installed")
            else -> listOf(
                if (now.genuine) "installed" else "not_genuine",
                if (now.reachable) "reachable" else "unreachable",
                if (now.ready) "ready" else "not_ready",
            ) + now.blocking.filter { it in BLOCKS }.map { "block.$it" }
        }
        lines.forEach { Text(t("screen_control.background.$it"), style = Type.body, color = colors.ink2) }
        OmpButton(t("screen_control.background.refresh"), { state = null; checks++ }, kind = ButtonKind.Text)
    }
    Card(Modifier.fillMaxWidth()) {
        if (connected) {
            Text(t("screen_control.background.connected"), style = Type.bodyStrong, color = colors.ink)
            Text(t("screen_control.background.connected_note"), style = Type.caption, color = colors.ink3)
            MarkRow(
                Mark.Switch, t("screen_control.background.switch"), t("screen_control.background.switch_detail"),
                enabled, link::setEnabled,
            )
            OmpButton(t("screen_control.background.disconnect"), link::disconnect, kind = ButtonKind.Quiet)
        } else {
            // Not saveable: the pasted text holds the token and is not kept.
            var pasted by remember { mutableStateOf("") }
            var result by remember { mutableStateOf<Connecting?>(null) }
            var busy by remember { mutableStateOf(false) }
            Field(
                pasted, { pasted = it; result = null }, t("screen_control.background.paste"), kind = FieldKind.Secret,
                help = t("screen_control.background.paste_help"), error = result?.let { t(it.message) },
            )
            OmpButton(t("screen_control.background.connect"), {
                busy = true
                scope.launch {
                    val came = link.connect(pasted)
                    busy = false
                    if (came == Connecting.Done) pasted = "" else result = came
                }
            }, enabled = pasted.isNotBlank() && !busy)
        }
    }
}

private val BLOCKS = setOf("service_off", "no_privilege", "user_stopped", "thermal_stop")

private val Connecting.message
    get() = "screen_control.background.result." + when (this) {
        Connecting.NotInstalled -> "not_installed"
        Connecting.NotGenuine -> "not_genuine"
        Connecting.NoToken -> "no_token"
        Connecting.BadCode -> "bad_code"
        Connecting.Done, Connecting.Unreachable -> "unreachable"
    }
