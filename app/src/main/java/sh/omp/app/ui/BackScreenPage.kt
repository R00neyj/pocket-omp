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
import sh.omp.app.update.compareVersions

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
    val version = helperVersion(app)
    if (now == HelperState.Missing || now == HelperState.Foreign) Card(Modifier.fillMaxWidth()) {
        Text(t("back_screen.state.${now.name.lowercase()}"), style = Type.bodyStrong, color = colors.ink)
        Text(t(if (now == HelperState.Foreign) "back_screen.foreign_why" else "back_screen.get_why"), style = Type.body, color = colors.ink2)
        if (now != HelperState.Foreign) GetHelper(t("back_screen.get"))
    } else if (now == HelperState.Outdated || helperBehind(version, appVersion(), Updates.of(app).state.collectAsState().value.app)) Card(Modifier.fillMaxWidth()) {
        Text(t("back_screen.state.outdated"), style = Type.bodyStrong, color = colors.ink)
        if (version != null) Text(t("update.installed", "version" to version), style = Type.captionNumber, color = colors.ink3)
        GetHelper(t("update.update"))
    }
}

/** The installed helper's version, looked at anew on every return: it is installed outside this app. */
@Composable
internal fun helperVersion(app: App): String? {
    var version by remember { mutableStateOf(app.background.helperVersion()) }
    LifecycleResumeEffect(Unit) {
        version = app.background.helperVersion()
        onPauseOrDispose {}
    }
    return version
}

/** The two apps are released together, so a helper older than this app, or than the newest release, can be updated. */
internal fun helperBehind(helper: String?, own: String, latest: String?) =
    helper != null && listOfNotNull(own, latest).any { compareVersions(it, helper) > 0 }

@Composable
internal fun GetHelper(label: String) {
    val context = LocalContext.current
    val updates = remember { Updates.of(context) }
    val state by updates.state.collectAsState()
    val helper = state.helper
    val progress = helper.progress
    val apk = helper.apk
    when {
        progress != null -> ProgressBar(progress, t("update.downloading"))
        apk != null -> InstallApk(updates, apk, helper.handedOff) { updates.handOff(Updates.Target.Helper) }
        else -> OmpButton(label, { updates.download(Updates.Target.Helper) }, icon = Icons.Outlined.Download)
    }
    helper.problem?.let { Text(t(it), style = Type.caption, color = colors.red) }
}
