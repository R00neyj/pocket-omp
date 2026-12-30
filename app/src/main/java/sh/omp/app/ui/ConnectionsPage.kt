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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import sh.omp.app.App
import sh.omp.app.companion.ServiceNews
import sh.omp.app.connect.Client
import sh.omp.app.connect.Found
import sh.omp.app.connect.Registry
import sh.omp.app.connect.Service
import sh.omp.app.connect.hostOf
import sh.omp.app.connect.merge
import sh.omp.app.i18n.t

private const val GOOGLE_GUIDE = "https://developers.google.com/workspace/guides/configure-mcp-servers"

/** Web services the conversations may read. docs/connections.md has the rules. */
@Composable
internal fun ConnectionsPage(app: App, search: String?, onSearched: () -> Unit, onBack: () -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    if (adding || search != null) {
        val close = { adding = false; onSearched() }
        BackHandler(onBack = close)
        key(search) { AddService(app, search.orEmpty(), close) }
    } else SettingsPage(t("settings.connections"), onBack, scroll) { Services(app) { adding = true } }
}

@Composable
private fun Services(app: App, onAdd: () -> Unit) {
    val connections = app.connections
    val services by connections.services.collectAsState()
    val google by connections.googleClient.collectAsState()
    val accounts by connections.accounts.collectAsState()
    Text(t("connections.sent"), Modifier.padding(horizontal = space4), style = Type.caption, color = colors.ink2)
    val (ready, needClient) = services.partition { it.register != null || it.added || google != null || it.id in accounts }
    ready.forEach { key(it.id) { ServiceCard(app, it, google) } }
    OmpButton(t("connections.add"), onAdd, kind = ButtonKind.Quiet, icon = Icons.Outlined.Add)
    if (needClient.isNotEmpty()) GoogleClient(app, needClient)
    var forgetting by remember { mutableStateOf(false) }
    if (google != null) OmpButton(t("connections.google_forget"), { forgetting = true }, kind = ButtonKind.Text)
    if (forgetting) ConfirmSheet(
        t("connections.google_forget_title"), t("connections.google_forget_lost"), t("connections.google_forget"),
        { forgetting = false }, { connections.setGoogleClient(null) },
    )
}

@Composable
private fun ServiceCard(app: App, service: Service, google: Client?) = Card(Modifier.fillMaxWidth()) {
    val connections = app.connections
    val context = LocalContext.current
    val accounts by connections.accounts.collectAsState()
    val waiting by connections.waiting.collectAsState()
    val failure by connections.failure.collectAsState()
    val account = accounts[service.id]
    var leaving by remember { mutableStateOf(false) }
    if (leaving) {
        // A service the user added goes off the list with its sign-in; the others only sign out.
        if (service.added) ConfirmSheet(
            t("connections.remove_title", "name" to service.name), t("connections.remove_lost"), t("connections.remove"),
            { leaving = false }, { connections.remove(service) },
        ) else ConfirmSheet(
            t("connections.disconnect_title", "name" to service.name), t("connections.disconnect_lost"), t("connections.disconnect"),
            { leaving = false }, { connections.disconnect(service) },
        )
    }
    fun connect(writes: Boolean) = connections.connect(service, (google ?: account?.client).takeIf { service.register == null && !service.added }, writes) { context.browse(it) }
    Text(service.name, style = Type.bodyStrong, color = colors.ink)
    if (service.added) Text(hostOf(service.url), style = Type.caption, color = colors.ink2)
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
        account == null -> {
            OmpButton(t("connections.connect"), { connect(false) }, kind = ButtonKind.Quiet)
            if (service.added) OmpButton(t("connections.remove"), { leaving = true }, kind = ButtonKind.Text)
        }
        else -> {
            if (account.ended) OmpButton(t("connections.again"), { connect(account.writes) }, kind = ButtonKind.Quiet)
            else {
                if (service.canWrite) MarkRow(
                    Mark.Switch, t("connections.writes"), t(service.writeHelp), account.writes,
                    { on -> if (on && service.writeScope != null && !account.wider) connect(true) else connections.setWrites(service, on) },
                )
                if (service.id in ServiceNews.ALLOWED) MarkRow(
                    Mark.Switch, t("connections.briefs"), t("connections.briefs_detail"), account.briefs,
                    { connections.setBriefs(service, it) },
                )
            }
            OmpButton(t(if (service.added) "connections.remove" else "connections.disconnect"), { leaving = true }, kind = ButtonKind.Text)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddService(app: App, search: String, onBack: () -> Unit) = Framed(t("connections.add"), onBack) {
    var query by rememberSaveable { mutableStateOf(search) }
    var listed by remember { mutableStateOf<List<Found>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<Found?>(null) }
    val typed = query.trim()
    val address = typed.startsWith("https://")
    LaunchedEffect(typed) {
        listed = emptyList()
        status = null
        if (typed.length < 2 || address) return@LaunchedEffect
        status = "connections.searching"
        delay(400)
        status = try {
            listed = withContext(Dispatchers.IO) { Registry.search(typed) }
            null
        } catch (_: IOException) {
            "connections.search_failed"
        }
    }
    SearchField(query, { query = it }, t("connections.search"), Modifier.padding(horizontal = space16, vertical = space8))
    val shown = if (address) listOf(Found(hostOf(typed), typed)) else merge(typed, listed)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = space16, vertical = space8)) {
        item { Text(t("connections.search_help"), style = Type.caption, color = colors.ink3) }
        items(shown, key = { it.url }) { NavRow(it.name, listOf(source(it), it.description).filter(String::isNotEmpty).joinToString("\n"), { chosen = it }, valueLines = 3) }
        item {
            val line = status ?: "connections.search_none".takeIf { shown.isEmpty() }
            if (line != null) Text(t(line), Modifier.padding(vertical = space8), style = Type.caption, color = colors.ink3)
        }
    }
    chosen?.let { found ->
        ModalBottomSheet(
            { chosen = null }, sheetState = feltSheetState(),
            containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) { Confirm(app, found) { chosen = null; onBack() } }
    }
}

/** Where it runs and who put it on the list, since a name can be anyone's. */
@Composable
private fun source(found: Found) = when {
    found.known -> t("connections.official", "host" to found.host)
    found.publisher != null && !found.ownDomain -> t("connections.published", "host" to found.host, "who" to found.publisher)
    else -> found.host
}

@Composable
private fun Confirm(app: App, found: Found, onAdded: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(start = space16, end = space16, bottom = space12), Arrangement.spacedBy(space12),
) {
    val context = LocalContext.current
    var service by remember { mutableStateOf<Service?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(found) {
        try {
            service = app.connections.look(found)
        } catch (e: IOException) {
            failure = e.message ?: e.toString()
        }
    }
    Text(found.name, style = Type.heading, color = colors.ink)
    Text(t("connections.address", "host" to found.host), style = Type.body, color = colors.ink2)
    val ready = service
    when {
        failure != null -> Text(t("connections.failed", "why" to failure!!), style = Type.body, color = colors.red)
        ready == null -> Text(t("connections.checking"), style = Type.body, color = colors.ink3)
        ready.authorize.isEmpty() -> Text(t("connections.no_login"), style = Type.body, color = colors.ink2)
        else -> Text(t("connections.login_at", "host" to hostOf(ready.authorize)), style = Type.body, color = colors.ink2)
    }
    Text(t(if (found.known) "connections.trust_known" else "connections.trust"), style = Type.caption, color = colors.ink3)
    OmpButton(t("connections.connect"), {
        ready?.let {
            app.connections.add(it)
            app.connections.connect(it, null) { url -> context.browse(url) }
            onAdded()
        }
    }, enabled = ready != null)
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
