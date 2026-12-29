package sh.omp.app.companion

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import android.provider.OpenableColumns
import android.widget.Toast
import sh.omp.app.App
import sh.omp.app.MainActivity
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * The share target. It stays until the copies are done, because the right to read what was shared ends with it.
 * Nothing is sent: the text and files only become a draft the user sees.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as App
        val (text, uris) = try {
            given()
        } catch (_: RuntimeException) {
            // Any app can start this, with extras that cannot be read.
            return finish()
        }
        thread {
            val folder = File(app.environment.home, "shared")
            Shared.prune(folder)
            val files = ArrayList<File>()
            var unreadable = 0
            var tooLarge = 0
            for (uri in uris) {
                try {
                    files.add(copy(uri, folder))
                } catch (_: TooLargeException) {
                    tooLarge++
                } catch (_: IOException) {
                    unreadable++
                } catch (_: SecurityException) {
                    unreadable++
                }
            }
            runOnUiThread {
                val language = app.languages.select(null)
                val problems = listOfNotNull(
                    unreadable.takeIf { it > 0 }?.let { language.text("share.unreadable", "count" to it) },
                    tooLarge.takeIf { it > 0 }?.let { language.text("share.too_large", "count" to it) },
                )
                if (problems.isNotEmpty()) Toast.makeText(app, problems.joinToString("\n"), Toast.LENGTH_LONG).show()
                if (text.isNotBlank() || files.isNotEmpty()) {
                    Shared.publish(SharedDraft(text, files))
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                finish()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun given(): Pair<String, List<Uri>> {
        val streams: List<Any?> = if (intent.action == Intent.ACTION_SEND_MULTIPLE) intent.getParcelableArrayListExtra<Parcelable>(Intent.EXTRA_STREAM).orEmpty()
        else listOf(intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM))
        return intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().take(MAX_TEXT) to streams.filterIsInstance<Uri>().take(MAX_FILES)
    }

    private fun copy(uri: Uri, folder: File): File {
        // A file: address could point at this app's own private files and put them into the draft.
        if (uri.scheme != "content") throw IOException()
        // A provider of another app may fail with any runtime error.
        val name = try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (_: RuntimeException) {
            null
        }
        val input = try {
            contentResolver.openInputStream(uri)
        } catch (e: RuntimeException) {
            throw IOException(e)
        } ?: throw IOException()
        return input.use { Shared.copy(it, folder, name ?: uri.lastPathSegment ?: "file") }
    }

    private companion object {
        const val MAX_FILES = 20
        const val MAX_TEXT = 100_000
    }
}
