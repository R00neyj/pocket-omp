package sh.omp.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import sh.omp.app.App
import sh.omp.app.env.InstallException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest

/** Problems are keys of the language files. A version is null until a check found one. */
data class UpdateState(
    val app: String? = null,
    val omp: String? = null,
    val checking: Boolean = false,
    val appProblem: String? = null,
    val ompProblem: String? = null,
    /** Share of the APK received; null when nothing is downloading. */
    val download: Float? = null,
    val downloadProblem: String? = null,
    /** A checked APK waiting for the system installer. */
    val apk: File? = null,
    /** The installer, or the permission page before it, was already opened for [apk] without a tap. */
    val handedOff: Boolean = false,
)

private class Problem(val key: String) : Exception(key)

/** Looks for newer versions of this app and of omp, and fetches this app's APK. Nothing installs by itself. */
class Updates private constructor(private val context: App) {
    private val preferences = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val directory = File(context.cacheDir, "updates")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var checking: Job? = null
    private var downloading: Job? = null

    private val _state = MutableStateFlow(UpdateState(preferences.getString("app", null), preferences.getString("omp", null)))
    val state: StateFlow<UpdateState> = _state

    /** Unless [force], at most once a day. */
    fun check(force: Boolean) {
        if (checking?.isActive == true) return
        val now = System.currentTimeMillis()
        if (!force && now - preferences.getLong("checkedAt", 0) in 0 until DAY) return
        preferences.edit().putLong("checkedAt", now).apply()
        _state.update { it.copy(checking = true, appProblem = null, ompProblem = null) }
        checking = scope.launch {
            launch {
                try {
                    val release = withContext(Dispatchers.IO) { latest() }
                    remember("app", release?.version)
                    _state.update { it.copy(app = release?.version, appProblem = if (release == null) "update.no_release" else null) }
                } catch (e: Problem) {
                    _state.update { it.copy(appProblem = e.key) }
                }
            }
            launch {
                try {
                    val version = context.environment.latestOmp()
                    remember("omp", version)
                    _state.update { it.copy(omp = version) }
                } catch (_: InstallException) {
                    _state.update { it.copy(ompProblem = "update.check_failed") }
                }
            }
        }.also { job -> job.invokeOnCompletion { _state.update { it.copy(checking = false) } } }
    }

    /** Downloads the newest APK and checks it; [UpdateState.apk] is set when the installer may open. */
    fun download() {
        if (downloading?.isActive == true) return
        _state.update { it.copy(download = 0f, downloadProblem = null, apk = null, handedOff = false) }
        downloading = scope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    val release = latest() ?: throw Problem("update.no_release")
                    fetch(release).also(::verify)
                }
                _state.update { it.copy(apk = apk) }
            } catch (e: Problem) {
                _state.update { it.copy(downloadProblem = e.key) }
            } finally {
                _state.update { it.copy(download = null) }
            }
        }
    }

    fun handOff() = _state.update { it.copy(handedOff = true) }

    fun installer(apk: File): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.updates", apk), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun remember(key: String, value: String?) = preferences.edit().putString(key, value).apply()

    /** Null when nothing has been released yet. */
    private fun latest(): Release? = network("update.check_failed") {
        val connection = open(LATEST)
        try {
            when (connection.responseCode) {
                200 -> parseRelease(connection.inputStream.use { it.readBytes() }.decodeToString())
                404 -> null
                403, 429 -> throw Problem("update.rate_limited")
                else -> throw Problem("update.check_failed")
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun fetch(release: Release): File {
        val expected = release.sha256 ?: network("update.failed") {
            parseChecksum(text(release.checksumUrl!!)) ?: throw Problem("update.bad_file")
        }
        directory.mkdirs()
        val target = File(directory, "omp-mobile-${release.version}.apk")
        val part = File(target.path + ".part")
        // Other versions are of no use any more.
        directory.listFiles()?.filter { it != target && it != part }?.forEach { it.delete() }
        if (target.exists() && sha256(target) == expected) return target
        network("update.failed") { receive(release, part) }
        if (sha256(part) != expected) {
            part.delete()
            throw Problem("update.bad_file")
        }
        if (!part.renameTo(target)) throw Problem("update.failed")
        return target
    }

    /** Continues [part] where an earlier attempt stopped, or starts over when the server will not. */
    private suspend fun receive(release: Release, part: File) {
        val job = currentCoroutineContext()
        var have = part.length()
        if (release.size > 0 && have == release.size) return
        if (have > release.size) have = 0
        val connection = open(release.apkUrl)
        try {
            if (have > 0) connection.setRequestProperty("Range", "bytes=$have-")
            val append = when (connection.responseCode) {
                206 -> true
                200 -> false
                else -> {
                    part.delete()
                    throw IOException("HTTP ${connection.responseCode}")
                }
            }
            var total = if (append) have else 0L
            connection.inputStream.use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(1 shl 16)
                    var shown = -1
                    while (true) {
                        job.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        total += read
                        val percent = if (release.size > 0) (total * 100 / release.size).toInt() else 0
                        if (percent != shown) {
                            shown = percent
                            _state.update { it.copy(download = percent / 100f) }
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    /** The same checks Android makes, made early so that a refusal can be explained. */
    private fun verify(apk: File) {
        val packages = context.packageManager
        val new = packages.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
        val old = packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val problem = when {
            new == null || new.packageName != context.packageName || new.longVersionCode <= old.longVersionCode -> "update.bad_file"
            !sameSigner(old, new) -> "update.other_signature"
            else -> return
        }
        apk.delete()
        throw Problem(problem)
    }

    private fun sameSigner(old: PackageInfo, new: PackageInfo): Boolean {
        val mine = old.signingInfo ?: return false
        val theirs = new.signingInfo ?: return false
        val current: Array<Signature> = mine.apkContentsSigners
        if (mine.hasMultipleSigners() || theirs.hasMultipleSigners()) return current.toSet() == theirs.apkContentsSigners.toSet()
        // The history of a rotated key still lists the key it replaced.
        return theirs.signingCertificateHistory.any { it == current.single() }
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
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private inline fun <T> network(failed: String, block: () -> T): T = try {
        block()
    } catch (_: UnknownHostException) {
        throw Problem("update.offline")
    } catch (_: IOException) {
        throw Problem(failed)
    } catch (_: SerializationException) {
        throw Problem(failed)
    }

    private fun text(url: String): String {
        val connection = open(url)
        try {
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use { it.readBytes() }.decodeToString()
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "omp-mobile")
    }

    companion object {
        private const val LATEST = "https://api.github.com/repos/R00neyj/omp-mobile/releases/latest"
        private const val DAY = 24 * 60 * 60 * 1000L
        private var instance: Updates? = null

        /** Main thread only. Downloads outlive the screen that started them. */
        fun of(context: Context): Updates = instance ?: Updates(context.applicationContext as App).also { instance = it }
    }
}
