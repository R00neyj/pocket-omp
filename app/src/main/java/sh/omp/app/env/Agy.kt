package sh.omp.app.env

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import sh.omp.app.Settings
import sh.omp.app.acp.string
import sh.omp.app.i18n.say
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** What Google's updater says about the newest Android build. */
data class AgyManifest(val version: String, val url: String, val sha512: String) {
    companion object {
        /** Null for anything that is not a version, an https address and a SHA-512. */
        fun parse(text: String): AgyManifest? {
            val json = try {
                Json.parseToJsonElement(text) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return null
            val version = json.string("version")?.takeIf { it.isNotBlank() } ?: return null
            val url = json.string("url")?.takeIf { it.startsWith("https://") } ?: return null
            val sha512 = json.string("sha512")?.lowercase()?.takeIf { SHA512.matches(it) } ?: return null
            return AgyManifest(version, url, sha512)
        }

        private val SHA512 = Regex("[0-9a-f]{128}")
    }
}

/**
 * Google's Antigravity CLI, one native binary that the phone downloads from Google itself. Its terms allow no
 * redistribution, so it is not in the APK.
 */
class Agy(private val files: File, private val cache: File) {
    private val directory = File(files, "agy")
    val binary = File(directory, "agy")
    private val record = File(directory, "version")
    private val lock = Mutex()

    private val _installed = MutableStateFlow(if (binary.exists() && record.exists()) record.readText() else null)
    /** The installed version; null when there is none. */
    val installed: StateFlow<String?> = _installed

    private val _latest = MutableStateFlow<String?>(null)
    val latest: StateFlow<String?> = _latest

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress

    suspend fun check() = withContext(Dispatchers.IO) {
        try {
            _latest.value = manifest().version
        } catch (_: IOException) {
            // Offline: no update is offered.
        }
    }

    /** Installs or replaces the binary with the newest one. */
    suspend fun install() = withContext(Dispatchers.IO) {
        lock.withLock {
            val archive = File(cache, "agy.tar.gz")
            try {
                _progress.value = Progress(say("install.downloading", "name" to NAME), 0f)
                val manifest = manifest()
                _latest.value = manifest.version
                if (files.usableSpace < NEEDED) {
                    throw InstallException(say("install.space", "needed" to "${NEEDED / MB}MB", "free" to "${files.usableSpace / MB}MB"))
                }
                cache.mkdirs()
                directory.mkdirs()
                val connection = open(manifest.url)
                val total = connection.contentLengthLong.coerceAtLeast(1)
                val context = currentCoroutineContext()
                var shown = 0L
                connection.inputStream.use { input ->
                    receive(input, archive, manifest.sha512) { got ->
                        context.ensureActive()
                        if (got - shown >= MB) {
                            shown = got
                            _progress.value = Progress(say("install.downloading", "name" to NAME), (got.toFloat() / total).coerceAtMost(1f))
                        }
                    }
                }
                _progress.value = Progress(say("install.installing", "name" to NAME), 1f)
                // Written beside and renamed, so a running agy keeps its old file.
                val next = File(directory, "agy.new")
                unpackAgy(archive, next)
                if (!next.setExecutable(true, true)) throw IOException(say("install.damaged", "name" to NAME))
                Files.move(next.toPath(), binary.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                record.writeText(manifest.version)
                _installed.value = manifest.version
            } catch (e: IOException) {
                throw InstallException(say("install.failed", "why" to e.message.orEmpty()), e)
            } finally {
                archive.delete()
                _progress.value = null
            }
        }
    }

    /** The sign-in and the conversations stay in the home directory. */
    suspend fun remove() = withContext(Dispatchers.IO) {
        lock.withLock {
            record.delete()
            _installed.value = null
            directory.deleteRecursively()
            Unit
        }
    }

    private fun manifest(): AgyManifest =
        AgyManifest.parse(open(MANIFEST).inputStream.use { it.readBytes().decodeToString() }) ?: throw IOException("Bad manifest")

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode} $url")
        return connection
    }

    private companion object {
        const val NAME = "agy"
        const val MB = 1024 * 1024
        /** About 90MB of download beside 290MB of binary, with room to spare. */
        const val NEEDED = 450L * MB
        const val MANIFEST = "https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/android_arm64.json"
    }
}

/** Saves [input] as [target] and keeps it only when its SHA-512 is [sha512]. */
internal fun receive(input: InputStream, target: File, sha512: String, onBytes: (Long) -> Unit = {}) {
    val digest = MessageDigest.getInstance("SHA-512")
    var whole = false
    try {
        target.outputStream().use { output ->
            val buffer = ByteArray(1 shl 16)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                digest.update(buffer, 0, read)
                total += read
                onBytes(total)
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != sha512) throw IOException(say("install.damaged", "name" to "agy"))
        whole = true
    } finally {
        if (!whole) target.delete()
    }
}

/** The archive holds one file, `antigravity`. */
internal fun unpackAgy(archive: File, target: File) {
    TarArchiveInputStream(GZIPInputStream(archive.inputStream().buffered())).use { tar ->
        while (true) {
            val entry = tar.nextEntry ?: throw IOException(say("install.damaged", "name" to "agy"))
            if (entry.isFile && entry.name.removePrefix("./") == "antigravity") break
        }
        target.outputStream().use { tar.copyTo(it, 1 shl 16) }
    }
}

/** Commands that delete or publish for good, as agy matches them: word by word from the start. The same ones as for omp in [Environment]. */
private val HARD_TO_UNDO = listOf(
    "rm", "rmdir", "shred", "git reset --hard", "git clean", "git checkout --", "git restore",
    "git branch -D", "git stash drop", "git stash clear", "npm publish", "regex:npx \\S+ deploy.*", "regex:npm run deploy.*",
    "gh pr merge", "gh repo delete", "gh release create", "gh release delete", "omp collab",
    // Each word of a pattern matches one word, so an option is looked for at each place it usually stands.
) + (1..8).map { "regex:find " + "\\S+ ".repeat(it) + "-delete" } +
    (0..4).flatMap { listOf("regex:git push " + "\\S+ ".repeat(it) + "(-f|--force\\S*|--delete)", "regex:gh api " + "\\S+ ".repeat(it) + "\\S*DELETE") }

/**
 * agy's `settings.json`. Deny beats ask beats allow. agy has no extension of ours, so this is all that makes it ask.
 * [Settings.Approval.All] is the `--dangerously-skip-permissions` flag, not a rule.
 */
internal fun agySettings(approval: Settings.Approval): String = buildJsonObject {
    put("toolPermission", "request-review")
    put("agentMode", "")
    put("enableTerminalSandbox", false)
    putJsonObject("permissions") {
        if (approval == Settings.Approval.All) return@putJsonObject
        val auto = approval == Settings.Approval.Auto
        putJsonArray("allow") {
            add("mcp(phone/*)")
            if (auto) {
                add("command(*)")
                add("read_file(*)")
                add("read_url(*)")
            }
        }
        putJsonArray("ask") {
            if (auto) HARD_TO_UNDO.forEach { add("command($it)") } else {
                add("command(*)")
                for (tool in listOf("url_open", "calendar_add", "package_install", "service_call")) add("mcp(phone/$tool)")
            }
        }
    }
}.toString()
