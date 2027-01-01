package sh.omp.app.companion

import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import sh.omp.app.hideSecrets
import sh.omp.app.ui.Spoken
import sh.omp.app.ui.Words
import sh.omp.app.ui.spoken

private const val HITS = 10
private const val HIT_BEFORE = 80
private const val HIT_LENGTH = 400
private const val PAGE = 30
private const val PAGE_LINE = 600
private const val MOST = 30
private const val LONGEST = 400
private val OLDEST: Duration = Duration.ofDays(7)
private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * The end of the assistant's chat [id], for the runs that write news: what was settled there is nowhere else. Both sides,
 * as "I sent it" says nothing without the draft before it.
 */
internal fun recentChat(sessions: File, id: String, now: Instant, zone: ZoneId): List<String> {
    val file = chatFile(sessions, id) ?: return emptyList()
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

private fun chatFile(sessions: File, id: String): File? = sessions.listFiles().orEmpty().firstNotNullOfOrNull { folder ->
    folder.listFiles { file -> file.name.endsWith("_$id.jsonl") }?.firstOrNull()
}

/** The assistant's chat [id] and the ones before it, oldest first: their names begin with the time. */
internal fun chatFiles(sessions: File, id: String): List<File> =
    chatFile(sessions, id)?.parentFile?.listFiles { file -> file.name.endsWith(".jsonl") }.orEmpty().sortedBy { it.name }

private fun eachSaid(files: List<File>, take: (Spoken) -> Unit) {
    for (file in files) try {
        file.bufferedReader().useLines { lines -> for (line in lines) spoken(line)?.takeIf { it.at != null }?.let(take) }
    } catch (_: IOException) {
        // Deleted meanwhile: what was read stays.
    }
}

/** What both sides said after [since], oldest first. */
internal fun saidSince(files: List<File>, since: Instant): List<Spoken> =
    buildList { eachSaid(files) { if (it.at!! > since) add(it) } }.sortedBy { it.at }

/**
 * What the assistant finds in its own chat. With [query] the messages with most of its words, the newest first; without
 * one what was said in the time asked for, from its beginning. The user's last message and what came after are left out:
 * they are the question itself.
 */
internal fun searchChat(files: List<File>, query: String, from: Instant?, to: Instant?, zone: ZoneId): String {
    val words = query.split(Regex("\\s+")).filter(String::isNotEmpty).map(::Words)
    var asked: Instant? = null
    val found = ArrayList<kotlin.Pair<Int, Spoken>>()
    val best = compareByDescending<kotlin.Pair<Int, Spoken>> { it.first }.thenByDescending { it.second.at }
    eachSaid(files) { said ->
        val at = said.at!!
        if (said.user) asked = at
        if ((from != null && at < from) || (to != null && at >= to)) return@eachSaid
        if (words.isEmpty()) {
            // One more tells that there is more.
            if (found.size <= PAGE) found += 0 to said
            return@eachSaid
        }
        val count = words.count { it.inTalk(said.text) }
        if (count > 0) found += count to said
        // A year of chat is not held at once.
        if (found.size > 1000) found.sortedWith(best).take(200).let { found.clear(); found.addAll(it) }
    }
    val before = found.filter { hit -> asked.let { it == null || hit.second.at!! < it } }
    fun line(said: Spoken, start: Int, length: Int): String {
        val text = said.text
        val shown = hideSecrets(text).let { if (it == text) text.substring(start, minOf(text.length, start + length)) else it.take(length) }
        val cut = (if (start > 0) "…" else "") + shown.replace(Regex("\\s+"), " ").trim() + if (start + length < text.length) "…" else ""
        return "[${said.id}] ${TIME.format(said.at!!.atZone(zone))} ${if (said.user) "user" else "assistant"}: $cut"
    }
    if (before.isEmpty()) return "Nothing found"
    if (words.isEmpty()) return before.take(PAGE).joinToString("\n") { line(it.second, 0, PAGE_LINE) } +
        if (before.size > PAGE) "\nThere is more: ask again from the last time shown." else ""
    val hits = before.sortedWith(best)
    return hits.take(HITS).joinToString("\n") { (_, said) ->
        val first = words.mapNotNull { it.places(said.text, talk = true).firstOrNull()?.first }.min()
        line(said, maxOf(0, first - HIT_BEFORE), HIT_LENGTH)
    } + if (hits.size > HITS) "\nThere are more: add a word or a time." else ""
}
