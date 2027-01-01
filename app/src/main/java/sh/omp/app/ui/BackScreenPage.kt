package sh.omp.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import sh.omp.app.App
import sh.omp.app.i18n.t
import sh.omp.app.screen.BackScreen
import sh.omp.app.screen.HelperState
import sh.omp.app.update.Updates

/** Working on the hidden screen: what it is, the helper app it needs, and the switch. */
@Composable
internal fun BackScreenSettings(app: App) {
    val context = LocalContext.current
    val on by BackScreen.enabled.collectAsState()
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<HelperState?>(null) }
    // The helper is installed and set up outside this app.
    LifecycleResumeEffect(Unit) {
        val job = scope.launch { state = app.background.state() }
        onPauseOrDispose { job.cancel() }
    }
    Card(Modifier.fillMaxWidth()) {
        Text(t("back_screen.about"), style = Type.body, color = colors.ink)
        Text(t("back_screen.limits"), style = Type.caption, color = colors.ink2)
    }
    val now = state
    RowCard {
        MarkRow(
            Mark.Switch, t("back_screen.switch"), t(if (now == HelperState.Ready) "back_screen.switch_detail" else "back_screen.switch_waits"),
            on, app.background::setEnabled, enabled = on || now == HelperState.Ready,
        )
        if (now != null && now != HelperState.Missing && now != HelperState.Foreign) {
            NavRow(t("back_screen.helper"), t("back_screen.state.${now.name.lowercase()}"), { app.background.helper()?.let(context::startActivity) })
        }
    }
    if (now == HelperState.Missing || now == HelperState.Foreign || now == HelperState.Outdated) Card(Modifier.fillMaxWidth()) {
        Text(t("back_screen.state.${now.name.lowercase()}"), style = Type.bodyStrong, color = colors.ink)
        Text(t(if (now == HelperState.Foreign) "back_screen.foreign_why" else "back_screen.get_why"), style = Type.body, color = colors.ink2)
        if (now != HelperState.Foreign) GetHelper()
    }
}

@Composable
private fun GetHelper() {
    val context = LocalContext.current
    val updates = remember { Updates.of(context) }
    val state by updates.state.collectAsState()
    val helper = state.helper
    val progress = helper.progress
    val apk = helper.apk
    when {
        progress != null -> ProgressBar(progress, t("update.downloading"))
        apk != null -> InstallApk(updates, apk, helper.handedOff) { updates.handOff(Updates.Target.Helper) }
        else -> OmpButton(t("back_screen.get"), { updates.download(Updates.Target.Helper) }, icon = Icons.Outlined.Download)
    }
    helper.problem?.let { Text(t(it), style = Type.caption, color = colors.red) }
}
