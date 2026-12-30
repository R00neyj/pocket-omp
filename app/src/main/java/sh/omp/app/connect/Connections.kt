package sh.omp.app.connect

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import sh.omp.app.acp.bool
import sh.omp.app.acp.int
import sh.omp.app.acp.obj
import sh.omp.app.acp.objects
import sh.omp.app.acp.string
import sh.omp.app.companion.readObject
import sh.omp.app.companion.writeAtomic
import sh.omp.app.i18n.say
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** A web service with an MCP server of its own. */
class Service(
    val id: String,
    /** The product's name, the same in every language. */
    val name: String,
    val url: String,
    val authorize: String,
    val token: String,
    val revoke: String,
    /** Where the app introduces itself; null when the user has to make an OAuth client. */
    val register: String? = null,
    val scopes: String? = null,
    /** Whether the user can allow changing things. */
    val canWrite: Boolean = false,
    /** Asked for only when they do, with another sign-in; null when the first one covers it. */
    val writeScope: String? = null,
    /** Tools never offered. */
    val withheld: Set<String> = emptySet(),
    val parameters: Map<String, String> = emptyMap(),
)

private fun google(id: String, name: String, host: String, scope: String, writeScope: String? = null, withheld: Set<String> = emptySet()) = Service(
    id, name, "https://$host.googleapis.com/mcp/v1", "https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token",
    "https://oauth2.googleapis.com/revoke", scopes = "https://www.googleapis.com/auth/$scope",
    canWrite = writeScope != null, writeScope = writeScope?.let { "https://www.googleapis.com/auth/$it" }, withheld = withheld,
    // Without these Google gives no refresh token the second time.
    parameters = mapOf("access_type" to "offline", "prompt" to "consent"),
)

val SERVICES = listOf(
    Service(
        "notion", "Notion", "https://mcp.notion.com/mcp", "https://mcp.notion.com/authorize", "https://mcp.notion.com/token", "https://mcp.notion.com/token",
        register = "https://mcp.notion.com/register", canWrite = true, parameters = mapOf("resource" to "https://mcp.notion.com/mcp"),
    ),
    google("gmail", "Gmail", "gmailmcp", "gmail.readonly"),
    // drive.file reaches only files this app made. Sharing could hand anything to anyone with a link.
    google("drive", "Google Drive", "drivemcp", "drive.readonly", "drive.file", withheld = setOf("share_file")),
)

/** An OAuth client, the app's identity towards a service. */
data class Client(val id: String, val secret: String?)

data class Account(
    val client: Client,
    val access: String,
    val refresh: String?,
    /** Epoch milliseconds. */
    val expires: Long,
    val writes: Boolean = false,
    /** The sign-in included [Service.writeScope]. */
    val wider: Boolean = false,
    /** The service took the sign-in back; only the user can renew it. */
    val ended: Boolean = false,
)

class RemoteTool(val name: String, val description: String, val schema: JsonObject?, val reads: Boolean)

/**
 * Sign-ins to web services and calls to their MCP servers. The tokens stay with the app, so a conversation sees only
 * what a service answers; but omp runs as the same Android user and could read the file (docs/safety.md).
 */
class Connections(
    private val file: File,
    private val scope: CoroutineScope,
    val services: List<Service> = SERVICES,
    /** Fixed, because Google compares the whole address with the one the user registered. */
    private val port: Int = 12798,
) {
    private val state: MutableStateFlow<Map<String, Account>>
    val accounts: StateFlow<Map<String, Account>> get() = state

    /** What the user made in Google's console, for all of its services. */
    private val _googleClient: MutableStateFlow<Client?>
    val googleClient: StateFlow<Client?> get() = _googleClient

    /** The service being signed in to. */
    private val _waiting = MutableStateFlow<String?>(null)
    val waiting: StateFlow<String?> = _waiting
    private val _failure = MutableStateFlow<Pair<String, String>?>(null)
    val failure: StateFlow<Pair<String, String>?> = _failure

    val redirect = "http://127.0.0.1:$port/callback"
    private var login: Job? = null
    private val renewing = Mutex()
    private val sessions = ConcurrentHashMap<String, McpClient.Session>()
    private val listed = ConcurrentHashMap<String, List<RemoteTool>>()

    init {
        val root = readObject(file)
        state = MutableStateFlow(root?.obj("accounts")?.mapNotNull { (id, value) -> (value as? JsonObject)?.let(::decode)?.let { id to it } }?.toMap().orEmpty())
        _googleClient = MutableStateFlow(root?.obj("google")?.let(::decodeClient))
    }

    /** Opens the service's page with [openUrl] and waits for the browser to come back. With [writes], also asks to change things. */
    fun connect(service: Service, client: Client?, writes: Boolean = false, openUrl: (String) -> Unit) {
        login?.cancel()
        _failure.value = null
        _waiting.value = service.id
        val job = scope.launch {
            try {
                val account = signIn(service, client, writes, openUrl)
                forget(service)
                put(service.id, account)
                if (writes && !account.writes) _failure.value = service.id to say("connections.write_refused")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failure.value = service.id to (e.message ?: e.toString())
            }
        }
        login = job
        job.invokeOnCompletion { if (login === job) _waiting.value = null }
    }

    fun cancel() {
        login?.cancel()
    }

    fun setWrites(service: Service, on: Boolean) {
        val account = state.value[service.id] ?: return
        put(service.id, account.copy(writes = on && service.canWrite && (service.writeScope == null || account.wider)))
    }

    fun disconnect(service: Service) {
        val account = state.value[service.id] ?: return
        forget(service)
        put(service.id, null)
        // Google takes back everything the client was granted, and with it the user's other Google services.
        if (state.value.values.any { it.client.id == account.client.id }) return
        scope.launch(Dispatchers.IO) {
            try {
                postForm(service.revoke, identify(account.client) + ("token" to (account.refresh ?: account.access)))
            } catch (_: IOException) {
                // The token is gone from here either way; the user can also remove the app on the service's site.
            }
        }
    }

    /** Null lets the user type another one. */
    fun setGoogleClient(client: Client?) {
        _googleClient.value = client
        save()
    }

    /** What may be called now: without the user's switch, only what the service marks as reading. */
    suspend fun tools(service: Service): List<RemoteTool> {
        val writes = account(service).writes
        return all(service).filter { it.reads || writes }
    }

    suspend fun call(service: Service, tool: String, arguments: JsonObject): JsonObject {
        val found = requireNotNull(all(service).firstOrNull { it.name == tool }) { "${service.name} has no tool $tool. See service_tools." }
        require(found.reads || account(service).writes) {
            "$tool can change things, and ${service.name} is connected for reading only." +
                if (service.canWrite) " The user can allow changes in Settings, Services." else " This app cannot change that."
        }
        return request(service, "tools/call", buildJsonObject { put("name", tool); put("arguments", arguments) })
    }

    private fun account(service: Service): Account {
        val account = checkNotNull(state.value[service.id]) { "${service.name} is not connected. Ask the user whether to connect it; if so, call service_connect." }
        check(!account.ended) { "The sign-in to ${service.name} has ended. Ask the user whether to connect it again; if so, call service_connect." }
        return account
    }

    private suspend fun all(service: Service): List<RemoteTool> {
        account(service)
        listed[service.id]?.let { return it }
        var tools: List<RemoteTool> = emptyList()
        var cursor: String? = null
        do {
            val page = request(service, "tools/list", buildJsonObject { cursor?.let { put("cursor", it) } })
            tools = tools + page.objects("tools").mapNotNull { tool ->
                val name = tool.string("name")?.takeIf { it !in service.withheld } ?: return@mapNotNull null
                RemoteTool(name, tool.string("description").orEmpty(), tool.obj("inputSchema"), tool.obj("annotations")?.bool("readOnlyHint") == true)
            }
            cursor = page.string("nextCursor")
        } while (cursor != null)
        listed[service.id] = tools
        return tools
    }

    private suspend fun request(service: Service, method: String, params: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        var token = access(service)
        var renewed = false
        var reopened = false
        while (true) {
            try {
                val session = sessions[service.id] ?: McpClient.open(service.url, token).also { sessions[service.id] = it }
                return@withContext McpClient.request(service.url, token, session, method, params)
            } catch (e: HttpException) {
                sessions.remove(service.id)
                when {
                    e.code == 401 && !renewed -> {
                        renewed = true
                        token = access(service, refused = token)
                    }
                    // A session the server has dropped.
                    (e.code == 404 || e.code == 400) && !reopened -> reopened = true
                    else -> throw IOException("${service.name}: ${e.message}")
                }
            }
        }
        @Suppress("UNREACHABLE_CODE") error("")
    }

    /** One at a time: a refresh token is often good for a single use. */
    private suspend fun access(service: Service, refused: String? = null): String = renewing.withLock {
        val account = account(service)
        if (account.access != refused && account.expires - System.currentTimeMillis() > EARLY_MS) return@withLock account.access
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                val refresh = account.refresh ?: throw HttpException(400, "no refresh token")
                val answer = postForm(
                    service.token,
                    identify(account.client) + mapOf("grant_type" to "refresh_token", "refresh_token" to refresh) + service.parameters.filterKeys { it == "resource" },
                )
                val next = accept(answer, account.client, account)
                update(service.id) { next.copy(writes = it.writes) }
                next.access
            } catch (e: HttpException) {
                if (e.code !in 400..401) throw IOException("${service.name}: ${e.message}")
                update(service.id) { it.copy(ended = true) }
                account(service).access
            }
        }
    }

    private suspend fun signIn(service: Service, given: Client?, writes: Boolean, openUrl: (String) -> Unit): Account {
        val client = given ?: withContext(Dispatchers.IO) { register(service) }
        val verifier = random()
        val state = random()
        val address = service.authorize + "?" + form(
            mapOf(
                "response_type" to "code", "client_id" to client.id, "redirect_uri" to redirect, "state" to state,
                "code_challenge" to challenge(verifier), "code_challenge_method" to "S256",
            ) + (service.scopes?.let { mapOf("scope" to listOfNotNull(it, service.writeScope.takeIf { writes }).joinToString(" ")) }.orEmpty()) + service.parameters,
        )
        val answer = awaitBrowser(state) { openUrl(address) }
        val code = answer["code"] ?: throw IOException(answer["error_description"] ?: answer["error"] ?: "no code")
        val granted = withContext(Dispatchers.IO) {
            postForm(
                service.token,
                identify(client) + mapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to redirect, "code_verifier" to verifier) +
                    service.parameters.filterKeys { it == "resource" },
            )
        }
        // The user can untick a single permission on Google's page.
        val wider = service.writeScope != null && service.writeScope in granted.string("scope").orEmpty().split(' ')
        return accept(granted, client, null).copy(writes = writes && service.canWrite && (service.writeScope == null || wider), wider = wider)
    }

    private fun register(service: Service): Client {
        val answer = postJson(requireNotNull(service.register) { "${service.name} needs a client" }, buildJsonObject {
            put("client_name", "Pocket omp")
            putJsonArray("redirect_uris") { add(redirect) }
            putJsonArray("grant_types") { add("authorization_code"); add("refresh_token") }
            putJsonArray("response_types") { add("code") }
            put("token_endpoint_auth_method", "none")
        })
        return Client(answer.string("client_id") ?: throw IOException("no client_id"), answer.string("client_secret"))
    }

    /** Any app can knock on the port, so whatever does not carry [state] is ignored. */
    private suspend fun awaitBrowser(state: String, onReady: () -> Unit): Map<String, String> = withContext(Dispatchers.IO) {
        ServerSocket().use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
            socket.soTimeout = 300
            onReady()
            val until = System.nanoTime() + LOGIN_NS
            while (System.nanoTime() < until) {
                ensureActive()
                val visitor = try {
                    socket.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                }
                try {
                    visitor.use { receive(it, state) }?.let { return@withContext it }
                } catch (_: IOException) {
                    // Gone, or not a browser.
                }
            }
            throw IOException(say("connections.timeout"))
        }
    }

    private fun accept(answer: JsonObject, client: Client, before: Account?): Account {
        val access = answer.string("access_token") ?: throw IOException("no access_token")
        val seconds = answer.int("expires_in") ?: DEFAULT_SECONDS
        return Account(
            client, access, answer.string("refresh_token") ?: before?.refresh, System.currentTimeMillis() + seconds * 1000L,
            before?.writes == true, before?.wider == true,
        )
    }

    private fun identify(client: Client) = mapOf("client_id" to client.id) + (client.secret?.let { mapOf("client_secret" to it) }.orEmpty())

    private fun forget(service: Service) {
        sessions.remove(service.id)
        listed.remove(service.id)
    }

    private fun put(id: String, account: Account?) {
        state.update { if (account == null) it - id else it + (id to account) }
        save()
    }

    /** Nothing when the user disconnected it meanwhile. */
    private fun update(id: String, change: (Account) -> Account) {
        state.update { all -> all[id]?.let { all + (id to change(it)) } ?: all }
        save()
    }

    @Synchronized
    private fun save() = writeAtomic(file, buildJsonObject {
        put("accounts", JsonObject(state.value.mapValues { (_, account) -> encode(account) }))
        _googleClient.value?.let { put("google", encode(it)) }
    }.toString())

    private fun encode(client: Client) = buildJsonObject {
        put("id", client.id)
        client.secret?.let { put("secret", it) }
    }

    private fun encode(account: Account) = buildJsonObject {
        put("client", encode(account.client))
        put("access", account.access)
        account.refresh?.let { put("refresh", it) }
        put("expires", account.expires)
        put("writes", account.writes)
        put("wider", account.wider)
        put("ended", account.ended)
    }

    private fun decodeClient(o: JsonObject) = o.string("id")?.let { Client(it, o.string("secret")) }

    private fun decode(o: JsonObject): Account? {
        return Account(
            o.obj("client")?.let(::decodeClient) ?: return null, o.string("access") ?: return null, o.string("refresh"),
            (o["expires"] as? JsonPrimitive)?.longOrNull ?: 0, o.bool("writes") == true, o.bool("wider") == true, o.bool("ended") == true,
        )
    }

    companion object {
        private const val EARLY_MS = 60_000L
        private const val LOGIN_NS = 10 * 60 * 1_000_000_000L
        private const val DEFAULT_SECONDS = 3600

        private fun random(): String = encode(ByteArray(32).also(SecureRandom()::nextBytes))
        private fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        internal fun challenge(verifier: String) = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    }
}
