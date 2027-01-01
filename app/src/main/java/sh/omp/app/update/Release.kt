package sh.omp.app.update

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** A published build of this app. [sha256] comes from the asset digest; [checksumUrl] is the `.sha256` file. */
data class Release(val version: String, val apkUrl: String, val size: Long, val sha256: String?, val checksumUrl: String?)

/** What is new in [version], in Markdown. */
data class Notes(val version: String, val text: String)

/** What the files of a release are called before the version. Installed apps look for these names. */
internal const val APP_FILE = "pocket-omp"
internal const val HELPER_FILE = "pocket-omp-helper"

private val VERSION = Regex("""\d+\.\d+\.\d+""")
private val SHA256 = Regex("[0-9a-fA-F]{64}")
private val ALL_COMMITS = Regex("""^\*\*(전체 변경|Full Changelog):?\*\*""")

/** Numbers compare as numbers, a missing part is 0, and a word (`-rc1`) comes before the version without it. */
fun compareVersions(a: String, b: String): Int {
    fun parts(version: String) = version.removePrefix("v").split('.', '-', '+')
    val left = parts(a)
    val right = parts(b)
    for (i in 0 until maxOf(left.size, right.size)) {
        val x = left.getOrNull(i)
        val y = right.getOrNull(i)
        val m = if (x == null) 0L else x.toLongOrNull()
        val n = if (y == null) 0L else y.toLongOrNull()
        val order = when {
            m != null && n != null -> m.compareTo(n)
            m != null -> 1
            n != null -> -1
            else -> x!!.compareTo(y!!)
        }
        if (order != 0) return order
    }
    return 0
}

/**
 * GitHub's "latest release" answer. Null when the release cannot be installed from: a tag that is not a version,
 * no APK of that version, or nothing to check the APK against.
 *
 * @throws SerializationException when [json] is not JSON.
 */
fun parseRelease(json: String, file: String = APP_FILE): Release? {
    val release = Json.parseToJsonElement(json) as? JsonObject ?: return null
    val version = release["tag_name"].text()?.removePrefix("v")?.takeIf(VERSION::matches) ?: return null
    val assets = (release["assets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().associateBy { it["name"].text() }
    val name = "$file-$version.apk"
    val apk = assets[name] ?: return null
    val url = apk["browser_download_url"].text() ?: return null
    val digest = apk["digest"].text()?.takeIf { it.startsWith("sha256:") }?.let { parseChecksum(it.removePrefix("sha256:")) }
    val checksum = assets["$name.sha256"]?.get("browser_download_url").text()
    if (digest == null && checksum == null) return null
    return Release(version, url, (apk["size"] as? JsonPrimitive)?.longOrNull ?: 0, digest, checksum)
}

/**
 * What GitHub's answer about a release says is new, without the closing link to all commits. Null when it says nothing.
 *
 * @throws SerializationException when [json] is not JSON.
 */
fun parseNotes(json: String): Notes? {
    val release = Json.parseToJsonElement(json) as? JsonObject ?: return null
    val version = release["tag_name"].text()?.removePrefix("v")?.takeIf(VERSION::matches) ?: return null
    val text = release["body"].text().orEmpty().lines().filterNot(ALL_COMMITS::containsMatchIn).joinToString("\n").trim()
    return if (text.isEmpty()) null else Notes(version, text)
}

/** The hash at the start of `sha256sum` output. */
fun parseChecksum(text: String): String? =
    text.trim().substringBefore(' ').takeIf(SHA256::matches)?.lowercase()

private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull
