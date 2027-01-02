package sh.omp.app.acp

import sh.omp.app.i18n.say
import sh.omp.app.i18n.speaking
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import sh.omp.app.App
import sh.omp.app.KeepAliveService
import sh.omp.app.Quick
import sh.omp.app.QuickWidget
import sh.omp.app.Settings
import sh.omp.app.companion.AppContext
import sh.omp.app.companion.COMPANION
import sh.omp.app.companion.DreamStore
import sh.omp.app.companion.Memories
import sh.omp.app.companion.Memory
import sh.omp.app.companion.News
import sh.omp.app.companion.NewsStore
import sh.omp.app.companion.weekOf
import sh.omp.app.companion.writeInstructions
import sh.omp.app.companion.Skills
import sh.omp.app.companion.chatFiles
import sh.omp.app.companion.companionFolder
import sh.omp.app.companion.eraseFiles
import sh.omp.app.env.Environment
import sh.omp.app.mcp.McpServer
import sh.omp.app.screen.BackScreen
import sh.omp.app.screen.Draft
import sh.omp.app.screen.ScreenService
import sh.omp.app.ui.Format
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.Base64
import java.util.concurrent.TimeUnit

sealed interface AgentStatus {
    data object Stopped : AgentStatus
    data object Starting : AgentStatus
    data object Ready : AgentStatus
    data class Failed(val message: String) : AgentStatus
}

data class SessionInfo(val id: String, val cwd: String, val title: String, val updatedAt: String)

private fun instant(time: String): Instant = try {
    OffsetDateTime.parse(time).toInstant()
} catch (_: DateTimeParseException) {
    Instant.MIN
}

/** The sessions of every engine, newest first, each with whose it is. One engine's list alone keeps its own order. */
internal fun <T> mergeSessions(lists: List<Pair<T, List<SessionInfo>>>): List<Pair<T, SessionInfo>> {
    val all = lists.flatMap { (owner, sessions) -> sessions.map { owner to it } }
    return if (lists.count { it.second.isNotEmpty() } < 2) all else all.sortedByDescending { instant(it.second.updatedAt) }
}

/** What became of the words that began a new conversation: they did, the app acted on them, or they stay to be changed. */
enum class Begun { Conversation, Done, Refused }

/** The one conversation a terminal omp of its own holds while it is shared. */
internal class Sharing(val task: AgentTask) {
    var job: Job? = null
    var omp: SharedOmp? = null
    /** The app's omp was told to let go of the conversation, so it must load it again. */
    var closed = false
    var ending = false
    var link by mutableStateOf<String?>(null)
}

private const val SHARED_LOOK_MS = 2_000L
/** The wake lock lapses after an hour, which an idle share would pass without anyone renewing it. */
private const val SHARED_AWAKE_LOOKS = 300

/** How long a stopped engine may take to leave before it is killed. */
private const val END_SECONDS = 5L

/** How long a command waits for omp's list of them. */
private const val COMMANDS_WAIT = 5_000L

/** ACP's error for "sign in first". */
private const val AUTH_REQUIRED = -32000

/** Where the next conversation starts, the same for every engine. */
class ProjectChoice(private val settings: Settings, environment: Environment) {
    var current by mutableStateOf(settings.project?.let(::File)?.takeIf { it.isDirectory } ?: environment.projects)
        private set

    fun choose(directory: File) {
        current = directory
        settings.project = directory.path
    }
}
data class Attachment(val mimeType: String, val bytes: ByteArray)

/** Something the agent is waiting for the user to decide. */
sealed class Prompt<T>(private val cancelled: T) {
    internal val answer = CompletableDeferred<T>()
    fun reply(value: T) = answer.complete(value)
    fun cancel() = answer.complete(cancelled)
}

class PermissionPrompt(
    val title: String,
    val detail: String,
    val options: List<Option>,
    val kind: Kind = Kind.Command,
    /** Why the agent wants it, in its own words. */
    val why: String? = null,
    /** Keeps the exact command from being asked about again in this project; null when it must be asked each time. */
    val remember: (() -> Unit)? = null,
    /** What would run. The user is asked about it in a sentence, and sees it on request. */
    val command: String? = null,
    /** Where it would run, if not in the project. */
    val folder: String? = null,
) : Prompt<String?>(null) {
    /** [title] is the key of the question, where the app has no sentence of its own for the request. */
    enum class Kind(val title: String) { Command("approval.other_title"), Delete("approval.delete_title"), Send("approval.send_title"), Other("approval.other_title") }
    data class Option(val id: String, val name: String, val kind: String)

    fun allowAlways() {
        remember?.invoke()
        reply(options.firstOrNull { it.kind == "allow_once" }?.id)
    }
}

/** Everything a call would do. omp cuts titles at 80 characters, and what is cut off cannot be judged. */
internal fun describeCall(title: String, input: JsonObject?): String {
    val fields = input.orEmpty().filterKeys { it != "i" && it != "_i" }
    val body = fields.keys.firstOrNull { it == "command" || it == "code" }
    val rest = fields.filterKeys { it != body }.map { (name, value) -> "$name: ${(value as? JsonPrimitive)?.content ?: value}" }
    val head = if (body != null) (fields[body] as? JsonPrimitive)?.content ?: fields[body].toString() else title
    return (listOf(head) + rest).filter { it.isNotBlank() }.joinToString("\n")
}

/** agy's own names for a call, turned into the ones omp uses; its bookkeeping (waits, summaries) is left out. */
internal fun plainInput(input: JsonObject?): JsonObject? = when {
    input == null -> null
    "CommandLine" in input -> JsonObject(listOf("CommandLine" to "command", "Cwd" to "cwd").mapNotNull { (from, to) -> input[from]?.let { to to it } }.toMap())
    "ToolName" in input && "Arguments" in input -> when (val given = input.getValue("Arguments")) {
        is JsonObject -> given
        is JsonPrimitive -> runCatching { Json.parseToJsonElement(given.content) as JsonObject }.getOrDefault(input)
        else -> input
    }
    else -> input
}

class FormPrompt(val message: String, val schema: JsonObject) : Prompt<JsonObject?>(null)

/** What the user should feel while the app is open. */
enum class Moment { Reply, AgentReply, Ask, Fail }

/** One conversation. Several can work at the same time in one agent process. */
class AgentTask(val id: String, val cwd: String, /** The one lasting chat with the assistant. */ val companion: Boolean = false) {
    val transcript = Transcript()
    val prompts = mutableStateListOf<Prompt<*>>()
    var running by mutableStateOf(false)
        internal set
    /** Prompts not yet answered; more than one when the user added to a turn under way. */
    internal var turns = 0
    /** What the user has typed here and not sent. */
    var draft by mutableStateOf("")
    /** Pictures attached to [draft]. */
    val images = mutableStateListOf<Attachment>()
    /** When the current turn began. */
    var startedAt by mutableLongStateOf(0)
        internal set
    var waitingSince by mutableLongStateOf(0)
        internal set

    /** The steps since the user's last message. */
    private val turn get() = transcript.entries.let { all -> all.subList(all.indexOfLast { it is Entry.User } + 1, all.size) }
    val activity: Entry.Tool? get() = transcript.entries.asReversed().asSequence().filterIsInstance<Entry.Tool>().firstOrNull { it.running }
    val changedFiles: Int get() = turn.filterIsInstance<Entry.Tool>().flatMap { it.diffs }.distinctBy { it.path }.size
    private val lastOnScreen get() = turn.lastOrNull { it is Entry.Tool && ("screen_" in it.called || "app_open" in it.called) } as Entry.Tool?
    /** It waits for the answer to a message it wants to send. */
    internal val sending get() = running && turn.any { it is Entry.Tool && it.running && SCREEN_SEND in it.called }
    internal val usedScreen get() = lastOnScreen != null
    /** The user's screen, until it says with screen_done that it needs it no more. On the hidden one it is in nobody's way. */
    internal val usesScreen get() = !BackScreen.on && needsScreen
    /** Either screen. */
    internal val needsScreen get() = lastOnScreen?.let { SCREEN_DONE !in it.called } == true
    internal val leftScreen get() = lastOnScreen?.let { SCREEN_DONE in it.called } == true

    internal fun settle() {
        prompts.toList().forEach { it.cancel() }
        running = false
        transcript.finishTurn()
    }
}

private const val SCREEN_DONE = "screen_done"
private const val SCREEN_SEND = "screen_send"

/**
 * Runs one engine's process and holds its conversations. State is confined to the main thread.
 * [fleet] holds every controller: they share the foreground service.
 */
class AgentController(
    private val context: Context,
    private val environment: Environment,
    private val settings: Settings,
    private val tools: McpServer,
    private val memories: Memories,
    private val skills: Skills,
    private val news: NewsStore,
    val engine: AgentEngine,
    private val projectChoice: ProjectChoice,
    private val fleet: MutableList<AgentController>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val background get() = (context.applicationContext as App).background

    /** Conversations open in the process, by session id. */
    private val tasks = mutableStateMapOf<String, AgentTask>()
    var current by mutableStateOf<AgentTask?>(null)
        private set
    private val empty = Transcript()

    val transcript get() = current?.transcript ?: empty
    val prompts: List<Prompt<*>> get() = current?.prompts.orEmpty()
    val running get() = current?.running == true
    /** Some conversation is working, not necessarily the one on screen. */
    val busy get() = tasks.values.any { it.running } || sharing != null
    private var sharing by mutableStateOf<Sharing?>(null)
    /** Whether [task] is being shared, so that the app does not write to it. */
    fun isShared(task: AgentTask?) = task != null && sharing?.task === task
    /** The link of the conversation being shared, once there is one. */
    val sharedLink get() = sharing?.link
    /** A sharing omp on its way out, which may still be writing its conversation. */
    private var closing: Job? = null
    val waiting: List<AgentTask> get() = tasks.values.filter { it.prompts.isNotEmpty() }.sortedBy { it.waitingSince }
    val working: List<AgentTask> get() = tasks.values.filter { it.running && it.prompts.isEmpty() && !it.companion }.sortedByDescending { it.startedAt }
    fun task(session: String) = tasks[session]
    /** A conversation is at work on the screen right now. */
    internal val workingScreen get() = tasks.values.any { it.running && it.usesScreen }
    fun isRunning(session: String) = tasks[session]?.running == true
    fun isWaiting(session: String) = tasks[session]?.prompts?.isNotEmpty() == true
    /** A conversation is at work in [directory], or above it where it can reach into it. */
    fun worksIn(directory: File) = (tasks.values.filter { it.running || it.prompts.isNotEmpty() } + listOfNotNull(sharing?.task))
        .any { directory.startsWith(it.cwd) || File(it.cwd).startsWith(directory) }

    /** The limits of the connected accounts, as omp reports them. */
    suspend fun usageReports(): JsonObject = request("_omp/usage") {}

    var status by mutableStateOf<AgentStatus>(AgentStatus.Stopped)
        private set
    var sessions by mutableStateOf(emptyList<SessionInfo>())
        private set
    val project get() = projectChoice.current
    /** The engine said no account is signed in. */
    var signedOut by mutableStateOf(false)
        private set

    val moments = MutableSharedFlow<Moment>(extraBufferCapacity = 8)
    /** Typed commands that change which screen is shown. */
    val screens = MutableSharedFlow<AppCommand>(extraBufferCapacity = 4)

    var visible by mutableStateOf(false)
        private set

    fun show(on: Boolean) {
        visible = on
        if (on) KeepAliveService.clearAlert(context)
        // What was asked in here would lie hidden behind the app the agent goes on in.
        else for (task in tasks.values) if (task.usesScreen) task.prompts.forEach(::askOnCard)
    }

    private fun askOnCard(prompt: Prompt<*>) = if (prompt is PermissionPrompt) ScreenService.approve(prompt) else ScreenService.askToReturn()

    /** The conversation whose page is open. With the app in front, what is said there is read as it arrives. */
    var open: AgentTask? = null

    private fun fail(transcript: Transcript, message: String) {
        transcript.entries += Entry.Notice(message, error = true)
        if (visible) moments.tryEmit(Moment.Fail)
    }

    private class Connection(val process: Process, val stderr: ArrayDeque<String>, val toolKind: String?) {
        lateinit var peer: JsonRpcPeer
        var canSteer = false
    }

    private var connection: Connection? = null
    /** The attempt to connect that has no process yet. One that is no longer this ends the process it started. */
    private var starting: Any? = null
    val currentSession get() = current?.id

    fun start() {
        if (connection == null && starting == null) begin()
    }

    /** Applies new credentials or a new binary. */
    fun restart() {
        stop()
        begin()
    }

    /** Also opens again what is on screen, which the new process knows nothing of. */
    private fun begin() {
        if (!engine.ready || !settings.noticeAgreed.value) return
        val attempt = Any()
        starting = attempt
        status = AgentStatus.Starting
        signedOut = false
        scope.launch { connect(attempt, resume = currentSession) }
    }

    /** Applies changed settings without cutting off work: at once when idle, else when the last task ends. */
    fun reload() {
        stale = busy
        if (!busy) restart()
    }

    private var stale = false

    fun stop() {
        if (starting != null) status = AgentStatus.Stopped
        starting = null
        val old = connection ?: return
        connection = null
        settle()
        status = AgentStatus.Stopped
        keepAlive()
        end(old.process)
    }

    /** Also kills a process that ignores being asked to leave. Only this one: a replacement may already run. */
    private fun end(process: Process) {
        process.destroy()
        scope.launch(Dispatchers.IO) { if (!process.waitFor(END_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly() }
    }

    /** Stops and drops the list too, when the engine itself is removed. */
    fun remove() {
        stop()
        status = AgentStatus.Stopped
        current = null
        sessions = emptyList()
        signedOut = false
    }

    /** The service stays while any engine's process lives. */
    private fun keepAlive() {
        if (fleet.all { it.connection == null }) KeepAliveService.stop(context)
        else KeepAliveService.update(context, fleet.any { it.busy })
    }

    private suspend fun connect(attempt: Any, resume: String?) {
        closing?.join()
        if (starting !== attempt) return
        var made: Connection? = null
        try {
            val next = withContext(Dispatchers.IO) { launchProcess() }
            if (starting !== attempt) return end(next.process)
            made = next
            starting = null
            connection = next
            val updates = Channel<Pair<String, JsonObject>>(Channel.UNLIMITED)
            scope.launch {
                for ((method, params) in updates) {
                    if (connection !== next) break
                    val id = params.string("sessionId") ?: continue
                    // A new session reports its commands before the reply that names it.
                    if (method == "session/update") params.obj("update")?.let { update ->
                        val target = task(id, if (id == settings.companion) companionHome.path else project.path)
                        target.transcript.apply(update)
                        // The name the user gave outlasts the engine's own, and the assistant's chat is called like the assistant.
                        if (update.string("sessionUpdate") == "session_info_update") {
                            if (target.companion) target.transcript.title = companionName
                            else if (!engine.extras) settings.name(id)?.let { target.transcript.title = it }
                        }
                        if (update.string("status") == "completed") leaveScreen(target)
                    }
                    else if (engine.extras) tasks[id]?.transcript?.let { chore(it, method, params) }
                }
            }
            next.peer = JsonRpcPeer(
                name = engine.id,
                input = next.process.inputStream,
                output = next.process.outputStream,
                scope = scope,
                onNotification = { method, params -> if (method == "session/update" || method.startsWith("_omp/")) updates.trySend(method to params) },
                onRequest = ::answer,
                onClosed = {
                    updates.close()
                    scope.launch { onExit(next) }
                },
            ).apply { start() }
            keepAlive()

            val hello = next.peer.request("initialize", buildJsonObject {
                put("protocolVersion", 1)
                putJsonObject("clientInfo") { put("name", "pocket-omp"); put("version", "0.1.0") }
                putJsonObject("clientCapabilities") {
                    putJsonObject("fs") { put("readTextFile", false); put("writeTextFile", false) }
                    put("terminal", false)
                    putJsonObject("elicitation") { putJsonObject("form") {} }
                }
            }) as JsonObject
            if (connection !== next) return
            next.canSteer = hello.obj("_meta")?.obj("steering")?.bool("supported") == true
            try {
                refreshSessions()
                if (resume != null && currentSession == resume) showAgain(resume)
                status = AgentStatus.Ready
                ready()
                if (engine.extras) companionTask()
            } catch (e: RpcException) {
                if (!signedOut) throw e
                // The process is fine; signing in is what is missing.
                status = AgentStatus.Ready
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Stopped or replaced meanwhile, its end is no failure of what runs now.
            val current = if (made == null) starting === attempt else connection === made
            if (current) fail(e)
        }
    }

    /** Opens the conversation on screen in the new process. That it cannot be opened must not keep omp from starting. */
    private suspend fun showAgain(session: String) {
        try {
            // The assistant's chat takes more than its history: news, instructions, skills and what is to be erased.
            if (engine.extras && session == settings.companion) current = companionTask()
            else sessions.firstOrNull { it.id == session }?.let { load(it) }
        } catch (e: RpcException) {
            if (signedOut) throw e
            fail(transcript, e.message.orEmpty())
        }
    }

    /** omp's own upkeep between steps, which ACP reports outside the session updates. */
    private fun chore(transcript: Transcript, method: String, params: JsonObject) {
        when (method) {
            "_omp/compaction/start" -> transcript.chore = Chore("conversation.compacting")
            "_omp/compaction/end" -> {
                transcript.chore = null
                if (params.bool("skipped") != true && params.bool("aborted") != true && params.string("errorMessage") == null) {
                    transcript.entries += Entry.Compacted(params.int("tokensBefore"))
                }
            }
            "_omp/retry/start" -> transcript.chore = Chore("conversation.retrying", listOf("attempt" to (params.int("attempt") ?: 1), "total" to (params.int("maxAttempts") ?: 1)))
            "_omp/retry/end" -> transcript.chore = null
        }
    }

    /** What omp's catalog says about each model, by `provider/model`. */
    var models by mutableStateOf(emptyMap<String, ModelInfo>())
        private set

    init {
        fleet += this
        if (engine.extras) tools.onReport = { report ->
            scope.launch {
                if ("models" in report) models = report.objects("models").mapNotNull(ModelInfo::parse).associateBy { it.id }
                val session = report.string("session")
                val task = session?.let(tasks::get)
                val about = task?.transcript
                val agent = report.obj("agent")
                if (session != null && "rest" in report) Rests.plan(context, session, (report["rest"] as? JsonPrimitive)?.longOrNull)
                else if (agent != null) about?.agent(agent)
                else if ("notice" in report || "aside" in report) about?.report(report)
                else about?.run {
                    compaction = report.int("threshold")?.takeIf { it > 0 }?.let(::Compaction)
                    measured(report.int("used") ?: 0, report.int("window") ?: 0)
                    compactions = report.int("compactions") ?: 0
                }
            }
        }
    }

    private fun launchProcess(): Connection {
        val approval = settings.approval.value
        val process = environment.process(engine.command(approval), project, settings.variables.value + engine.variables()).start()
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
        return Connection(process, stderr, engine.toolKind(approval))
    }

    private fun onExit(ended: Connection) {
        if (connection !== ended) return
        fail(IOException(say("fail.ended", "name" to engine.id)))
    }

    private fun fail(cause: Exception) {
        val old = connection
        starting = null
        connection = null
        settle()
        old?.process?.let(::end)
        keepAlive()
        val log = old?.stderr?.let { synchronized(it) { it.joinToString("\n") } }.orEmpty()
        status = AgentStatus.Failed(listOf(cause.message.orEmpty(), log).filter { it.isNotBlank() }.joinToString("\n\n"))
    }

    private fun task(id: String, cwd: String) = tasks.getOrPut(id) {
        AgentTask(id, cwd, companion = engine.extras && cwd == companionHome.path).also { task ->
            unsent.remove(id)?.let {
                task.draft = it.draft
                task.images += it.images
            }
        }
    }

    /** Conversations of a process that ended, for what is written there and not sent. The one on screen can still be typed in. */
    private val unsent = HashMap<String, AgentTask>()

    /** The process is gone, and its conversations with it. The one on screen stays readable. */
    private fun settle() {
        sharing?.let { shared ->
            sharing = null
            shared.job?.cancel()
            shared.omp?.let { closing = scope.launch { it.stop() } }
        }
        val worked = tasks.values.any { it.running }
        tasks.values.forEach {
            if (it.running) settings.setWorking(it.id, null)
            it.settle()
            if (it === current || it.draft.isNotEmpty() || it.images.isNotEmpty()) unsent[it.id] = it
        }
        tasks.clear()
        if (engine.extras) Rests.clear(context)
        fresh = null
        // Their turns can no longer end by themselves. The hidden screen goes at once: this app may not live on to close it later.
        if (worked && fleet.none { agent -> agent.tasks.values.any { it.running } }) {
            ScreenService.rest()
            background.rest()
            background.leave()
        }
    }

    fun chooseProject(directory: File) = projectChoice.choose(directory)

    fun openSession(info: SessionInfo) = act {
        chooseProject(File(info.cwd))
        load(info)
    }

    fun loadSessions() = act { refreshSessions() }

    /** Removes a conversation for good. The files it worked on stay. */
    fun delete(session: String) = act {
        val open = tasks[session]
        if (open != null && (open.running || isShared(open))) return@act tell(null, say("session.delete_busy"))
        if (open != null) discard(session)
        if (current?.id == session) current = null
        val deleted = withContext(Dispatchers.IO) { deleteSessionFiles(environment.sessions, session) }
        settings.setTitle(session, null)
        settings.setUnread(session, 0)
        settings.forgetCutOff(session)
        refreshSessions()
        if (!deleted || sessions.any { it.id == session }) tell(null, say("session.delete_failed")) else settings.setArchived(session, false)
    }

    /** Gives a conversation the name the user chose. omp writes it into the session, open or not; agy has no way to, so the app keeps it. */
    fun rename(session: String, name: String) = act {
        if (isShared(tasks[session])) return@act tell(null, say("session.rename_busy"))
        var kept = name
        if (engine.extras) {
            try {
                // omp tidies what it is given, and answers with what it kept.
                kept = request("session/set_title") { put("sessionId", session); put("title", name) }.string("title") ?: name
            } catch (e: RpcException) {
                // An older omp, such as 19.8.16, does not know the method, and trying again would not help.
                return@act tell(null, say(if (e.code == -32601) "session.rename_old" else "session.rename_failed"))
            } catch (_: IOException) {
                return@act tell(null, say("session.rename_failed"))
            }
        } else settings.setName(session, name)
        tasks[session]?.transcript?.title = kept
        refreshSessions()
    }

    /** An empty conversation kept ready for the hub's composer, so its model can be seen and chosen before sending. */
    var fresh by mutableStateOf<AgentTask?>(null)
        private set
    private val preparing = Mutex()

    fun prepare() = act { ready() }

    private suspend fun ready(): AgentTask = preparing.withLock {
        val old = fresh
        if (old != null && old.cwd == project.path) return old
        // An unused one outlives the process that made it, so it is taken up again instead of piling up.
        val next = settings.freshSession(engine.id)?.takeIf { old == null }?.let { reopen(it) } ?: create()
        settings.setFreshSession(engine.id, next.id)
        fresh = next
        // Closing an empty conversation also removes it from omp's list.
        if (old != null) discard(old.id)
        next
    }

    private suspend fun reopen(id: String, folder: File = project): AgentTask? = try {
        val task = task(id, folder.path)
        task.transcript.live = false
        val result = request("session/load") { put("sessionId", id); session(folder.path) }
        task.transcript.live = true
        task.transcript.options = Transcript.parseOptions(result)
        task.transcript.finishTurn()
        task
    } catch (_: RpcException) {
        tasks -= id
        null
    }

    private suspend fun discard(id: String) {
        tasks -= id
        request("session/close") { put("sessionId", id) }
    }

    /** Starts a new conversation with [text]. When none can be made after all, [unsent] is told why. */
    fun begin(text: String, images: List<Attachment>, unsent: (String) -> Unit): Begun {
        ScreenService.newMessage()
        background.newMessage()
        val listed = fresh?.transcript?.commands.orEmpty().map { it.name }
        when (val typed = if (engine.extras) classify(text, listed) else null) {
            is Typed.App -> {
                perform(null, typed)
                return Begun.Done
            }
            // Without omp's list yet, the conversation is made first and refuses them itself.
            is Typed.Unsupported -> if (listed.isNotEmpty()) {
                tell(null, say("command.unsupported", "name" to typed.name))
                return Begun.Refused
            }
            else -> {}
        }
        act {
            // The conversation left behind must not show while the new one is made.
            current = null
            empty.clear()
            val next = try {
                ready()
            } catch (e: RpcException) {
                return@act unsent(e.message.orEmpty())
            } catch (e: IOException) {
                return@act unsent(e.message.orEmpty())
            }
            fresh = null
            settings.setFreshSession(engine.id, null)
            current = next
            send(next, text, images)
        }
        return Begun.Conversation
    }

    /** Starts a session in [folder] without leaving the one on screen. */
    suspend fun delegate(prompt: String, folder: File = environment.projects) = withContext(Dispatchers.Main) {
        // A request written by an agent must not run a command, such as one that shares the conversation.
        send(create(folder), asTask(prompt))
    }

    /** A new name takes effect in the instructions the next time the chat is opened by omp, and in the title at once. */
    fun renameCompanion(name: String?) {
        settings.setCompanionName(name)
        QuickWidget.refresh(context)
        companion?.transcript?.title = companionName
        reload()
    }

    /**
     * Gives what a news card still proposes to the assistant, as one message in its chat: only there are the calendar,
     * the to-dos and the notes, and it starts a session itself when the work is bigger.
     */
    fun hand(card: String) = act {
        val task = companionTask()
        // The chat on screen may be left over from a process that ended.
        if (current?.companion == true) current = task
        // Looked up only now, so that a second press finds nothing left.
        val item = news.all.value.firstOrNull { it.id == card } ?: return@act
        val open = item.proposals.filterNot { it.done }
        if (open.isEmpty()) return@act
        news.add(item.copy(proposals = item.proposals.map { it.copy(done = true) }))
        send(task, asTask(open.joinToString("\n\n") { it.prompt }))
    }

    private val companionName get() = settings.companionName.value ?: say("omp.name")
    val companionHome = companionFolder(environment.home)
    val companion: AgentTask? get() = tasks.values.firstOrNull { it.companion }
    private val opening = Mutex()

    /** Opens the assistant's one conversation, on screen when [show]. */
    fun openCompanion(show: Boolean = true) = act {
        if (show) current = companion
        val task = companionTask()
        if (show) current = task
    }

    /** The notes as the open chat with the assistant was last told them. */
    @Volatile
    private var knownNotes: List<Memory> = emptyList()

    private suspend fun companionTask(): AgentTask = opening.withLock { companion ?: openChat() }

    /** The chat something is being deleted from; it takes no messages meanwhile. */
    private var erasing: AgentTask? = null

    /**
     * Deletes the messages [ids] from the assistant's chat once it has answered. omp writes the file while the chat is
     * open, so it is closed, changed and opened again. If the app or omp ends before, it is done as the chat next opens.
     */
    fun eraseFromChat(ids: Set<String>) {
        settings.toErase += ids
        val target = companion ?: return
        act(target) {
            snapshotFlow { target.running }.first { !it }
            opening.withLock {
                if (tasks[target.id] !== target || settings.toErase.isEmpty()) return@act
                erasing = target
                try {
                    discard(target.id)
                    val next = openChat()
                    next.draft = target.draft
                    next.images += target.images
                    if (current === target) current = next
                    tell(next, say("erase.done"))
                } finally {
                    erasing = null
                }
            }
        }
    }

    /** Only while the chat is closed. */
    private suspend fun erase(chat: String) {
        val ids = settings.toErase
        if (ids.isEmpty()) return
        val times = withContext(Dispatchers.IO) { eraseFiles(chatFiles(environment.sessions, chat), ids) }
        val dreams = DreamStore(context)
        // A note taken back may say what was erased; the chat it came from cannot bring it back any more.
        if (times.isNotEmpty()) dreams.update { it.copy(refused = emptyList()) }
        // The outline may name what was erased.
        times.map { weekOf(it, ZoneId.systemDefault()) }.toSet().forEach { week ->
            dreams.forget(week)
            dreams.forget(week.take(7))
        }
        settings.toErase -= ids
    }

    /** Holding [opening]. */
    private suspend fun openChat(): AgentTask {
        settings.companion?.let { erase(it) }
        val outline = DreamStore(context).state.value.outline
        withContext(Dispatchers.IO) {
            // First, as it unlinks a folder that was replaced by a link.
            skills.write()
            knownNotes = memories.all.value
            writeInstructions(companionHome, companionName, knownNotes, outline)
        }
        val task = settings.companion?.let { reopen(it, companionHome) } ?: create(companionHome)
        settings.companion = task.id
        task.transcript.title = companionName
        // Given by the user, as far as omp knows, its own titles no longer replace it, for whoever else lists the sessions too.
        if (sessions.none { it.id == task.id && it.title == companionName }) try {
            request("session/set_title") { put("sessionId", task.id); put("title", companionName) }
        } catch (_: RpcException) {
            // An older omp does not know the method. Here the name is right anyway.
        }
        news.all.value.sortedBy { it.at }.forEach { place(task.transcript, it) }
        tellCutOff(task)
        return task
    }

    /** News stands where the user was in the chat when it arrived: after as many of their messages as there were. */
    private fun place(transcript: Transcript, item: News) {
        if (transcript.entries.any { it is Entry.Card && it.news.id == item.id }) return
        val sent = transcript.entries.count { it is Entry.User }
        val after = settings.newsPlace(item.id) ?: sent.also { settings.setNewsPlace(item.id, it) }
        var seen = 0
        val at = transcript.entries.indexOfFirst { it is Entry.User && ++seen > after }
        if (at < 0) transcript.entries += Entry.Card(item) else transcript.entries.add(at, Entry.Card(item))
    }

    init {
        if (engine.extras) scope.launch {
            news.all.collect { all ->
                val transcript = companion?.transcript ?: return@collect
                transcript.entries.removeAll { it is Entry.Card && all.none { item -> item.id == it.news.id } }
                for (item in all) {
                    val at = transcript.entries.indexOfFirst { it is Entry.Card && it.news.id == item.id }
                    if (at < 0) place(transcript, item) else if ((transcript.entries[at] as Entry.Card).news != item) transcript.entries[at] = Entry.Card(item)
                }
            }
        }
    }

    /** The assistant made [note] itself. Were it not known, taking it back before the next message would go untold. */
    fun knows(note: Memory) {
        knownNotes = knownNotes + note
    }

    private fun withContextOf(target: AgentTask, text: String): String {
        if (!target.companion) return text
        val last = target.transcript.entries.dropLast(1).filterIsInstance<Entry.User>().lastOrNull()?.at?.let(Instant::ofEpochMilli)
        val shown = news.all.value.count { last == null || it.at.isAfter(last) }
        val notes = memories.all.value
        val changed = AppContext.noteChanges(knownNotes, notes)
        knownNotes = notes
        return AppContext.attach(text, Instant.now(), last, ZoneId.systemDefault(), shown, changed)
    }

    fun show(task: AgentTask) {
        current = task
    }

    private suspend fun create(folder: File = project): AgentTask {
        val cwd = folder.path
        folder.mkdirs()
        val result = request("session/new") { session(cwd) }
        val id = result.string("sessionId") ?: throw IOException(say("fail.no_session"))
        return task(id, cwd).also { it.transcript.options = Transcript.parseOptions(result) }
    }

    private suspend fun load(info: SessionInfo) {
        tasks[info.id]?.let { current = it; return }
        // History is replayed before the reply arrives.
        val opened = task(info.id, info.cwd)
        opened.transcript.live = false
        current = opened
        try {
            val result = request("session/load") {
                put("sessionId", info.id)
                session(info.cwd)
            }
            opened.transcript.options = Transcript.parseOptions(result)
        } catch (e: Exception) {
            // Half a history must not pass for the conversation the next time it is opened.
            tasks -= info.id
            throw e
        }
        opened.transcript.live = true
        if (opened.transcript.title == null) opened.transcript.title = info.title
        opened.transcript.finishTurn()
        tellCutOff(opened)
    }

    /** The history just replayed ends in the middle of the work, without saying so. */
    private fun tellCutOff(task: AgentTask) {
        settings.cutOff.value[task.id]?.let { task.transcript.entries += Entry.Notice(say(it), error = true) }
    }

    private fun JsonObjectBuilder.session(cwd: String) {
        put("cwd", cwd)
        putJsonArray("mcpServers") {
            addJsonObject {
                put("type", "http")
                put("name", "phone")
                put("url", tools.urlFor(if (engine.extras && cwd == companionHome.path) COMPANION else connection?.toolKind))
                putJsonArray("headers") {
                    addJsonObject { put("name", "Authorization"); put("value", "Bearer ${tools.token}") }
                }
            }
        }
    }

    private suspend fun refreshSessions() {
        sessions = request("session/list") {}.objects("sessions").map {
            val id = it.string("sessionId").orEmpty()
            SessionInfo(
                id = id,
                cwd = it.string("cwd").orEmpty(),
                title = settings.name(id) ?: it.string("title")?.ifBlank { null } ?: settings.title(id) ?: say("hub.untitled"),
                updatedAt = it.string("updatedAt").orEmpty(),
            )
        }
    }

    fun setOption(target: AgentTask?, option: ConfigOption, value: String) = act(target) {
        if (target == null || isShared(target)) return@act
        val result = request("session/set_config_option") {
            put("sessionId", target.id)
            put("configId", option.id)
            put("value", value)
        }
        target.transcript.options = Transcript.parseOptions(result)
    }

    fun send(text: String, images: List<Attachment> = emptyList()) {
        ScreenService.newMessage()
        background.newMessage()
        current?.let { send(it, text, images) }
    }

    private fun send(target: AgentTask, text: String, images: List<Attachment> = emptyList()) {
        if (erasing === target) return refuse(target, text, images, say("erase.busy"))
        if (!engine.extras || !isCommand(text)) return if (isShared(target)) refuse(target, text, images, say("collab.elsewhere")) else deliver(target, text, images)
        act(target) {
            // A conversation just opened has not been told its commands yet.
            if (target.transcript.commands.isEmpty()) withTimeoutOrNull(COMMANDS_WAIT) { snapshotFlow { target.transcript.commands }.first { it.isNotEmpty() } }
            val typed = classify(text, target.transcript.commands.map { it.name })
            if (isShared(target) && typed !is Typed.App) return@act refuse(target, text, images, say("collab.elsewhere"))
            when (typed) {
                Typed.Message -> deliver(target, text, images)
                is Typed.App -> {
                    // The app's commands take no pictures.
                    target.images += images
                    perform(target, typed)
                }
                is Typed.Unsupported -> refuse(target, text, images, say("command.unsupported", "name" to typed.name))
                // omp takes no command into a turn under way: it would reach the model, or end the turn.
                is Typed.Command -> if (target.running) refuse(target, text, images, say("command.busy")) else deliver(target, typed.text, images, command = true)
            }
        }
    }

    /** Nothing is sent, and the message stays to be changed. */
    private fun refuse(target: AgentTask, text: String, images: List<Attachment>, why: String) {
        target.transcript.entries += Entry.Notice(why)
        giveBack(target, text, images)
    }

    /** Puts an unsent message back where it was written, unless another has been begun there. */
    private fun giveBack(target: AgentTask, text: String, images: List<Attachment>) {
        if (target.draft.isNotEmpty() || target.images.isNotEmpty()) return
        target.draft = text
        target.images += images
    }

    /** A note in the conversation, or where there is none yet, a passing one. */
    private fun tell(target: AgentTask?, text: String) {
        if (target == null) Toast.makeText(context, text, Toast.LENGTH_LONG).show() else target.transcript.entries += Entry.Notice(text)
    }

    private fun perform(target: AgentTask?, typed: Typed.App) {
        val args = typed.args.lowercase()
        when (typed.command) {
            AppCommand.Copy -> {
                val reply = target?.transcript?.entries?.lastOrNull { it is Entry.Agent } as? Entry.Agent ?: return tell(target, say("command.nothing_to_copy"))
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("omp", reply.text))
                tell(target, say("command.copied"))
            }
            AppCommand.Join -> {
                if (typed.args.isEmpty()) return tell(target, say("command.join_usage"))
                // The relay's own web page is the guest; a bare code is for the default relay.
                val link = typed.args.takeIf { it.startsWith("https://") } ?: "https://my.omp.sh/#${typed.args}"
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) {
                    tell(target, say("command.no_browser"))
                }
            }
            AppCommand.Restart -> if (busy) tell(target, say("command.busy")) else restart()
            AppCommand.Leave -> if (sharing == null) tell(target, say("collab.off")) else endSharing()
            AppCommand.Collab -> when (args) {
                "stop" -> if (sharing == null) tell(target, say("collab.off")) else endSharing()
                "status" -> tell(target, say(if (sharing == null) "collab.off" else "collab.on"))
                "", "view" -> share(target, view = args == "view")
                else -> tell(target, say("collab.usage"))
            }
            else -> screens.tryEmit(typed.command)
        }
    }

    /** Moves [target] out of the app's omp into one of its own, which shares it, until [endSharing]. */
    private fun share(target: AgentTask?, view: Boolean) {
        if (target == null || target.transcript.entries.none { it is Entry.Agent && !it.aside }) return tell(target, say("collab.empty"))
        // It holds what notifications and the calendar said.
        if (target.companion) return tell(target, say("collab.companion"))
        if (sharing != null) return tell(target, say("collab.one"))
        if (target.running) return tell(target, say("command.busy"))
        // A conversation left over from an omp that ended cannot be handed on.
        if (connection == null || tasks[target.id] !== target) return tell(target, say("fail.not_running", "name" to engine.id))
        val shared = Sharing(target)
        sharing = shared
        keepAlive()
        tell(target, say("collab.starting"))
        shared.job = scope.launch {
            try {
                if (!environment.binary("script").exists()) environment.install(listOf("util-linux"))
                shared.closed = true
                request("session/close") { put("sessionId", target.id) }
                val approval = settings.approval.value
                val command = ompShareCommand(
                    environment.binary("omp").path, target.id, approval, environment.writePolicy(approval).path,
                    environment.writeSharing(view).path, environment.writeExtension().path,
                )
                val folder = File(target.cwd)
                val variables = settings.variables.value
                // Kept before anything can cancel this, so that whatever ends the sharing ends the process.
                val omp = SharedOmp.spawn(environment, command, folder, variables).also { shared.omp = it }
                val link = omp.link(environment, folder, target.id, view, variables)
                shared.link = link
                target.transcript.entries += Entry.Share(link, view)
                var looks = 0
                while (omp.alive) {
                    delay(SHARED_LOOK_MS)
                    if (++looks % SHARED_AWAKE_LOOKS == 0) keepAlive()
                }
                endSharing()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                endSharing(say("collab.failed", "reason" to e.message.orEmpty()))
            }
        }
    }

    /** Stops the sharing omp and takes its conversation back, with what was said meanwhile. */
    fun endSharing(why: String = say("collab.stopped")) {
        val shared = sharing?.takeUnless { it.ending } ?: return
        shared.ending = true
        // Not a child of the sharing job, which this cancels and which may be the caller.
        act(shared.task) {
            shared.job?.cancelAndJoin()
            shared.omp?.stop()
            val task = shared.task
            if (sharing !== shared) return@act
            try {
                if (!shared.closed) return@act tell(task, why)
                val title = task.transcript.title
                task.transcript.clear()
                task.transcript.title = title
                task.transcript.live = false
                try {
                    val result = request("session/load") {
                        put("sessionId", task.id)
                        session(task.cwd)
                    }
                    task.transcript.options = Transcript.parseOptions(result)
                } catch (e: Exception) {
                    // Kept, the empty conversation would pass for the real one the next time it is opened.
                    tasks -= task.id
                    tell(task, why)
                    throw e
                }
                task.transcript.live = true
                task.transcript.finishTurn()
                // What was said while it was shared went on from there.
                settings.forgetCutOff(task.id)
                tell(task, why)
            } finally {
                sharing = null
                keepAlive()
                if (stale && !busy) reload()
            }
        }
    }

    private fun deliver(target: AgentTask, text: String, images: List<Attachment>, command: Boolean = false) {
        val steer = target.running
        // Gone on with, it belongs in the list again, where its answer is seen.
        settings.setArchived(target.id, false)
        if (!command && target.transcript.title == null) Format.title(text)?.let {
            target.transcript.title = it
            settings.setTitle(target.id, it)
        }
        target.transcript.entries += Entry.User(text, images.size, System.currentTimeMillis())
        // Added text would become the command's arguments.
        val message = if (command) text else withContextOf(target, text)
        act(target) {
            val steering = steer && connection?.canSteer == true
            if (steering) {
                val outcome = request("_session/steering") { message(target.id, message, images) }
                when (outcome.string("outcome")) {
                    "injected" -> return@act
                    "failed" -> throw IOException(outcome.string("reason") ?: say("fail.not_sent"))
                }
            }
            try {
                turn(target, message, images)
            } catch (e: Exception) {
                // Nothing came of it, so the message goes back to where it can be sent again.
                if (target.transcript.entries.lastOrNull() is Entry.User) giveBack(target, text, images)
                throw e
            }
        }
    }

    private suspend fun turn(target: AgentTask, text: String, images: List<Attachment>) {
        // Left over from a process that ended. Once a new one runs, the conversation is opened in it again.
        if (tasks[target.id] !== target) {
            start()
            throw IOException(say("fail.not_running", "name" to engine.id))
        }
        if (target.turns++ == 0) markRunning(target, true)
        try {
            val result = request("session/prompt") { message(target.id, text, images) }
            // An earlier prompt's answer says nothing while a later one is still being worked on.
            if (target.turns == 1 && result.string("stopReason") == "end_turn" && !(visible && open === target)) {
                settings.setUnread(target.id, (settings.unread.value[target.id] ?: 0) + 1)
            }
            if (target.turns == 1) when (val reason = result.string("stopReason")) {
                "end_turn" -> if (visible) moments.tryEmit(if (target.companion) Moment.AgentReply else Moment.Reply) else if (!returnFromScreen(target)) KeepAliveService.alert(context, say("notification.done"), target.transcript.title ?: AppContext.split(text).text.take(80))
                "cancelled" -> target.transcript.entries += Entry.Notice(say("conversation.stopped"))
                else -> fail(target.transcript, say("conversation.ended", "reason" to reason.orEmpty()))
            }
        } finally {
            if (--target.turns == 0 && tasks[target.id] === target) {
                target.transcript.finishTurn()
                markRunning(target, false)
            }
        }
        refreshSessions()
    }

    /** Back from the app [target] worked in to its conversation, unless another one still works there. */
    private fun returnFromScreen(target: AgentTask): Boolean {
        if (!target.usesScreen || fleet.any { other -> other.tasks.values.any { it !== target && it.running && it.usesScreen } }) return false
        if (!ScreenService.bringBack(Quick.TASK + engine.id)) return false
        current = target
        return true
    }

    /** [target] goes on without the screen: gives it back to the user, unless another one still works there. */
    private fun leaveScreen(target: AgentTask) {
        if (!target.running || !target.leftScreen) return
        if (BackScreen.on) {
            if (fleet.none { agent -> agent.tasks.values.any { it.running && it.needsScreen } }) background.leave()
            return
        }
        if (target.prompts.isNotEmpty() || fleet.any { it.workingScreen }) return
        if (ScreenService.release(Quick.TASK + engine.id)) current = target
    }

    private fun markRunning(target: AgentTask, value: Boolean) {
        target.running = value
        if (value) {
            target.startedAt = System.currentTimeMillis()
            target.transcript.agents.clear()
        }
        settings.setWorking(target.id, target.startedAt.takeIf { value })
        if (fleet.none { agent -> agent.tasks.values.any { it.running } }) {
            ScreenService.rest()
            background.rest()
        }
        if (!busy && stale && connection != null) scope.launch { if (stale && !busy) reload() }
        if (connection != null) keepAlive()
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
        current?.let(::cancel)
    }

    fun cancelAll() = tasks.values.filter { it.running }.forEach(::cancel)

    private fun cancel(target: AgentTask) {
        val peer = connection?.peer ?: return
        if (target.usedScreen && fleet.none { other -> other.tasks.values.any { it !== target && it.running && it.usedScreen } }) background.close()
        target.prompts.toList().forEach { it.cancel() }
        scope.launch(Dispatchers.IO) {
            try {
                peer.notify("session/cancel", buildJsonObject { put("sessionId", target.id) })
            } catch (_: IOException) {
                // Already exiting; the reader reports it.
            }
        }
    }

    private suspend fun request(method: String, params: JsonObjectBuilder.() -> Unit): JsonObject {
        val peer = connection?.peer ?: throw IOException(say("fail.not_running", "name" to engine.id))
        return try {
            peer.request(method, buildJsonObject(params)) as? JsonObject ?: JsonObject(emptyMap())
        } catch (e: RpcException) {
            if (engine.extras || e.code != AUTH_REQUIRED) throw e
            signedOut = true
            throw RpcException(e.code, say("agy.signed_out"))
        }
    }

    /** Runs a user action; a failure shows in the conversation. */
    /** Failures are reported in [about], which may no longer be the conversation on screen. */
    private fun act(about: AgentTask? = null, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: RpcException) {
                fail(about?.transcript ?: transcript, e.message.orEmpty())
            } catch (e: IOException) {
                fail(about?.transcript ?: transcript, e.message.orEmpty())
            }
        }
    }

    private suspend fun answer(method: String, params: JsonObject): JsonElement {
        val asking = withContext(Dispatchers.Main) { params.string("sessionId")?.let(tasks::get) ?: current }
            ?: throw RpcException(-32602, "Unknown session")
        return answer(asking, method, params)
    }

    private suspend fun answer(asking: AgentTask, method: String, params: JsonObject): JsonElement = when (method) {
        "session/request_permission" -> {
            val call = params.obj("toolCall")
            // A request may name the call only by its id.
            val title = call?.string("title")?.ifBlank { null } ?: withContext(Dispatchers.Main) {
                asking.transcript.entries.filterIsInstance<Entry.Tool>().lastOrNull { it.id == call?.string("toolCallId") }?.title.orEmpty()
            }
            val raw = call?.obj("rawInput")
            val tool = raw?.string("ToolName")
            val input = plainInput(raw)
            val options = params.objects("options").map {
                PermissionPrompt.Option(it.string("optionId").orEmpty(), it.string("name").orEmpty(), it.string("kind").orEmpty())
            }
            val once = options.firstOrNull { it.kind == "allow_once" }?.id
            val auto = once != null && settings.approval.value == Settings.Approval.Auto
            val rule = if (auto) standing(asking.cwd, input) else null
            val command = input?.string("command")
            val unmissed = auto && command != null && FIELDS.containsAll(input.keys) && run {
                val entries = withContext(Dispatchers.Main) { asking.transcript.entries.toList() }
                val folder = input.string("cwd").let { if (it == null || it == ".") asking.cwd else if (it.startsWith("/")) it else "${asking.cwd}/$it" }
                withContext(Dispatchers.IO) {
                    val written by lazy { written(entries) }
                    losesNothing(command, environment.root.path, environment.temporary, ::realPath, folder) { unchanged(it, written) }
                }
            }
            val prompt = PermissionPrompt(
                title = tool ?: title,
                detail = describeCall(tool ?: title, input),
                kind = when {
                    call?.string("kind") == "delete" -> PermissionPrompt.Kind.Delete
                    input != null && ("command" in input || "code" in input) -> PermissionPrompt.Kind.Command
                    !engine.extras && tool == null && call?.string("kind") == "execute" -> PermissionPrompt.Kind.Command
                    else -> PermissionPrompt.Kind.Other
                },
                why = input?.string("i") ?: input?.string("_i"),
                options = options,
                remember = rule?.let { { settings.setStanding(it, true) } },
                command = command ?: input?.string("code"),
                folder = input?.string("cwd")?.takeIf { it != "." && it.trimEnd('/') != asking.cwd.trimEnd('/') },
            )
            val choice = if (unmissed || (rule != null && rule in settings.standing.value)) once
            else ask(asking, prompt, prompt.command?.let { speaking()?.question(it, prompt.folder)?.title } ?: prompt.title)
            buildJsonObject {
                putJsonObject("outcome") {
                    put("outcome", if (choice == null) "cancelled" else "selected")
                    if (choice != null) put("optionId", choice)
                }
            }
        }
        "elicitation/create" -> {
            val prompt = FormPrompt(params.string("message").orEmpty(), params.obj("requestedSchema") ?: JsonObject(emptyMap()))
            val content = ask(asking, prompt, prompt.message)
            buildJsonObject {
                put("action", if (content == null) "cancel" else "accept")
                if (content != null) put("content", content)
            }
        }
        else -> throw RpcException(-32601, "Method not found: $method")
    }

    /** Whether the user lets [draft] be sent; null when no conversation here is sending anything. */
    suspend fun askToSend(draft: Draft): Boolean? = withContext(Dispatchers.Main) {
        val asking = tasks.values.firstOrNull { it.sending } ?: return@withContext null
        val packages = context.packageManager
        val app = try {
            packages.getApplicationLabel(packages.getApplicationInfo(draft.app, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            draft.app
        }
        val about = listOfNotNull(say("approval.send_to", "to" to draft.to), say("approval.send_app", "app" to app), draft.button.ifEmpty { null }?.let { say("approval.send_button", "button" to it) })
        val prompt = PermissionPrompt(
            title = say("approval.send_title"), detail = about.joinToString("\n") + "\n\n" + draft.text.joinToString("\n\n"), kind = PermissionPrompt.Kind.Send, why = say("approval.send_why"),
            options = listOf("allow_once", "reject_once").map { PermissionPrompt.Option(it, "", it) },
        )
        ask(asking, prompt, prompt.title) == "allow_once"
    }

    private suspend fun <T> ask(asking: AgentTask, prompt: Prompt<T>, summary: String): T = withContext(Dispatchers.Main) {
        if (asking.prompts.isEmpty()) asking.waitingSince = System.currentTimeMillis()
        asking.prompts += prompt
        if (visible) moments.tryEmit(Moment.Ask) else KeepAliveService.alert(context, say("screen_control.waiting"), summary.take(120))
        if (!visible && asking.usesScreen) askOnCard(prompt)
        try {
            prompt.answer.await()
        } finally {
            asking.prompts -= prompt
            if (prompt is PermissionPrompt) ScreenService.settle(prompt)
            // Answered over another app: the notification would lead to nothing.
            if (fleet.all { it.waiting.isEmpty() }) KeepAliveService.clearAlert(context)
            if (visible && asking.running && asking.prompts.isEmpty() && asking.usesScreen) ScreenService.returnToTarget()
        }
    }
}
