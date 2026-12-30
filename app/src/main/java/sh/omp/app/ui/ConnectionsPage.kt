package sh.omp.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import sh.omp.app.App
import sh.omp.app.connect.Client
import sh.omp.app.connect.Service
import sh.omp.app.i18n.t

private const val GOOGLE_GUIDE = "https://developers.google.com/workspace/guides/configure-mcp-servers"

/** Web services the conversations may read. docs/connections.md has the rules. */
@Composable
internal fun ConnectionsPage(app: App, onBack: () -> Unit) = SettingsPage(t("settings.connections"), onBack) {
    val connections = app.connections
    val google by connections.googleClient.collectAsState()
    val accounts by connections.accounts.collectAsState()
    Text(t("connections.sent"), Modifier.padding(horizontal = space4), style = Type.caption, color = colors.ink2)
    val (ready, needClient) = connections.services.partition { it.register != null || google != null || it.id in accounts }
    ready.forEach { key(it.id) { ServiceCard(app, it, google) } }
    if (needClient.isNotEmpty()) GoogleClient(app, needClient)
    if (google != null) OmpButton(t("connections.google_forget"), { connections.setGoogleClient(null) }, kind = ButtonKind.Text)
}

@Composable
private fun ServiceCard(app: App, service: Service, google: Client?) = Card(Modifier.fillMaxWidth()) {
    val connections = app.connections
    val context = LocalContext.current
    val accounts by connections.accounts.collectAsState()
    val waiting by connections.waiting.collectAsState()
    val failure by connections.failure.collectAsState()
    val account = accounts[service.id]
    fun connect(writes: Boolean) = connections.connect(service, (google ?: account?.client).takeIf { service.register == null }, writes) { context.browse(it) }
    Text(service.name, style = Type.bodyStrong, color = colors.ink)
    Text(
        t(
            when {
                account == null -> "settings.ai.none"
                account.ended -> "connections.ended"
                account.writes -> "connections.writing"
                else -> "connections.reading"
            },
        ),
        style = Type.caption, color = colors.ink3,
    )
    failure?.takeIf { it.first == service.id }?.let { Text(t("connections.failed", "why" to it.second), style = Type.caption, color = colors.red) }
    when {
        waiting == service.id -> {
            Text(t("ai.waiting"), style = Type.caption, color = colors.ink2)
            OmpButton(t("ai.cancel"), connections::cancel, kind = ButtonKind.Text)
        }
        account == null -> OmpButton(t("connections.connect"), { connect(false) }, kind = ButtonKind.Quiet)
        else -> {
            if (account.ended) OmpButton(t("connections.again"), { connect(account.writes) }, kind = ButtonKind.Quiet)
            else if (service.canWrite) MarkRow(
                Mark.Switch, t("connections.writes"), t(if (service.writeScope == null) "connections.writes_detail" else "connections.writes_own"), account.writes,
                { on -> if (on && service.writeScope != null && !account.wider) connect(true) else connections.setWrites(service, on) },
            )
            OmpButton(t("connections.disconnect"), { connections.disconnect(service) }, kind = ButtonKind.Text)
        }
    }
}

/** Google has no way for an app to introduce itself, so the user makes a client of their own once. */
@Composable
private fun GoogleClient(app: App, services: List<Service>) = Card(Modifier.fillMaxWidth()) {
    val context = LocalContext.current
    var id by rememberSaveable { mutableStateOf("") }
    // Not kept in the saved state, which the system writes to disk.
    var secret by remember { mutableStateOf("") }
    Text(services.joinToString { it.name }, style = Type.bodyStrong, color = colors.ink)
    Text(t("connections.google_help"), style = Type.caption, color = colors.ink3)
    OmpButton(t("connections.google_guide"), { context.browse(GOOGLE_GUIDE) }, kind = ButtonKind.Quiet)
    Field(app.connections.redirect, null, t("connections.redirect"), kind = FieldKind.Code)
    Field(id, { id = it }, t("connections.client_id"), kind = FieldKind.Code)
    Field(secret, { secret = it }, t("connections.client_secret"), kind = FieldKind.Secret)
    OmpButton(t("companion.save"), { app.connections.setGoogleClient(Client(id.trim(), secret.trim())) }, enabled = id.isNotBlank() && secret.isNotBlank())
}
