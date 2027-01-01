package sh.omp.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.omp.app.App
import sh.omp.app.i18n.t
import sh.omp.app.update.Updates
import sh.omp.app.update.compareVersions
import java.io.File

/** Only license texts that are in the assets are listed. */
private enum class License(val title: String, val kind: String, val file: String) {
    Omp("omp", "MIT", "omp-MIT.txt"),
    Pretendard("Pretendard", "OFL", "Pretendard-OFL.txt"),
    JetBrainsMono("JetBrains Mono", "OFL", "JetBrainsMono-OFL.txt"),
    OmpKorean("omp-i18n-ko", "MIT", "omp-i18n-ko-MIT.txt"),
    Libraries("AndroidX, Kotlin, Commons Compress", "Apache 2.0", "Apache-2.0.txt"),
    Xz("XZ for Java", "0BSD", "XZ-0BSD.txt"),
    Mermaid("Mermaid", "MIT", "mermaid-MIT.txt"),
    MathJax("MathJax", "Apache 2.0", "Apache-2.0.txt"),
}

private enum class AboutSub { Info, Notice, Licenses }

@Composable
fun appVersion(): String {
    val context = LocalContext.current
    return context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
}

@Composable
fun AboutPage(app: String, omp: String?, onBack: () -> Unit) {
    var sub by rememberSaveable { mutableStateOf(AboutSub.Info) }
    var license by rememberSaveable { mutableStateOf<License?>(null) }
    val up = { if (license != null) license = null else sub = AboutSub.Info }
    BackHandler(sub != AboutSub.Info, up)

    val shown = license
    when {
        shown != null -> LicenseText(shown, up)
        sub == AboutSub.Notice -> NoticePage(up)
        sub == AboutSub.Licenses -> SettingsPage(t("about.licenses"), up) {
            RowCard {
                License.entries.forEach { NavRow(it.title, it.kind, { license = it }) }
            }
        }
        else -> SettingsPage(t("settings.about"), onBack) {
            val open = LocalUriHandler.current
            UpdateCards(app, omp)
            Text(t("about.unofficial"), Modifier.padding(horizontal = space4), style = Type.body, color = colors.ink2)
            Pair("omp.sh ↗", { open.openUri("https://omp.sh") }, "stencil.so ↗", { open.openUri("https://stencil.so") }, endKind = ButtonKind.Quiet)
            RowCard {
                NavRow(t("notice.title"), null, { sub = AboutSub.Notice })
                NavRow(t("about.licenses"), null, { sub = AboutSub.Licenses })
            }
        }
    }
}

/** The app and omp, each with its installed and newest version, and a button only when there is a newer one. */
@Composable
private fun UpdateCards(app: String, omp: String?) {
    val context = LocalContext.current
    val application = context.applicationContext as App
    val updates = remember { Updates.of(context) }
    val state by updates.state.collectAsState()
    val installer = remember { Installer(application) }
    val progress by application.environment.progress.collectAsState()
    LaunchedEffect(Unit) { updates.check(force = true) }

    Card(Modifier.fillMaxWidth()) {
        Version(t("update.app"), app, state.app, state.checking, state.appProblem)
        val newer = state.app != null && compareVersions(state.app!!, app) > 0
        val apk = state.own.apk
        val download = state.own.progress
        if (newer) state.notes?.takeIf { it.version == state.app }?.let { Markdown(it.text, Modifier.padding(bottom = space12)) }
        when {
            download != null -> ProgressBar(download, t("update.downloading"))
            apk != null -> InstallApk(updates, apk, state.own.handedOff) { updates.handOff(Updates.Target.App) }
            newer -> OmpButton(t("update.update"), { updates.download(Updates.Target.App) }, kind = ButtonKind.Quiet, icon = Icons.Outlined.Download)
        }
        state.own.problem?.let { Text(t(it), style = Type.caption, color = colors.red) }
    }
    val helper = helperVersion(application)
    if (helper != null) Card(Modifier.fillMaxWidth()) {
        Version(t("back_screen.helper"), helper, state.app, state.checking, state.appProblem)
        if (helperBehind(helper, app, state.app)) GetHelper(t("update.update"))
    }
    Card(Modifier.fillMaxWidth()) {
        Version(t("update.omp"), omp, state.omp, state.checking, state.ompProblem)
        val newer = omp != null && state.omp != null && compareVersions(state.omp!!, omp) > 0
        progress?.let { ProgressBar(it.fraction, it.label) }
        if (newer && progress == null) {
            val busy = application.agents.any { it.busy }
            OmpButton(t("update.update"), { installer.install(listOf("omp"), refresh = true, restart = true) }, kind = ButtonKind.Quiet, enabled = !busy, icon = Icons.Outlined.Download)
            if (busy) Muted(t("update.busy"))
        }
        installer.failed?.takeIf { it.isNotEmpty() }?.let { Muted(t("tools.partial", "names" to it.joinToString())) }
        installer.error?.let { Text(it, style = Type.caption, color = colors.red) }
    }
}

/**
 * Opens the system installer for [apk] by itself, once. Where installs from this app are not allowed yet,
 * the settings page that allows them comes first, and the installer follows on the way back.
 */
@Composable
internal fun InstallApk(updates: Updates, apk: File, handedOff: Boolean, onHandOff: () -> Unit) {
    val context = LocalContext.current
    fun allowed() = context.packageManager.canRequestPackageInstalls()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (allowed()) context.startActivity(updates.installer(apk))
    }
    val why = t("update.allow")
    fun open() {
        if (allowed()) {
            context.startActivity(updates.installer(apk))
        } else {
            Toast.makeText(context, why, Toast.LENGTH_LONG).show()
            permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
        }
    }
    LaunchedEffect(apk) {
        if (!handedOff) {
            onHandOff()
            open()
        }
    }
    if (!allowed()) Muted(why)
    OmpButton(t(if (allowed()) "update.open_installer" else "update.open_settings"), ::open, kind = ButtonKind.Quiet)
}

@Composable
private fun Version(name: String, installed: String?, latest: String?, checking: Boolean, problem: String?) =
    Column(Modifier.padding(vertical = space8)) {
        Text(name, style = Type.body, color = colors.ink)
        val have = if (installed == null) t("about.omp_missing") else t("update.installed", "version" to installed)
        val newest = when {
            problem != null -> t(problem)
            checking -> t("update.checking")
            latest != null -> t("update.latest", "version" to latest)
            else -> null
        }
        Text(listOfNotNull(have, newest).joinToString(" · "), style = Type.captionNumber, color = colors.ink3)
    }

/** A paragraph per item, unwrapped from the fixed width of the file. */
@Composable
private fun LicenseText(license: License, onBack: () -> Unit) {
    val context = LocalContext.current
    val paragraphs by produceState(emptyList<String>(), license) {
        value = withContext(Dispatchers.IO) {
            context.assets.open("licenses/${license.file}").bufferedReader().use { it.readText() }
                .replace("\r", "").split("\n\n").filter { it.isNotBlank() }
        }
    }
    Framed(license.title, onBack) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(space16), verticalArrangement = Arrangement.spacedBy(space12)) {
            items(paragraphs) { Text(it.trim('\n'), style = Type.caption, color = colors.ink2) }
        }
    }
}
