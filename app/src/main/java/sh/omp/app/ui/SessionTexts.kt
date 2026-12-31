package sh.omp.app.ui

import java.time.Instant
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.omp.app.acp.array
import sh.omp.app.acp.obj
import sh.omp.app.acp.string
import sh.omp.app.companion.AppContext

/** What was said in omp's conversations, read from its session files under [folder] and kept while the search is typed. */
internal class SessionTexts(private val folder: File) {
    private class Kept(val changed: Long, val messages: List<String>)

    private val kept = ConcurrentHashMap<File, Kept>()
    private val size = AtomicLong()

    /** For each of the conversations [ids] in which a message has all of [words]: its id and the text around the newest such place. */
    fun search(ids: Set<String>, words: Words): Flow<Pair<String, String>> = flow {
        val files = folder.listFiles().orEmpty().flatMap { it.listFiles { file -> file.name.endsWith(".jsonl") }.orEmpty().asList() }
            .map { it.name.removeSuffix(".jsonl").substringAfterLast('_') to it }.filter { it.first in ids }.sortedByDescending { it.second.lastModified() }
        for ((id, file) in files) {
            val context = currentCoroutineContext()
            messages(file) { context.ensureActive() }.lastOrNull(words::inTalk)?.let { emit(id to excerpt(it, words)) }
        }
    }.flowOn(Dispatchers.IO)

    private fun messages(file: File, check: () -> Unit): List<String> {
        val changed = file.lastModified()
        kept[file]?.takeIf { it.changed == changed }?.let { return it.messages }
        val messages = ArrayList<String>()
        try {
            file.bufferedReader().useLines { lines -> lines.forEach { check(); said(it)?.let(messages::add) } }
        } catch (_: IOException) {
            // Deleted meanwhile: what was read stays.
        }
        if (size.addAndGet(messages.sumOf { it.length.toLong() }) < MOST_KEPT) kept[file] = Kept(changed, messages)
        return messages
    }

    private companion object {
        /** Characters, two bytes each. */
        const val MOST_KEPT = 8_000_000L
    }
}

/** A message of the user or the agent, as the conversation shows it. */
internal class Spoken(val user: Boolean, val text: String, val at: Instant?, val id: String? = null)

internal fun said(line: String): String? = spoken(line)?.text

/** What a session file's [line] says, null when it is no such message. */
internal fun spoken(line: String): Spoken? {
    // Told apart without parsing: the results of tools are long.
    val role = line.indexOf("\"role\":\"").takeIf { it >= 0 && line.startsWith("{\"type\":\"message\"") } ?: return null
    val user = line.startsWith("user\"", role + 8)
    if (!user && !line.startsWith("assistant\"", role + 8)) return null
    val entry = try {
        Json.parseToJsonElement(line) as? JsonObject ?: return null
    } catch (_: SerializationException) {
        return null
    }
    val message = entry.obj("message") ?: return null
    val text = (message["content"] as? JsonPrimitive)?.content
        ?: message.array("content").mapNotNull { part -> (part as? JsonObject)?.takeIf { it.string("type") == "text" }?.string("text") }.joinToString("\n")
    val shown = (if (user) AppContext.split(text).text else plainText(text)).ifBlank { return null }
    return Spoken(user, shown, entry.string("timestamp")?.let { runCatching { Instant.parse(it) }.getOrNull() }, entry.string("id"))
}

/** One line of [text] from a little before the first match. */
internal fun excerpt(text: String, words: Words): String {
    val at = words.places(text, talk = true).firstOrNull()?.first ?: 0
    var from = maxOf(text.lastIndexOf('\n', at) + 1, at - BEFORE)
    if (from > 0 && Character.isLowSurrogate(text[from])) from--
    var to = minOf(text.length, at + AFTER)
    if (to < text.length && Character.isLowSurrogate(text[to])) to--
    val cut = from > 0 && text[from - 1] != '\n'
    return (if (cut) "…" else "") + text.substring(from, to).replace('\n', ' ').trim()
}

private const val BEFORE = 16
private const val AFTER = 120
