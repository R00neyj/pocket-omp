package sh.omp.app.companion

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Duration

/** What another app shared into omp and the composer has not taken yet. */
data class SharedDraft(val text: String, val files: List<File>)

private const val MAX_SHARED_BYTES = 50L * 1024 * 1024
private const val MAX_NAME = 60
private val SHARED_AGE = Duration.ofDays(7)

internal class TooLargeException : IOException()

object Shared {
    private val pending = MutableStateFlow<SharedDraft?>(null)
    val draft: StateFlow<SharedDraft?> = pending

    /** A second share before the first was taken joins it. */
    fun publish(next: SharedDraft) {
        if (next.text.isBlank() && next.files.isEmpty()) return
        pending.update { old ->
            if (old == null) next
            else SharedDraft(listOf(old.text, next.text).filter { it.isNotBlank() }.joinToString("\n"), old.files + next.files)
        }
    }

    /** Hands the draft over once. */
    fun take(): SharedDraft? = pending.getAndUpdate { null }

    /**
     * Copies [input] into [folder] under a name that is free and safe to write after an "@" in a message.
     * Throws [TooLargeException] above [limit] and leaves nothing behind when it fails.
     */
    fun copy(input: InputStream, folder: File, name: String, limit: Long = MAX_SHARED_BYTES): File {
        folder.mkdirs()
        val file = free(folder, safeName(name))
        var done = false
        try {
            file.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > limit) throw TooLargeException()
                    out.write(buffer, 0, read)
                }
            }
            done = true
        } finally {
            if (!done) file.delete()
        }
        return file
    }

    /** Deletes shared files older than 7 days. */
    fun prune(folder: File, now: Long = System.currentTimeMillis()) {
        val oldest = now - SHARED_AGE.toMillis()
        folder.listFiles()?.forEach { if (it.isFile && it.lastModified() < oldest) it.delete() }
    }

    internal fun safeName(name: String): String {
        val clean = name.substringAfterLast('/').substringAfterLast('\\')
            .map { if (it.isLetterOrDigit() || it in "._-()") it else '_' }.joinToString("")
            .trimStart('.')
        if (clean.isEmpty()) return "file"
        if (clean.length <= MAX_NAME) return clean
        val end = clean.substring(clean.lastIndexOf('.').takeIf { it >= 0 && clean.length - it <= 10 } ?: clean.length)
        return clean.take(MAX_NAME - end.length) + end
    }

    /** Creates the file, so that two copies never pick the same name. */
    private fun free(folder: File, name: String): File {
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var file = File(folder, name)
        var number = 2
        while (!file.createNewFile()) file = File(folder, "${name.substring(0, dot)}-${number++}${name.substring(dot)}")
        return file
    }
}
