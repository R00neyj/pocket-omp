package sh.omp.app.acp

import sh.omp.app.i18n.say
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.JsonObject
import sh.omp.app.companion.AppContext
import sh.omp.app.companion.News

data class Diff(val path: String, val old: String?, val new: String)

sealed interface Entry {
    /** [at] is known for messages sent with the time, which only the assistant's are. */
    data class User(val text: String, val images: Int = 0, val at: Long? = null) : Entry
    data class Card(val news: News) : Entry
    data class Agent(val text: String, val messageId: String?) : Entry
    data class Thought(val text: String, val messageId: String?) : Entry
    data class Notice(val text: String, val error: Boolean = false) : Entry
    /** The link to this conversation that `/collab` made. Whoever has it sees the conversation; unless [readOnly], drives it too. */
    data class Share(val link: String, val readOnly: Boolean) : Entry
    data class Compacted(val before: Int?) : Entry
    data class Tool(
        val id: String,
        val title: String,
        val kind: String,
        val status: String,
        val output: String = "",
        val diffs: List<Diff> = emptyList(),
        val path: String? = null,
        /** What the agent says it is doing, in its own words. */
        val intent: String? = null,
        /** Unknown for steps replayed from history. */
        val startedAt: Long? = null,
        val endedAt: Long? = null,
        /** For a call to a connected service: its id, and which of its tools. */
        val service: String? = null,
        val action: String? = null,
    ) : Entry {
        val running get() = status == "pending" || status == "in_progress"
    }
}

/** A subagent at work for this conversation, as the extension in assets/omp/mobile.ts reports it. */
data class SubAgent(
    val id: String, val kind: String, val model: String?, val effort: String?, val percent: Double?, val running: Boolean, val startedAt: Long, val steps: List<Step>,
) {
    data class Step(val tool: String, val about: String)
}

data class Chore(val key: String, val args: List<Pair<String, Any>> = emptyList())
data class PlanStep(val text: String, val status: String)
data class Choice(val value: String, val name: String, val description: String?)
data class ConfigOption(val id: String, val name: String, val category: String?, val current: String, val choices: List<Choice>) {
    val currentName get() = choices.firstOrNull { it.value == current }?.name ?: current
}
data class Command(val name: String, val description: String, val hint: String?)
data class Usage(val used: Int, val size: Int, val cost: Double?)

private const val STEPS_KEPT = 50

/** What the session looks like after the ACP `session/update` notifications seen so far. Main thread only. */
class Transcript {
    val entries = mutableStateListOf<Entry>()
    var plan by mutableStateOf(emptyList<PlanStep>())
        private set
    var options by mutableStateOf(emptyList<ConfigOption>())
    var commands by mutableStateOf(emptyList<Command>())
        private set
    var usage by mutableStateOf<Usage?>(null)
        private set
    var title by mutableStateOf<String?>(null)
    /** False while history is replayed, whose steps carry no times. */
    var live = true

    /** Null while unknown or switched off. */
    var compaction by mutableStateOf<Compaction?>(null)
    /** How often the older part has been replaced by a summary. */
    var compactions by mutableStateOf(0)
    /** Those of the current turn, in the order they began. */
    val agents = mutableStateListOf<SubAgent>()

    fun agent(report: JsonObject, now: Long = System.currentTimeMillis()) {
        val id = report.string("id") ?: return
        val at = agents.indexOfFirst { it.id == id }
        val old = agents.getOrNull(at)
        val step = report.string("tool")?.let { SubAgent.Step(it, report.string("step").orEmpty()) }
        val next = SubAgent(
            id, report.string("name") ?: old?.kind.orEmpty(), report.string("model") ?: old?.model, report.string("effort") ?: old?.effort,
            report.double("percent") ?: old?.percent, report.string("state") != "done", old?.startedAt ?: now,
            (old?.steps.orEmpty() + listOfNotNull(step)).takeLast(STEPS_KEPT),
        )
        if (at >= 0) agents[at] = next else agents += next
    }

    /**
     * What the app's extension says ACP does not: the results of its commands, and what guests of a shared
     * conversation did. [busy] when the app's own turn runs, which shows the latter itself.
     */
    fun report(report: JsonObject, busy: Boolean) {
        report.obj("share")?.let { share -> share.string("link")?.let { entries += Entry.Share(it, share.bool("readOnly") == true) } }
        report.obj("notice")?.let { notice ->
            val text = notice.string("key")?.let { say("collab.$it", "reason" to notice.string("text").orEmpty()) } ?: notice.string("text")
            if (text != null) entries += Entry.Notice(text)
        }
        report.string("aside")?.let { entries += Entry.Agent(it, null) }
        val guest = report.obj("guest") ?: return
        if (busy) return
        for (asked in guest.objects("asked")) {
            entries += Entry.User(say("collab.guest_said", "name" to asked.string("from").orEmpty(), "text" to asked.string("text").orEmpty()))
        }
        guest.string("reply")?.takeIf { it.isNotEmpty() }?.let { entries += Entry.Agent(it, null) }
    }

    /** What omp itself is busy with between steps: a string key with its arguments. */
    var chore by mutableStateOf<Chore?>(null)

    /** ACP reports usage only when a turn ends; this fills in a conversation that was just opened. */
    fun measured(used: Int, size: Int) {
        if (size > 0) usage = Usage(used, size, usage?.cost)
    }

    fun clear() {
        entries.clear()
        plan = emptyList()
        options = emptyList()
        commands = emptyList()
        usage = null
        title = null
    }

    fun apply(update: JsonObject) {
        when (update.string("sessionUpdate")) {
            "agent_message_chunk" -> append(update) { text, id -> Entry.Agent(text, id) }
            "agent_thought_chunk" -> append(update) { text, id -> Entry.Thought(text, id) }
            "user_message_chunk" -> userChunk(update)
            "tool_call", "tool_call_update" -> tool(update)
            "plan" -> plan = update.objects("entries").map { PlanStep(it.string("content").orEmpty(), it.string("status").orEmpty()) }
            "config_option_update" -> options = parseOptions(update)
            "current_mode_update" -> update.string("currentModeId")?.let { mode ->
                options = options.map { if (it.id == "mode") it.copy(current = mode) else it }
            }
            "available_commands_update" -> commands = update.objects("availableCommands").map {
                Command(it.string("name").orEmpty(), it.string("description").orEmpty(), it.obj("input")?.string("hint"))
            }
            "usage_update" -> usage = Usage(update.int("used") ?: 0, update.int("size") ?: 0, update.obj("cost")?.double("amount"))
            "session_info_update" -> update.string("title")?.let { title = it }
        }
    }

    /** Settles calls the agent will not report on again. */
    fun finishTurn() {
        for (i in entries.indices) {
            val entry = entries[i]
            if (entry is Entry.Tool && entry.running) entries[i] = entry.copy(status = "cancelled")
        }
    }

    private inline fun append(update: JsonObject, make: (String, String?) -> Entry) {
        val text = contentText(update.obj("content"))
        if (text.isEmpty()) return
        val id = update.string("messageId")
        val fresh = make(text, id)
        val last = entries.lastOrNull()
        when {
            fresh is Entry.Agent && last is Entry.Agent && last.messageId == id ->
                entries[entries.lastIndex] = last.copy(text = last.text + text)
            fresh is Entry.Thought && last is Entry.Thought && last.messageId == id ->
                entries[entries.lastIndex] = last.copy(text = last.text + text)
            else -> entries += fresh
        }
    }

    private fun userChunk(update: JsonObject) {
        val content = update.obj("content") ?: return
        val last = entries.lastOrNull() as? Entry.User
        if (content.string("type") == "image") {
            if (last != null) entries[entries.lastIndex] = last.copy(images = last.images + 1)
            else entries += Entry.User("", 1)
            return
        }
        val sent = AppContext.split(contentText(content))
        val text = sent.text
        // The app already shows what it sent; only replayed history adds messages.
        if (text.isNotEmpty() && last?.text != text) entries += Entry.User(text, at = sent.at)
    }

    private fun tool(update: JsonObject) {
        val id = update.string("toolCallId") ?: return
        val at = entries.indexOfLast { it is Entry.Tool && it.id == id }
        val old = if (at >= 0) entries[at] as Entry.Tool else Entry.Tool(id, "", "other", "pending")
        val title = update.string("title") ?: old.title
        val content = update.objects("content")
        val output = content.filter { it.string("type") == "content" }
            .map { contentText(it.obj("content")).trimEnd() }
            // omp repeats the command as the first block and the output once trimmed, once not.
            .filter { it.isNotEmpty() && it != title.trimEnd() }
            .distinct().joinToString("\n")
        val diffs = content.filter { it.string("type") == "diff" }
            .map { Diff(it.string("path").orEmpty(), it.string("oldText"), it.string("newText").orEmpty()) }
        val input = update.obj("rawInput")?.takeIf { "service_" in title }
        val next = old.copy(
            title = title,
            service = input?.string("service") ?: old.service,
            action = input?.string("tool") ?: old.action,
            kind = update.string("kind") ?: old.kind,
            status = update.string("status") ?: old.status,
            output = output.takeLast(MAX_OUTPUT).ifEmpty { old.output },
            diffs = diffs.ifEmpty { old.diffs },
            intent = update.obj("_meta")?.string("intent") ?: old.intent,
            path = update.objects("locations").firstOrNull()?.string("path") ?: old.path,
        )
        val now = if (live) System.currentTimeMillis() else null
        val timed = next.copy(startedAt = next.startedAt ?: now.takeIf { at < 0 }, endedAt = next.endedAt ?: now.takeIf { !next.running })
        if (at >= 0) entries[at] = timed else entries += timed
    }

    companion object {
        private const val MAX_OUTPUT = 20_000

        fun parseOptions(result: JsonObject): List<ConfigOption> = result.objects("configOptions")
            .filter { it.string("type") == "select" }
            .map { option ->
                ConfigOption(
                    id = option.string("id").orEmpty(),
                    name = option.string("name").orEmpty(),
                    category = option.string("category"),
                    current = option.string("currentValue").orEmpty(),
                    // ACP allows choices to be flat or grouped.
                    choices = option.objects("options").flatMap { if ("options" in it) it.objects("options") else listOf(it) }
                        .map { Choice(it.string("value").orEmpty(), it.string("name").orEmpty(), it.string("description")) },
                )
            }

        private fun contentText(content: JsonObject?): String = when (content?.string("type")) {
            "text" -> content.string("text").orEmpty()
            "resource_link" -> content.string("uri").orEmpty()
            "image" -> say("conversation.image")
            else -> ""
        }
    }
}
