package sh.omp.app.sync

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import sh.omp.app.App
import sh.omp.app.env.InstallException
import sh.omp.app.env.deleteTree

/** Why the last attempt failed; [detail] is what git said, for what has no sentence of its own. */
data class Problem(val kind: Kind, val detail: String = "") {
    enum class Kind { Network, HostKey, Access, ReadOnly, Public, Unchecked, Newer, Unreadable, Busy, NoRoom, Other }
}

data class SyncView(
    val state: SyncState = SyncState(),
    /** The line to add to the repository's deploy keys. */
    val publicKey: String? = null,
    val running: Boolean = false,
    val problem: Problem? = null,
    val emptied: List<Emptied> = emptyList(),
    /** A repository just let go of, whose deploy key the user still has to delete on GitHub. */
    val removed: String? = null,
)

private val REPOSITORY = Regex(
    "(?:https://github\\.com/|git@github\\.com:|ssh://git@github\\.com/|github\\.com/)?" +
        "([A-Za-z0-9](?:[A-Za-z0-9-]{0,38}))/([A-Za-z0-9._-]{1,100}?)(?:\\.git)?/?",
)

/** "owner/name" of what the user typed or pasted, or null. */
internal fun repositoryOf(input: String): String? {
    val (owner, name) = REPOSITORY.matchEntire(input.trim())?.destructured ?: return null
    return if (name == "." || name == "..") null else "$owner/$name"
}

internal fun pushAddress(repository: String) = "git@github.com:$repository.git"

internal fun problemOf(message: String): Problem = when {
    "Host key verification failed" in message -> Problem(Problem.Kind.HostKey)
    "marked as read only" in message -> Problem(Problem.Kind.ReadOnly)
    "Permission denied (publickey" in message || "Repository not found" in message -> Problem(Problem.Kind.Access)
    listOf("Could not resolve hostname", "Connection timed out", "Network is unreachable", "Connection refused", "Connection closed", ": timed out")
        .any { it in message } -> Problem(Problem.Kind.Network)
    else -> Problem(Problem.Kind.Other, message.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(200))
}

/** Only an anonymous 404 says private: a public repository answers 200, and anything else says nothing. */
internal fun privacyOf(status: Int) = when (status) {
    404 -> Privacy.Private
    200 -> Privacy.Public
    else -> Privacy.Unknown
}

private fun askGitHub(repository: String): Privacy = try {
    val connection = URL("https://api.github.com/repos/$repository").openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 15_000
    connection.instanceFollowRedirects = false
    connection.setRequestProperty("User-Agent", "omp-mobile")
    try {
        privacyOf(connection.responseCode)
    } finally {
        connection.disconnect()
    }
} catch (_: IOException) {
    Privacy.Unknown
}

private const val FRONT_EVERY = 5 * 60_000_000_000L
private const val AFTER_CHANGE = 10_000L

/** The assistant prepared [repository] and wants to connect it. */
class SyncQuestion(val repository: String, val answer: CompletableDeferred<Boolean>)

private const val QUESTION_MS = 2 * 60_000L

/** Keeps notes, to-dos and skills the same on the user's devices. Only the user's presses turn it on. */
class Sync(private val app: App) {
    private val folder = File(app.filesDir, "sync")
    private val key = File(folder, "id_ed25519")
    private val publicKey = File(folder, "id_ed25519.pub")
    private val knownHosts = File(folder, "known_hosts")
    private val file = SyncStateFile(File(folder, "state.json"))
    private val stores = Stores(app.memories, app.todos, app.skills)
    private val scope = MainScope()
    private val lock = Mutex()
    private var attempted: Long? = null
    /** What the last good run left here, so that applying its changes does not start another. */
    @Volatile
    private var synced: Map<String, Item>? = null

    private val _view = MutableStateFlow(SyncView(file.load(), readPublicKey()))
    val view: StateFlow<SyncView> = _view

    init {
        scope.launch {
            combine(app.memories.all, app.todos.all, app.skills.all) { a, b, c -> Triple(a, b, c) }.drop(1).collectLatest {
                delay(AFTER_CHANGE)
                if (_view.value.state.connected && withContext(Dispatchers.IO) { stores.items() } != synced) now()
            }
        }
    }

    /** The app started or came to the front. */
    fun front() {
        val last = attempted
        if (_view.value.state.connected && (last == null || System.nanoTime() - last >= FRONT_EVERY)) now()
    }

    fun now() {
        scope.launch { run(null) }
    }

    /** Pulled down on the hub: returns when it is over, with how it went. */
    suspend fun pull(): SyncView {
        // In its own scope, so that leaving the hub does not break it off halfway.
        scope.launch { run(null) }.join()
        return _view.value
    }

    /** The first run, after the user added the key. */
    fun connect() = now()

    private val question = MutableStateFlow<SyncQuestion?>(null)
    val asked: StateFlow<SyncQuestion?> = question
    private val asking = Mutex()

    /**
     * Asks the user whether to connect the prepared repository, and does it. The name they saw is the one that is used.
     * False if they refused, null if they did not answer.
     */
    suspend fun askToConnect(wait: Long = QUESTION_MS): Boolean? = asking.withLock {
        val view = _view.value
        val repository = requireNotNull(view.state.repository) { "Nothing prepared" }
        val answer = CompletableDeferred<Boolean>()
        question.value = SyncQuestion(repository, answer)
        val yes = try {
            withTimeoutOrNull(wait) { answer.await() }
        } finally {
            question.value = null
        }
        if (yes == true) {
            check(_view.value.state.repository == repository) { "The repository changed meanwhile" }
            pull()
        }
        yes
    }

    fun answerEmptied(restore: Boolean) {
        scope.launch { run(restore) }
    }

    fun answer(waiting: Waiting, save: Boolean) {
        scope.launch {
            val fits = guarded { Syncer(git(it), stores, file, { Privacy.Unknown }).answer(waiting, save) } ?: return@launch
            if (fits) run(null) else _view.update { it.copy(problem = Problem(Problem.Kind.NoRoom)) }
        }
    }

    /** Installs ssh and makes a key for [repository]. A deploy key serves one repository, so each gets a new one. */
    fun choose(repository: String): Job =
        scope.launch {
            guarded {
                if (!app.environment.binary("ssh").exists() || !app.environment.binary("ssh-keygen").exists()) app.environment.install(listOf("openssh"))
                forget()
                if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create $folder")
                keygen()
                file.save(SyncState(repository = repository))
                _view.update { view -> view.copy(removed = null) }
            }
        }

    /** Local notes stay. The deploy key is destroyed here; on GitHub only the user can delete it. */
    fun disconnect() {
        scope.launch {
            val old = _view.value.state.repository
            val connected = _view.value.state.connected
            guarded {
                forget()
                _view.update { view -> view.copy(removed = old.takeIf { connected }) }
            }
        }
    }

    private fun forget() {
        if (!deleteTree(folder)) throw IOException("Cannot delete $folder")
        synced = null
    }

    private fun keygen() {
        val log = File(folder, "keygen.log")
        val process = app.environment.process(
            listOf(app.environment.binary("ssh-keygen").path, "-q", "-t", "ed25519", "-N", "", "-C", "omp-mobile-sync", "-f", key.path), folder,
        ).redirectErrorStream(true).redirectOutput(log).start()
        process.outputStream.close()
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IOException("ssh-keygen: timed out")
        }
        if (process.exitValue() != 0) throw IOException("ssh-keygen: ${log.readText().trim()}")
        log.delete()
    }

    private fun git(repository: String): Git {
        knownHosts.writeText(KNOWN_HOSTS)
        return Git(
            app.environment.binary("git").path, folder, pushAddress(repository),
            mapOf("GIT_SSH_COMMAND" to sshCommand(app.environment.binary("ssh").path, key, knownHosts), "GIT_SSH_VARIANT" to "ssh"),
            app.environment::process,
        )
    }

    private suspend fun run(restore: Boolean?) {
        attempted = System.nanoTime()
        guarded { repository ->
            if (repository.isEmpty()) return@guarded
            val syncer = Syncer(git(repository), stores, file, { askGitHub(repository) })
            when (val outcome = syncer.run(restore)) {
                Outcome.Done -> {
                    synced = syncer.left
                    _view.update { it.copy(emptied = emptyList()) }
                }
                is Outcome.Ask -> _view.update { it.copy(emptied = outcome.emptied) }
                Outcome.Public -> fail(Problem.Kind.Public)
                Outcome.Unchecked -> fail(Problem.Kind.Unchecked)
                Outcome.Newer -> fail(Problem.Kind.Newer)
                Outcome.Unreadable -> fail(Problem.Kind.Unreadable)
                Outcome.Busy -> fail(Problem.Kind.Busy)
            }
        }
    }

    private fun fail(kind: Problem.Kind) = _view.update { it.copy(problem = Problem(kind)) }

    /**
     * One thing at a time, off the main thread. [work] gets the chosen repository, or "" when there is none.
     * A failure is shown on the page; null is returned then.
     */
    private suspend fun <T> guarded(work: suspend (String) -> T): T? = lock.withLock {
        _view.update { it.copy(running = true, problem = null) }
        try {
            withContext(Dispatchers.IO) { work(file.load().repository.orEmpty()) }
        } catch (e: IOException) {
            _view.update { it.copy(problem = problemOf(e.message.orEmpty())) }
            null
        } catch (e: InstallException) {
            _view.update { it.copy(problem = Problem(Problem.Kind.Other, e.message.orEmpty())) }
            null
        } finally {
            val state = file.load()
            _view.update { it.copy(state = state, publicKey = readPublicKey(), running = false) }
        }
    }

    private fun readPublicKey(): String? = publicKey.takeIf { it.isFile }?.readText()?.trim()
}
