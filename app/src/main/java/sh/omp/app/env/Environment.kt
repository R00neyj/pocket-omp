package sh.omp.app.env

import sh.omp.app.i18n.say
import sh.omp.app.Settings
import sh.omp.app.companion.replaceWith
import android.content.Context
import android.system.ErrnoException
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit

/** [title] and [detail] are keys of the language files. */
data class Bundle(val id: String, val title: String, val detail: String, val packages: List<String>, val required: Boolean = false)

data class Progress(val label: String, val fraction: Float)

/** The Termux-derived userland inside the app's data directory, and the packages in it. */
class Environment(context: Context) {
    val files = File("/data/data/${context.packageName}/files")
    val prefix = File(files, "usr")
    val home = File(files, "home")
    val projects = File(home, "projects")
    private val cache = File(context.cacheDir, "packages")

    /** Replace Termux commands that would talk to the separate Termux app. */
    private val shims = File(files, "shims")
    private val ompConfig = File(home, ".omp/agent/config.yml")
    val sessions = File(home, ".omp/agent/sessions")
    val root: File get() = files
    /** Where commands leave files nobody misses. */
    val temporary get() = listOf("${prefix.path}/tmp", "${home.path}/tmp")
    private val record = File(prefix, "var/lib/omp-mobile/installed.json")

    /** Date of the newest Termux package list accepted, so that an older one cannot be replayed. */
    private val releaseDate = File(record.parentFile, "release-date")
    private val assets = context.assets

    private val lock = Mutex()
    private var index: PackageIndex? = null

    private val _installed = MutableStateFlow(readInstalled())
    val installed: StateFlow<Map<String, String>> = _installed

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress

    val ready: Boolean get() = REQUIRED.all(_installed.value::containsKey)

    fun binary(name: String) = File(prefix, "bin/$name")

    fun has(bundle: Bundle, installed: Map<String, String>) = bundle.packages.all(installed::containsKey)

    fun variables(): Map<String, String> = buildMap {
        put("HOME", home.path)
        put("PREFIX", prefix.path)
        put("TMPDIR", "${prefix.path}/tmp")
        put("PATH", "${shims.path}:${prefix.path}/bin:/system/bin")
        put("SHELL", "${prefix.path}/bin/bash")
        put("LANG", "en_US.UTF-8")
        put("TERM", "xterm-256color")
        put("COLORTERM", "truecolor")
        val exec = File(prefix, "lib/libtermux-exec-ld-preload.so")
        if (exec.exists()) put("LD_PRELOAD", exec.path)
    }

    fun process(command: List<String>, directory: File, extra: Map<String, String> = emptyMap()): ProcessBuilder {
        directory.mkdirs()
        if (!ompConfig.exists()) {
            ompConfig.parentFile!!.mkdirs()
            ompConfig.writeText(OMP_DEFAULTS)
        }
        for (name in listOf("xdg-open", "termux-open", "termux-open-url")) File(shims, name).run {
            if (exists()) return@run
            parentFile!!.mkdirs()
            writeText("#!${prefix.path}/bin/sh\necho 'Not available here. Use the url_open tool.' >&2\nexit 1\n")
            setExecutable(true)
        }
        return ProcessBuilder(command).directory(directory).apply { environment() += variables() + extra }
    }

    /** The extension that reports to the app and guards what leaves the phone. Rewritten at every start, like the policy. */
    fun writeExtension(): File = File(files, "mobile.ts").apply {
        parentFile!!.mkdirs()
        assets.open("omp/mobile.ts").use { source -> outputStream().use { source.copyTo(it) } }
    }

    private val ownInstructions get() = File(ompConfig.parentFile, "AGENTS.md")

    /** What the user wants every omp conversation to follow; omp reads the file by itself. */
    fun readInstructions(): String = if (ownInstructions.exists()) ownInstructions.readText().trim() else ""

    fun writeInstructions(text: String) {
        if (text.isBlank()) {
            ownInstructions.delete()
            return
        }
        ownInstructions.parentFile!!.mkdirs()
        ownInstructions.writeText(text.trim() + "\n")
    }

    /** What omp must ask about. Rewritten at every start, because the agent can edit any file of this app. */
    fun writePolicy(approval: Settings.Approval): File = File(files, "policy.yml").apply {
        parentFile!!.mkdirs()
        writeText(policy(approval))
    }

    /** For the one omp that shares a conversation. It never asks to be set up: nobody sees its terminal. */
    fun writeSharing(view: Boolean): File = File(files, "collab.yml").apply {
        parentFile!!.mkdirs()
        writeText("collab:\n  autoStart: ${if (view) "view" else "control"}\nsetupVersion: 999\n")
    }

    suspend fun search(query: String): List<DebPackage> = lock.withLock { loadIndex(refresh = false) }.search(query)

    /** The omp version its repository offers now; only that small list is fetched. */
    suspend fun latestOmp(): String? = withContext(Dispatchers.IO) { ompIndex()["omp"]?.version }

    /** Installs [names] with their dependencies; packages whose recorded version is current are skipped. */
    suspend fun install(names: Collection<String>, refresh: Boolean = false): List<String> = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                _progress.value = Progress(say("install.listing"), 0f)
                val current = _installed.value
                val wanted = loadIndex(refresh).closure(names).filter { current[it.name] != it.version }
                val total = wanted.sumOf { it.size }.coerceAtLeast(1)
                val needed = wanted.sumOf { it.size + it.installedKb * 1024 }
                files.mkdirs()
                if (files.usableSpace < needed) {
                    throw InstallException(say("install.space", "needed" to "${needed / MB}MB", "free" to "${files.usableSpace / MB}MB"))
                }
                listOf(home, projects, File(prefix, "tmp"), cache).forEach { it.mkdirs() }

                val scripts = ArrayList<Pair<DebPackage, String>>()
                var done = 0L
                for (pkg in wanted) {
                    val deb = try {
                        download(pkg) { got -> _progress.value = Progress(say("install.downloading", "name" to pkg.name), (done + got).toFloat() / total) }
                    } catch (e: InstallException) {
                        // The repositories keep only the newest version, so a list read earlier may name files that are gone.
                        index = null
                        throw e
                    }
                    _progress.value = Progress(say("install.installing", "name" to pkg.name), (done + pkg.size).toFloat() / total)
                    val sink = PrefixSink(prefix)
                    DebArchive.unpack(deb, sink)?.let { scripts += pkg to it }
                    // Maintainer scripts look here to see whether a sibling package is installed.
                    File(prefix, "var/lib/dpkg/info/${pkg.name}.list").apply { parentFile!!.mkdirs() }
                        .writeText(sink.paths.joinToString("\n", postfix = "\n") { "${prefix.path}/$it" })
                    done += pkg.size
                }
                val failed = ArrayList<String>()
                for ((pkg, script) in scripts) {
                    _progress.value = Progress(say("install.configuring", "name" to pkg.name), 1f)
                    if (!configure(pkg, script)) failed += pkg.name
                }
                // Recorded last: an interrupted install runs again from the start.
                val updated = current + wanted.associate { it.name to it.version }
                writeInstalled(updated)
                _installed.value = updated
                cache.deleteRecursively()
                failed
            } finally {
                _progress.value = null
            }
        }
    }

    private fun configure(pkg: DebPackage, script: String): Boolean {
        val file = File(prefix, "tmp/${pkg.name}.postinst").apply { writeText(script) }
        val shell = if (script.startsWith("#!") && "bash" in script.lineSequence().first()) "bash" else "sh"
        val log = File(prefix, "tmp/${pkg.name}.postinst.log")
        val process = process(listOf(binary(shell).path, file.path, "configure"), home)
            .redirectErrorStream(true).redirectOutput(log).start()
        process.outputStream.close()
        val ok = process.waitFor(120, TimeUnit.SECONDS) && process.exitValue() == 0
        if (!ok) process.destroyForcibly()
        file.delete()
        if (ok) log.delete()
        return ok
    }

    private fun loadIndex(refresh: Boolean): PackageIndex {
        index?.takeIf { !refresh }?.let { return it }
        val omp = ompIndex()
        return (termuxIndex() + omp).also { index = it }
    }

    /** omp's repository is not signed, so it is trusted for omp alone. */
    private fun ompIndex() = retry { PackageIndex.parse(fetch("${OMP}Packages").inputStream().bufferedReader(), OMP) }.only("omp")

    /** Termux's package list, checked against the InRelease file its build key signs. */
    private fun termuxIndex(): PackageIndex {
        val keys = listOf(OpenPgp.publicKey(assets.open(TERMUX_KEY).use { it.readBytes() }))
        val last = try {
            if (releaseDate.exists()) Instant.parse(releaseDate.readText()) else Instant.MIN
        } catch (_: DateTimeParseException) {
            Instant.MIN // Cut short by a full disk. Without this nothing could be installed any more.
        }
        val (release, packages) = retry {
            val inRelease = fetch("${TERMUX}dists/stable/InRelease").decodeToString()
            val release = AptRelease.verify(inRelease, keys, "stable", Instant.now(), last)
            val packages = fetch("${TERMUX}dists/stable/$TERMUX_PACKAGES")
            release.check(TERMUX_PACKAGES, packages)
            release to packages
        }
        releaseDate.replaceWith(release.date.toString())
        return PackageIndex.parse(packages.inputStream().bufferedReader(), TERMUX)
    }

    private fun fetch(url: String): ByteArray = open(url).inputStream.use { it.readBytes() }

    private suspend fun download(pkg: DebPackage, onProgress: (Long) -> Unit): File {
        val target = File(cache, "${pkg.name}.deb")
        // Left by an install that did not finish.
        if (target.length() == pkg.size && sha256(target) == pkg.sha256) return target
        val context = currentCoroutineContext()
        return retry {
            val digest = MessageDigest.getInstance("SHA-256")
            open(pkg.url).inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    var total = 0L
                    while (true) {
                        context.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        total += read
                        onProgress(total)
                    }
                }
            }
            if (hex(digest) != pkg.sha256) throw IOException(say("install.damaged", "name" to pkg.name))
            target
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return hex(digest)
    }

    private fun hex(digest: MessageDigest) = digest.digest().joinToString("") { "%02x".format(it) }

    private inline fun <T> retry(block: () -> T): T {
        var last: IOException? = null
        repeat(3) { attempt ->
            try {
                return block()
            } catch (e: IOException) {
                last = e
                Thread.sleep(1000L * (attempt + 1))
            }
        }
        throw InstallException(say("install.failed", "why" to last?.message.orEmpty()), last)
    }

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode} $url")
        return connection
    }

    private fun readInstalled(): Map<String, String> =
        if (!record.exists()) emptyMap()
        else Json.parseToJsonElement(record.readText()).jsonObject.mapValues { it.value.jsonPrimitive.content }

    private fun writeInstalled(packages: Map<String, String>) {
        record.parentFile!!.mkdirs()
        val next = File(record.path + ".new")
        next.writeText(JsonObject(packages.mapValues { JsonPrimitive(it.value) }).toString())
        Files.move(next.toPath(), record.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        private const val MB = 1024 * 1024

        /** Both need programs Android does not have; without a browser omp refuses to open a session. */
        private const val OMP_DEFAULTS = "browser:\n  enabled: false\ncomputer:\n  enabled: false\n"

        /** The only commands "Automatic" asks about: what they delete or publish cannot be taken back. omp checks each part of a chained command. */
        private val HARD_TO_UNDO = listOf(
            "rm *", "rmdir *", "shred *", "find * -delete*", "git push* --force*", "git push* -f*", "git push* --delete*", "git reset --hard*", "git clean*",
            "git checkout -- *", "git restore *", "git branch -D*", "git stash drop*", "git stash clear*", "npm publish*", "npx * deploy*", "npm run deploy*",
            "gh pr merge*", "gh repo delete*", "gh release create*", "gh release delete*", "gh api*DELETE*",
            // Gives the link that drives a shared conversation, approvals included.
            "*omp collab*",
        )

        /**
         * Laid over the user's omp settings.
         * With `commands` on, omp calls the phone tools from inside bash, and every tap would ask as a command.
         */
        internal fun policy(approval: Settings.Approval): String = buildString {
            append("mcp:\n  evalNamespaces: false\n  namespaceThreshold: 0\n") // Else a phone tool is called through Python, and the user is asked about code.
            // Off in omp unless it runs in a terminal. Without it a step is only known by its command.
            append("tools:\n  commands: false\n  intentTracing: true\n")
            if (approval == Settings.Approval.All) return@buildString
            val usual = if (approval == Settings.Approval.Auto) "allow" else "prompt"
            append("  approval:\n")
            for (tool in listOf("bash", "eval", "task", "mcp__phone_package_install", "mcp__phone_url_open", "mcp__phone_calendar_add", "mcp__phone_service_call")) append("    $tool: $usual\n")
            if (approval == Settings.Approval.Auto) {
                append("bash:\n  patterns:\n")
                for (command in HARD_TO_UNDO) append("    - match: \"$command\"\n      approval: prompt\n")
            }
        }

        private const val TERMUX = "https://packages.termux.dev/apt/termux-main/"
        private const val OMP = "https://github.com/jamesandrs/omp-termux/releases/latest/download/"
        private const val TERMUX_PACKAGES = "main/binary-aarch64/Packages"

        /**
         * The key of Termux's automatic builds, which signs the stable repository:
         * CC72CF8BA7DBFA0182877D045A897D96E57CF20C. From `packages/termux-keyring/termux-autobuilds.gpg`
         * of github.com/termux/termux-packages; the same bytes ship in the termux-keyring 3.15 package.
         */
        internal const val TERMUX_KEY = "keys/termux-autobuilds.gpg"

        private val REQUIRED = listOf(
            "bash", "coreutils", "termux-exec", "ca-certificates", "curl", "git", "ripgrep", "fd", "grep", "sed", "gawk",
            "findutils", "tar", "gzip", "xz-utils", "unzip", "which", "less", "procps", "diffutils", "patch", "jq", "omp",
        )

        val BUNDLES = listOf(
            Bundle("base", "tools.base", "tools.base_detail", REQUIRED, required = true),
            Bundle("node", "tools.node", "tools.node_detail", listOf("nodejs")),
            Bundle("python", "tools.python", "tools.python_detail", listOf("python", "python-pip")),
            Bundle("cpp", "tools.cpp", "tools.cpp_detail", listOf("clang", "make", "cmake")),
            Bundle("github", "tools.github", "tools.github_detail", listOf("gh", "openssh")),
            Bundle("go", "tools.go", "tools.go_detail", listOf("golang")),
            Bundle("rust", "tools.rust", "tools.rust_detail", listOf("rust")),
        )
    }
}

private class PrefixSink(private val prefix: File) : DebSink {
    val paths = ArrayList<String>()

    override fun directory(path: String) {
        File(prefix, path).mkdirs()
    }

    override fun file(path: String, executable: Boolean, content: InputStream) = replace(path) { target ->
        target.outputStream().use { PrefixRewriter.copy(content, it) }
        Os.chmod(target.path, if (executable) 0b111_000_000 else 0b110_000_000)
    }

    override fun symlink(path: String, target: String) = replace(path) { Os.symlink(target, it.path) }

    override fun copy(path: String, source: String) = replace(path) { target ->
        val from = File(prefix, source)
        from.copyTo(target)
        if (from.canExecute()) Os.chmod(target.path, 0b111_000_000)
    }

    /** Writes beside the target and renames, so a running binary keeps its old file. */
    private fun replace(path: String, write: (File) -> Unit) {
        val target = File(prefix, path)
        target.parentFile!!.mkdirs()
        val next = File(target.path + ".omp-new")
        next.delete()
        try {
            write(next)
            Os.rename(next.path, target.path)
        } catch (e: ErrnoException) {
            // Such as no space left. It is not an IOException, which is what an install reports as its failure.
            throw IOException(e.message, e)
        }
        paths += path
    }
}
