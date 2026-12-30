package sh.omp.app.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.omp.app.App
import sh.omp.app.i18n.t
import sh.omp.app.screen.ScreenService
import java.text.Collator

@Composable
internal fun ScreenSettings(app: App, onBackground: () -> Unit) {
    val context = LocalContext.current
    val connected by ScreenService.connected.collectAsState()
    val control by ScreenService.control.collectAsState()
    Card(Modifier.fillMaxWidth()) {
        MarkRow(
            Mark.Switch, t("settings.screen"),
            t(if (!connected) "screen_control.needs_access" else if (control) "screen_control.on_detail" else "screen_control.off_detail"),
            control, { ScreenService.setControl(it) }, enabled = connected,
        )
    }
    val background by app.background.enabled.collectAsState()
    Card(Modifier.fillMaxWidth()) {
        NavRow(
            t("screen_control.background.title"),
            t(if (background) "screen_control.background.row_on" else "screen_control.background.row_off"), onBackground,
        )
    }
    if (!connected) Card(Modifier.fillMaxWidth()) {
        Text(t("screen_control.access_title"), style = Type.bodyStrong, color = colors.ink)
        Text(t("screen_control.access_help"), style = Type.body, color = colors.ink2)
        Pair(
            t("screen_control.app_info"),
            { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) },
            t("screen_control.access_settings"),
            { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
        )
    }
    val allowed by app.settings.allowedApps.collectAsState()
    val apps = remember(allowed) {
        val collator = Collator.getInstance()
        allowed.map { it to context.packageManager.label(it) }.sortedWith { a, b -> collator.compare(a.second, b.second) }
    }
    AllowedApps(apps) { app.settings.setAllowed(it, false) }
    Card(Modifier.fillMaxWidth()) {
        Text(t("screen_control.notes"), style = Type.bodyStrong, color = colors.ink)
        NOTES.forEach { Text("• " + t(it), style = Type.caption, color = colors.ink2) }
    }
}

private val NOTES = listOf(
    "screen_control.note.sent", "screen_control.note.first_app", "screen_control.note.touch", "screen_control.note.blocked",
    "screen_control.note.password", "screen_control.note.self", "screen_control.note.restart",
)

/** An app that was removed from the phone keeps its package name. */
private fun PackageManager.label(name: String): String = try {
    getApplicationLabel(getApplicationInfo(name, 0)).toString()
} catch (_: PackageManager.NameNotFoundException) {
    name
}

/** [apps] are pairs of package name and label, in the order shown. */
@Composable
fun AllowedApps(apps: List<kotlin.Pair<String, String>>, onRemove: (String) -> Unit) = Card(Modifier.fillMaxWidth()) {
    Text(t("screen_control.allowed"), style = Type.bodyStrong, color = colors.ink)
    if (apps.isEmpty()) Text(t("screen_control.allowed_empty"), style = Type.caption, color = colors.ink3)
    apps.forEach { (name, label) ->
        key(name) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(space8), Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = Type.body, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                OmpIconButton(Icons.Outlined.Close, t("screen_control.remove"), { onRemove(name) })
            }
        }
    }
}
