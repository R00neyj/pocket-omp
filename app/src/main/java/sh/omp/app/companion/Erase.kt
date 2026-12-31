package sh.omp.app.companion

import java.io.File
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import sh.omp.app.App
import sh.omp.app.KeepAliveService
import sh.omp.app.acp.array
import sh.omp.app.acp.obj
import sh.omp.app.hideSecrets
import sh.omp.app.i18n.say
import sh.omp.app.mcp.Tool
import sh.omp.app.mcp.ToolResult
import sh.omp.app.mcp.phoneTool
import sh.omp.app.ui.Spoken
import sh.omp.app.ui.spoken

internal const val ERASE_TOOL = "chat_erase"
private const val SEARCH_TOOL = "chat_search"
private const val MOST_AT_ONCE = 50
private const val QUESTION_MS = 5 * 60_000L

/** Entries that hold settings of the conversation, not what was said in it. */
private val KEPT_TYPES = setOf("session", "title", "title_change", "model_change", "thinking_level_change", "service_tier_change", "mode_change", "credential_pin", "compaction")
private val LOG = Regex("local://(\\d+)\\.log")

/**
 * @property logs numbers of the files with long tool results that the erased turns named.
 * @property times of what was erased.
 */
internal class Erased(val lines: List<String>, val logs: Set<String>, val times: List<Instant>)

private class Line(val raw: String, val entry: JsonObject) {
    val id = entry["id"].string()
    val type = entry["type"].string()
    val message = entry.obj("message")
    val role = message?.get("role").string()
    var turn = 0

    fun calls(tool: String) = role == "assistant" && message!!.array("content").any { (it as? JsonObject)?.get("name").string()?.endsWith(tool) == true }
}

private fun read(lines: List<String>): List<Line> {
    var turn = 0
    // omp cannot read a broken line either; left in, it could still hold what is to be gone.
    return lines.mapNotNull { raw -> jsonObjectOf(raw)?.let { Line(raw, it) } }.onEach {
        if (it.type == "message" && it.role == "user") turn++
        it.turn = turn
    }
}

private fun turnsOf(lines: List<Line>, ids: Set<String>) = lines.filter { it.turn > 0 && it.type == "message" && it.id in ids }.mapTo(HashSet()) { it.turn }

/** All that was said in the turns with the messages [ids]: they go as a whole, since each answer repeats its question. */
internal fun saidAround(files: List<File>, ids: Set<String>): List<Spoken> = files.flatMap { file ->
    val lines = read(file.readLines())
    val turns = turnsOf(lines, ids)
    lines.filter { it.turn in turns }.mapNotNull { spoken(it.raw) }
}

/**
 * A session file without the turns that hold the messages [ids], and without copies of them: the turn that asked for
 * this, what the search found of them, the summaries made since, and omp's copies of the instructions, which hold the
 * notes. Null when none of them is in it.
 */
internal fun erase(text: List<String>, ids: Set<String>): Erased? {
    val lines = read(text)
    val turns = turnsOf(lines, ids)
    if (turns.isEmpty()) return null
    lines.lastOrNull { it.turn > 0 && it.calls(ERASE_TOOL) }?.let { turns += it.turn }
    val gone = lines.filter { it.type !in KEPT_TYPES && (it.turn in turns || it.entry["customType"].string() == "committed-head") }.toSet()
    val erased = gone.filter { it.turn in turns }
    val copies = erased.mapNotNull { line -> line.id?.let { "[$it]" } }
    val left = lines.filter { it !in gone }

    // What followed an erased entry follows the one before it.
    val parents = gone.filter { it.id != null }.associate { it.id!! to it.entry["parentId"].string() }
    fun standing(id: String?): String? {
        var at = id
        while (at in parents) at = parents[at]
        return at
    }
    val first = lines.indexOf(erased.first())
    val places = lines.withIndex().associate { (i, line) -> line to i }
    val byId = lines.filter { it.id != null }.associateBy { it.id }
    val lastSummary = left.lastOrNull { it.type == "compaction" }

    val out = left.map { line ->
        val changed = LinkedHashMap(line.entry)
        for (key in listOf("parentId", "activeLeafId")) {
            val id = line.entry[key].string()
            if (id in parents) changed[key] = JsonPrimitive(standing(id))
        }
        if (line.type == "compaction") {
            val at = places.getValue(line)
            var from = byId[line.entry["firstKeptEntryId"].string()]
            if (from in gone) {
                from = lines.subList(places.getValue(from!!), at).firstOrNull { it !in gone && it.id != null && it.type != "compaction" }
                changed["firstKeptEntryId"] = JsonPrimitive(from?.id ?: standing(line.entry["parentId"].string()))
            }
            // Some summaries are in a form only the provider can read, so all since then go, whatever they say.
            if (at > first) {
                for (key in listOf("shortSummary", "details", "preserveData", "method", "providerReplayThroughEntryId")) changed -= key
                changed["summary"] = JsonPrimitive(
                    if (line !== lastSummary) "Deleted at the user's request." else summary(left.takeWhile { it !== (from ?: line) && it !== line }),
                )
            }
        }
        if (line.role == "toolResult" && line.message!!["toolName"].string()?.endsWith(SEARCH_TOOL) == true && copies.any { it in line.raw }) {
            val empty = JsonArray(listOf(buildJsonObject { put("type", "text"); put("text", "Deleted at the user's request.") }))
            changed["message"] = JsonObject(line.message - "details" + ("content" to empty))
        }
        if (changed == line.entry) line.raw else JsonObject(changed).toString()
    }
    return Erased(
        out, erased.flatMapTo(HashSet()) { line -> LOG.findAll(line.raw).map { it.groupValues[1] } },
        erased.mapNotNull { line -> line.entry["timestamp"].string()?.let { runCatching { Instant.parse(it) }.getOrNull() } },
    )
}

/** In place of a summary no longer there, the last things said before what the chat still holds whole. */
private fun summary(before: List<Line>): String {
    val said = before.mapNotNull { spoken(it.raw) }.takeLast(30)
    return "The summary of the earlier chat was deleted, as the user asked to delete something said there. Do not ask what it was. chat_search finds the rest. The last things said before what follows:\n" +
        said.joinToString("\n") { "${if (it.user) "user" else "assistant"}: ${hideSecrets(it.text).replace(Regex("\\s+"), " ").take(400)}" }
}

/** Erases in all [files], which omp must not have open, and returns when the erased was said. Throws [java.io.IOException]. */
internal fun eraseFiles(files: List<File>, ids: Set<String>): List<Instant> = files.flatMap { file ->
    val erased = erase(file.readLines(), ids) ?: return@flatMap emptyList()
    file.replaceWith(erased.lines.joinToString("\n", postfix = "\n"))
    val logs = File(file.path.removeSuffix(".jsonl"), "local")
    for (log in erased.logs) File(logs, "$log.log").delete()
    erased.times
}

/** [said] is all that goes. */
class EraseQuestion internal constructor(internal val said: List<Spoken>, val answer: CompletableDeferred<Boolean>)

/** Asks the user before anything of the chat is deleted, which cannot be undone. */
class EraseQuestions {
    private val question = MutableStateFlow<EraseQuestion?>(null)
    val asked: StateFlow<EraseQuestion?> = question
    private val asking = Mutex()

    /** Null when the user did not answer in time. */
    internal suspend fun ask(said: List<Spoken>): Boolean? = asking.withLock {
        val answer = CompletableDeferred<Boolean>()
        question.value = EraseQuestion(said, answer)
        try {
            withTimeoutOrNull(QUESTION_MS) { answer.await() }
        } finally {
            question.value = null
        }
    }
}

internal fun eraseTool(app: App): Tool = phoneTool(
    ERASE_TOOL,
    "Ask the user to delete parts of this chat for good, when they want something gone and not only forgotten. Find every place first with chat_search, also under other words, " +
        "and give the ids in brackets. Each goes with its whole question and answer. The app shows the user what goes and deletes only if they press the button; this call waits for that. " +
        "Delete notes about it with forget as well.",
    {
        putJsonObject("ids") {
            put("type", "array")
            put("description", "From chat_search, at most $MOST_AT_ONCE")
            putJsonObject("items") { put("type", "string") }
        }
    },
    listOf("ids"), only = COMPANION,
) { arguments ->
    withContext(Dispatchers.Main) {
        val ids = arguments.array("ids").mapNotNull { it.string()?.trim('[', ']', ' ') }.toSet()
        require(ids.size in 1..MOST_AT_ONCE) { "Give 1 to $MOST_AT_ONCE ids" }
        val chat = requireNotNull(app.settings.companion) { "There is no chat yet" }
        val said = withContext(Dispatchers.IO) { saidAround(chatFiles(app.environment.sessions, chat), ids) }
        val unknown = ids - said.mapNotNull { it.id }.toSet()
        require(unknown.isEmpty()) { "No message ${unknown.joinToString()}; take the ids from chat_search" }
        val away = !app.agent.visible
        if (away) KeepAliveService.alert(app, say("erase.waiting_title"), say("skills.waiting_why"))
        val yes = try {
            app.erasing.ask(said)
        } finally {
            if (away) KeepAliveService.clearAlert(app)
        }
        if (yes != true) return@withContext ToolResult("The user did not ${if (yes == null) "answer" else "approve"}; nothing was deleted. Do not ask again unless they bring it up.", isError = true)
        app.agent.eraseFromChat(ids)
        ToolResult("The user agreed. The app deletes it, together with this request and your answer to it, as soon as you are done. End now with a few words that do not say what it was.")
    }
}
