package sh.omp.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.omp.app.i18n.t

/** Only license texts that are in the assets are listed. */
private enum class License(val title: String, val kind: String, val file: String) {
    Omp("omp", "MIT", "omp-MIT.txt"),
    Pretendard("Pretendard", "OFL", "Pretendard-OFL.txt"),
    JetBrainsMono("JetBrains Mono", "OFL", "JetBrainsMono-OFL.txt"),
}

private enum class AboutSub { Info, Licenses }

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
        sub == AboutSub.Licenses -> SettingsPage(t("about.licenses"), up) {
            Card(Modifier.fillMaxWidth()) {
                License.entries.forEach { NavRow(it.title, it.kind, { license = it }) }
            }
        }
        else -> SettingsPage(t("settings.about"), onBack) {
            val open = LocalUriHandler.current
            Card(Modifier.fillMaxWidth()) {
                Version(t("about.app_version"), app)
                Version(t("about.omp_version"), omp ?: t("about.omp_missing"))
            }
            Text(t("about.unofficial"), Modifier.padding(horizontal = space4), style = Type.body, color = colors.ink2)
            Pair("omp.sh ↗", { open.openUri("https://omp.sh") }, "stencil.so ↗", { open.openUri("https://stencil.so") }, endKind = ButtonKind.Quiet)
            Card(Modifier.fillMaxWidth()) { NavRow(t("about.licenses"), null, { sub = AboutSub.Licenses }) }
        }
    }
}

@Composable
private fun Version(name: String, value: String) = Column(Modifier.padding(vertical = space8)) {
    Text(name, style = Type.body, color = colors.ink)
    Text(value, style = Type.captionNumber, color = colors.ink3)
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
