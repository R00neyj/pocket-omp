package sh.omp.app.acp

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import sh.omp.app.KeepAliveService
import sh.omp.app.Settings
import sh.omp.app.env.Environment
import sh.omp.app.mcp.McpServer
import java.io.File
import java.io.IOException
import java.util.Base64

sealed interface AgentStatus {
    data object Stopped : AgentStatus
    data object Starting : AgentStatus
    data object Ready : AgentStatus
    data class Failed(val message: String) : AgentStatus
}

data class SessionInfo(val id: String, val cwd: String, val title: String, val updatedAt: String)
data class Attachment(val mimeType: String, val bytes: ByteArray)

/** Something the agent is waiting for the user to decide. */
sealed class Prompt<T>(private val cancelled: T) {
    internal val answer = CompletableDeferred<T>()
    fun reply(value: T) = answer.complete(value)
    fun cancel() = answer.complete(cancelled)
}

class PermissionPrompt(val title: String, val detail: String, val options: List<Option>) : Prompt<String?>(null) {
    data class Option(val id: String, val name: String, val kind: String)
}

/** Everything a call would do. omp cuts titles at 80 characters, and what is cut off cannot be judged. */
internal fun describeCall(title: String, input: JsonObject?): String {
    val fields = input.orEmpty().filterKeys { it != "i" && it != "_i" }
    val body = fields.keys.firstOrNull { it == "command" || it == "code" }
    val rest = fields.filterKeys { it != body }.map { (name, value) -> "$name: ${(value as? JsonPrimitive)?.content ?: value}" }
    val head = if (body != null) (fields[body] as? JsonPrimitive)?.content ?: fields[body].toString() else title
    return (listOf(head) + rest).filter { it.isNotBlank() }.joinToString("\n")
}

class FormPrompt(val message: String, val schema: JsonObject) : Prompt<JsonObject?>(null)

/** Runs the agent process and holds the open conversation. State is confined to the main thread. */
class AgentController(
    private val context: Context,
    private val environment: Environment,
    private val settings: Settings,
    private val tools: McpServer,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val engine = AgentEngine.OMP

    val transcript = Transcript()
    val prompts = mutableStateListOf<Prompt<*>>()
    var status by mutableStateOf<AgentStatus>(AgentStatus.Stopped)
        private set
    var running by mutableStateOf(false)
        private set
    var sessions by mutableStateOf(emptyList<SessionInfo>())
        private set
    var project by mutableStateOf(settings.project?.let(::File)?.takeIf { it.isDirectory } ?: environment.projects)
        private set
    var visible = false
        set(value) {
            field = value
            if (value) KeepAliveService.clearAlert(context)
        }

    private class Connection(val process: Process, val stderr: ArrayDeque<String>) {
        lateinit var peer: JsonRpcPeer
        var canSteer = false
    }

    private var connection: Connection? = null
    private var sessionId by mutableStateOf<String?>(null)
    val currentSession get() = sessionId

    fun start() {
        if (connection != null || !environment.ready) return
        scope.launch { connect() }
    }

    /** Applies new credentials or a new binary. */
    fun restart() {
        val open = sessionId.takeIf { transcript.entries.isNotEmpty() }
        stop()
        if (!environment.ready) return
        scope.launch { connect(resume = open) }
    }

    fun stop() {
        val old = connection ?: return
        connection = null
        sessionId = null
        settle()
        status = AgentStatus.Stopped
        KeepAliveService.stop(context)
        old.process.destroy()
    }

    private suspend fun connect(resume: String? = null) {
        if (connection != null) return
        status = AgentStatus.Starting
        try {
            val next = withContext(Dispatchers.IO) { launchProcess() }
            connection = next
            val updates = Channel<JsonObject>(Channel.UNLIMITED)
            scope.launch {
                for (params in updates) {
                    if (params.string("sessionId") == sessionId) params.obj("update")?.let(transcript::apply)
                }
            }
            next.peer = JsonRpcPeer(
                input = next.process.inputStream,
                output = next.process.outputStream,
                scope = scope,
                onNotification = { method, params -> if (method == "session/update") updates.trySend(params) },
                onRequest = ::answer,
                onClosed = {
                    updates.close()
                    scope.launch { onExit(next) }
                },
            ).apply { start() }
            KeepAliveService.update(context, busy = false)

            val hello = next.peer.request("initialize", buildJsonObject {
                put("protocolVersion", 1)
                putJsonObject("clientInfo") { put("name", "omp-mobile"); put("version", "0.1.0") }
                putJsonObject("clientCapabilities") {
                    putJsonObject("fs") { put("readTextFile", false); put("writeTextFile", false) }
                    put("terminal", false)
                    putJsonObject("elicitation") { putJsonObject("form") {} }
                }
            }) as JsonObject
            next.canSteer = hello.obj("_meta")?.obj("steering")?.bool("supported") == true
            refreshSessions()
            val previous = resume?.let { id -> sessions.firstOrNull { it.id == id } }
            if (previous != null) load(previous) else create()
            status = AgentStatus.Ready
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
        }
    }

    private fun launchProcess(): Connection {
        val command = listOf(environment.binary(engine.binary).path) + engine.arguments + listOf("--config", environment.writePolicy().path)
        val process = environment.process(command, project, settings.variables.value).start()
        val stderr = ArrayDeque<String>()
        Thread({
            try {
                process.errorStream.bufferedReader().forEachLine { line ->
                    synchronized(stderr) {
                        stderr.addLast(line)
                        if (stderr.size > 40) stderr.removeFirst()
                    }
                }
            } catch (_: IOException) {
                // Closed with the process.
            }
        }, "agent-stderr").apply { isDaemon = true }.start()
        return Connection(process, stderr)
    }

    private fun onExit(ended: Connection) {
        if (connection !== ended) return
        fail(IOException("에이전트가 종료되었습니다"))
    }

    private fun fail(cause: Exception) {
        val old = connection
        connection = null
        sessionId = null
        settle()
        old?.process?.destroy()
        KeepAliveService.stop(context)
        val log = old?.stderr?.let { synchronized(it) { it.joinToString("\n") } }.orEmpty()
        status = AgentStatus.Failed(listOf(cause.message.orEmpty(), log).filter { it.isNotBlank() }.joinToString("\n\n"))
    }

    private fun settle() {
        prompts.toList().forEach { it.cancel() }
        running = false
        transcript.finishTurn()
    }

    fun openProject(directory: File) = act {
        project = directory
        settings.project = directory.path
        create()
    }

    fun newSession() = act { create() }

    fun openSession(info: SessionInfo) = act {
        project = File(info.cwd)
        settings.project = info.cwd
        load(info)
    }

    fun loadSessions() = act { refreshSessions() }

    private suspend fun create() {
        transcript.clear()
        sessionId = null
        val result = request("session/new") { session(project.path) }
        sessionId = result.string("sessionId")
        transcript.options = Transcript.parseOptions(result)
    }

    private suspend fun load(info: SessionInfo) {
        transcript.clear()
        // History is replayed before the reply arrives.
        sessionId = info.id
        val result = request("session/load") {
            put("sessionId", info.id)
            session(info.cwd)
        }
        transcript.options = Transcript.parseOptions(result)
        if (transcript.title == null) transcript.title = info.title
        transcript.finishTurn()
    }

    private fun JsonObjectBuilder.session(cwd: String) {
        put("cwd", cwd)
        putJsonArray("mcpServers") {
            addJsonObject {
                put("type", "http")
                put("name", "phone")
                put("url", tools.url)
                putJsonArray("headers") {
                    addJsonObject { put("name", "Authorization"); put("value", "Bearer ${tools.token}") }
                }
            }
        }
    }

    private suspend fun refreshSessions() {
        sessions = request("session/list") {}.objects("sessions").map {
            SessionInfo(
                id = it.string("sessionId").orEmpty(),
                cwd = it.string("cwd").orEmpty(),
                title = it.string("title")?.ifBlank { null } ?: "이름 없는 대화",
                updatedAt = it.string("updatedAt").orEmpty(),
            )
        }
    }

    fun setOption(option: ConfigOption, value: String) = act {
        val result = request("session/set_config_option") {
            put("sessionId", sessionId)
            put("configId", option.id)
            put("value", value)
        }
        transcript.options = Transcript.parseOptions(result)
    }

    fun send(text: String, images: List<Attachment> = emptyList()) {
        val target = sessionId ?: return
        val steer = running
        transcript.entries += Entry.User(text, images.size)
        act {
            val steering = steer && connection?.canSteer == true
            if (steering) {
                val outcome = request("_session/steering") { message(target, text, images) }
                when (outcome.string("outcome")) {
                    "injected" -> return@act
                    "failed" -> throw IOException(outcome.string("reason") ?: "메시지를 전달하지 못했습니다")
                }
            }
            turn(target, text, images)
        }
    }

    private suspend fun turn(target: String, text: String, images: List<Attachment>) {
        markRunning(true)
        try {
            val result = request("session/prompt") { message(target, text, images) }
            when (val reason = result.string("stopReason")) {
                "end_turn" -> if (!visible) KeepAliveService.alert(context, "작업 완료", transcript.title ?: text.take(80))
                "cancelled" -> transcript.entries += Entry.Notice("중지했습니다.")
                else -> transcript.entries += Entry.Notice("작업이 멈췄습니다: $reason", error = true)
            }
        } finally {
            if (sessionId == target) {
                transcript.finishTurn()
                markRunning(false)
            }
        }
        refreshSessions()
    }

    private fun markRunning(value: Boolean) {
        running = value
        if (connection != null) KeepAliveService.update(context, busy = value)
    }

    private fun JsonObjectBuilder.message(target: String, text: String, images: List<Attachment>) {
        put("sessionId", target)
        putJsonArray("prompt") {
            if (text.isNotEmpty()) addJsonObject { put("type", "text"); put("text", text) }
            images.forEach { image ->
                addJsonObject {
                    put("type", "image")
                    put("mimeType", image.mimeType)
                    put("data", Base64.getEncoder().encodeToString(image.bytes))
                }
            }
        }
    }

    fun cancel() {
        val target = sessionId ?: return
        val peer = connection?.peer ?: return
        prompts.toList().forEach { it.cancel() }
        scope.launch(Dispatchers.IO) {
            try {
                peer.notify("session/cancel", buildJsonObject { put("sessionId", target) })
            } catch (_: IOException) {
                // Already exiting; the reader reports it.
            }
        }
    }

    private suspend fun request(method: String, params: JsonObjectBuilder.() -> Unit): JsonObject {
        val peer = connection?.peer ?: throw IOException("에이전트가 실행 중이 아닙니다")
        return peer.request(method, buildJsonObject(params)) as? JsonObject ?: JsonObject(emptyMap())
    }

    /** Runs a user action; a failure shows in the conversation. */
    private fun act(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: RpcException) {
                transcript.entries += Entry.Notice(e.message.orEmpty(), error = true)
            } catch (e: IOException) {
                transcript.entries += Entry.Notice(e.message.orEmpty(), error = true)
            }
        }
    }

    private suspend fun answer(method: String, params: JsonObject): JsonElement = when (method) {
        "session/request_permission" -> {
            val call = params.obj("toolCall")
            // A request may name the call only by its id.
            val title = call?.string("title")?.ifBlank { null } ?: withContext(Dispatchers.Main) {
                transcript.entries.filterIsInstance<Entry.Tool>().lastOrNull { it.id == call?.string("toolCallId") }?.title.orEmpty()
            }
            val prompt = PermissionPrompt(
                title = title,
                detail = describeCall(title, call?.obj("rawInput")),
                options = params.objects("options").map {
                    PermissionPrompt.Option(it.string("optionId").orEmpty(), it.string("name").orEmpty(), it.string("kind").orEmpty())
                },
            )
            val choice = ask(prompt, prompt.title)
            buildJsonObject {
                putJsonObject("outcome") {
                    put("outcome", if (choice == null) "cancelled" else "selected")
                    if (choice != null) put("optionId", choice)
                }
            }
        }
        "elicitation/create" -> {
            val prompt = FormPrompt(params.string("message").orEmpty(), params.obj("requestedSchema") ?: JsonObject(emptyMap()))
            val content = ask(prompt, prompt.message)
            buildJsonObject {
                put("action", if (content == null) "cancel" else "accept")
                if (content != null) put("content", content)
            }
        }
        else -> throw RpcException(-32601, "Method not found: $method")
    }

    private suspend fun <T> ask(prompt: Prompt<T>, summary: String): T = withContext(Dispatchers.Main) {
        prompts += prompt
        if (!visible) KeepAliveService.alert(context, "확인이 필요합니다", summary.take(120))
        try {
            prompt.answer.await()
        } finally {
            prompts -= prompt
        }
    }
}
