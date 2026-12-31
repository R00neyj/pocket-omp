package sh.omp.app.companion

import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import sh.omp.app.hideSecrets
import sh.omp.app.ui.Spoken
import sh.omp.app.ui.spoken

private const val MOST = 30
private const val LONGEST = 400
private val OLDEST: Duration = Duration.ofDays(7)
private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * The end of the assistant's chat [id], for the runs that write news: what was settled there is nowhere else. Both sides,
 * as "I sent it" says nothing without the draft before it.
 */
internal fun recentChat(sessions: File, id: String, now: Instant, zone: ZoneId): List<String> {
    val file = sessions.listFiles().orEmpty().firstNotNullOfOrNull { folder ->
        folder.listFiles { file -> file.name.endsWith("_$id.jsonl") }?.firstOrNull()
    } ?: return emptyList()
    val last = ArrayDeque<Spoken>()
    try {
        file.bufferedReader().useLines { lines ->
            for (line in lines) {
                last += spoken(line) ?: continue
                if (last.size > MOST) last.removeFirst()
            }
        }
    } catch (_: IOException) {
        // Deleted meanwhile: what was read stays.
    }
    return last.filter { it.at != null && it.at > now - OLDEST }.map { said ->
        // Hidden before it is cut, which could leave half a key.
        val text = hideSecrets(said.text).replace(Regex("\\s+"), " ")
        "${TIME.format(said.at!!.atZone(zone))} ${if (said.user) "user" else "assistant"}: ${if (text.length > LONGEST) text.take(LONGEST) + "…" else text}"
    }
}
