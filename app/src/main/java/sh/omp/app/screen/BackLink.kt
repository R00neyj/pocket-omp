package sh.omp.app.screen

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import sh.omp.app.App
import sh.omp.app.acp.array
import sh.omp.app.acp.bool
import sh.omp.app.acp.string
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.UUID

/** Agent-VScreen's state as the settings page shows it. */
class BackState(
    val installed: Boolean,
    /** The installed app is signed by its makers. */
    val genuine: Boolean,
    val reachable: Boolean,
    val ready: Boolean,
    /** Codes of what keeps it from working: service_off, no_privilege, user_stopped, thermal_stop. */
    val blocking: List<String>,
)

/** What connecting came to. */
enum class Connecting { Done, NotInstalled, NotGenuine, NoToken, BadCode, Unreachable }

/**
 * The user's connection to Agent-VScreen and the switch for using it. The token is kept in the app's private
 * files; omp runs as the same app and could read it.
 */
class BackLink(private val app: App) : BackClient, BackHost {
    private val file = File(app.filesDir, "background.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stored = try {
        if (file.exists()) Json.parseToJsonElement(file.readText()) as? JsonObject else null
    } catch (_: SerializationException) {
        null
    }

    @Volatile
    private var token = stored?.string("token")
    @Volatile
    private var port = PORTS.first
    @Volatile
    private var running: HttpURLConnection? = null
    private var ending: Job? = null
    private var closing: Job? = null

    private val _connected = MutableStateFlow(token != null)
    val connected: StateFlow<Boolean> = _connected
    private val _enabled = MutableStateFlow(token != null && stored?.bool("enabled") == true)
    /** The screen tools go to the background screen. */
    val enabled: StateFlow<Boolean> = _enabled

    val screen = BackScreen(this, this)

    /** Switches control off, so that the agent never moves to another screen without being allowed again. Main thread only. */
    fun setEnabled(on: Boolean) {
        if (on == _enabled.value) return
        ScreenService.setControl(false)
        _enabled.value = on && token != null
        save()
    }

    /** Main thread only. */
    fun disconnect() {
        setEnabled(false)
        _connected.value = false
        file.delete()
        // The word that ends the turn still needs the token.
        val last = ending
        scope.launch {
            last?.join()
            if (!_connected.value) token = null
        }
    }

    private fun save() {
        val value = token ?: return
        file.writeText(buildJsonObject { put("token", value); put("enabled", _enabled.value) }.toString())
    }

    fun end(release: Boolean) {
        val send = screen.end(release) ?: return
        ending = scope.launch { send() }
        closing?.cancel()
        // Long enough to answer "shall I send it?" while the page is still there.
        if (!release) closing = scope.launch {
            delay(KEPT_MS)
            screen.closeKept()
        }
    }

    /** Takes the message Agent-VScreen gives for an agent, or the one-time code in it. The text is not kept. */
    suspend fun connect(pasted: String): Connecting = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext Connecting.NotInstalled
        // Checked before a code is spent or a token stored.
        if (!genuine()) return@withContext Connecting.NotGenuine
        val setup = BackSetup.parse(pasted) ?: return@withContext Connecting.NoToken
        try {
            val value = setup.token ?: exchange(setup) ?: return@withContext Connecting.BadCode
            port = setup.port
            findPort(value) ?: return@withContext Connecting.Unreachable
            token = value
            _connected.value = true
            save()
            Connecting.Done
        } catch (_: IOException) {
            Connecting.Unreachable
        }
    }

    private fun exchange(setup: BackSetup): String? {
        val body = buildJsonObject { put("code", setup.code) }.toString()
        val reply = json(http(setup.port, "/v2/pair/exchange", body, token = null, timeout = SHORT_MS))
        return reply.string("token")?.takeIf { reply.bool("ok") == true && pingProof(it, "") != null }
    }

    suspend fun state(): BackState = withContext(Dispatchers.IO) {
        val installed = installed()
        var ping: JsonObject? = null
        var ready: JsonObject? = null
        if (installed) try {
            val value = token
            val found = if (value == null) null else findPort(value)
            ping = json(http(found ?: port, "/v2/ping", null, token = null, timeout = SHORT_MS))
            if (found != null) ready = json(http(found, "/v2/ready", null, value, SHORT_MS))
        } catch (_: IOException) {
        }
        val facts = ready ?: ping
        BackState(
            installed, installed && genuine(), reachable = ping?.string("app") == "agent-vscreen", ready = facts?.bool("ready") == true,
            blocking = facts?.array("blocking").orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
        )
    }

    private fun installed() = try {
        app.packageManager.getPackageInfo(PACKAGE_NAME, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun genuine() = app.packageManager.hasSigningCertificate(PACKAGE_NAME, CERTIFICATE, PackageManager.CERT_INPUT_SHA256)

    /** The port whose listener proves that it knows the token; another program may hold the first one. */
    private fun findPort(value: String): Int? {
        for (candidate in listOf(port) + PORTS.filter { it != port }) {
            val nonce = UUID.randomUUID().toString().replace("-", "")
            val (id, proof) = pingProof(value, nonce) ?: return null
            val you = try {
                json(http(candidate, "/v2/ping?me=$id&n=$nonce", null, token = null, timeout = SHORT_MS)).string("you")
            } catch (_: IOException) {
                continue
            }
            if (you == proof) return candidate.also { port = it }
        }
        return null
    }

    private fun json(body: ByteArray): JsonObject = try {
        Json.parseToJsonElement(body.decodeToString()) as? JsonObject ?: throw IOException("Not an object")
    } catch (e: SerializationException) {
        throw IOException("Not JSON", e)
    }

    /** One request to this phone alone: no proxy and no redirect. */
    private fun http(port: Int, path: String, body: String?, token: String?, timeout: Int): ByteArray {
        val connection = URL("http://127.0.0.1:$port$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = SHORT_MS
        connection.readTimeout = timeout
        connection.setRequestProperty("X-VScreen-Lang", "en")
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        if (timeout == COMMAND_MS) running = connection
        try {
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            // Errors come with a JSON body that names the code.
            val stream = if (connection.responseCode < 300) connection.inputStream else connection.errorStream
            return stream?.use { it.readBytes() } ?: throw IOException("HTTP ${connection.responseCode}")
        } finally {
            if (running === connection) running = null
            connection.disconnect()
        }
    }

    private fun authorized(): Pair<String, Int> {
        val value = token ?: throw ScreenException(backMessage("BAD_TOKEN"))
        if (!installed() || !genuine()) throw ScreenException("Agent-VScreen is not installed, or not the genuine app. Tell the user.")
        return value to (findPort(value) ?: throw ScreenException(backMessage("NOT_READY")))
    }

    override suspend fun run(args: List<String>): JsonObject = withContext(Dispatchers.IO) {
        val (value, port) = authorized()
        val body = buildJsonObject {
            putJsonArray("args") { args.forEach { add(it) } }
            put("session", SESSION)
            // The server runs a repeated id once, also when the connection is retried below this code.
            put("request_id", UUID.randomUUID().toString())
        }.toString()
        json(http(port, "/v2/run", body, value, COMMAND_MS))
    }

    override suspend fun shot(name: String): ByteArray = withContext(Dispatchers.IO) {
        val (value, port) = authorized()
        http(port, "/v2/shot/$name", null, value, SHORT_MS)
    }

    override fun abort() {
        val connection = running ?: return
        // Closing a socket is network work, which the main thread may not do.
        scope.launch { connection.disconnect() }
    }

    override suspend fun step(acts: Boolean) = ScreenService.active().backStep(acts)
    override suspend fun permit(app: String) = ScreenService.active().backPermit(app)
    override fun refusal(app: String) = BlockedApps.refusal(app, this.app.packageName)
    override fun requireActive() {
        ScreenService.active()
    }

    override fun launchable(app: String) = this.app.packageManager.getLaunchIntentForPackage(app) != null

    override fun requireHandOver() {
        if (this.app.agents.any { it.visible }) {
            throw ScreenException("The omp app is in front, so there is no app to hand over. Say it in the chat instead.")
        }
    }

    override suspend fun handOver(card: Handover, app: String) = ScreenService.active().handOver(card, app)

    override suspend fun jpeg(image: ByteArray, width: Int, height: Int): ByteArray = withContext(Dispatchers.Default) {
        val bitmap = BitmapFactory.decodeByteArray(image, 0, image.size) ?: throw ScreenException("The picture could not be read.")
        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
        ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    companion object {
        const val PACKAGE_NAME = "com.kilon.agentvscreen"
        private val CERTIFICATE = "56B14824549E698017EBA907CBC3347EE3A4BA30907EFBD6068EA51FF4495756"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        private const val SESSION = "omp-mobile"
        private const val SHORT_MS = 3_000
        private const val KEPT_MS = 60_000L
        /** A step may wait a minute for the user's confirmation, after a minute in the queue. */
        private const val COMMAND_MS = 150_000
    }
}
