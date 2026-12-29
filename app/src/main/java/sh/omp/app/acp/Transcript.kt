package sh.omp.app.acp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.JsonObject

data class Diff(val path: String, val old: String?, val new: String)

sealed interface Entry {
    data class User(val text: String, val images: Int = 0) : Entry
    data class Agent(val text: String, val messageId: String?) : Entry
    data class Thought(val text: String, val messageId: String?) : Entry
    data class Notice(val text: String, val error: Boolean = false) : Entry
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
    ) : Entry {
        val running get() = status == "pending" || status == "in_progress"
    }
}

data class Chore(val key: String, val args: List<Pair<String, Any>> = emptyList())
data class PlanStep(val text: String, val status: String)
data class Choice(val value: String, val name: String, val description: String?)
data class ConfigOption(val id: String, val name: String, val category: String?, val current: String, val choices: List<Choice>) {
    val currentName get() = choices.firstOrNull { it.value == current }?.name ?: current
}
data class Command(val name: String, val description: String, val hint: String?)
data class Usage(val used: Int, val size: Int, val cost: Double?)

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
    /** Null while unknown or switched off. */
    var compaction by mutableStateOf<Compaction?>(null)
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
        val text = contentText(content)
        // The app already shows what it sent; only replayed history adds messages.
        if (text.isNotEmpty() && last?.text != text) entries += Entry.User(text)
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
        val next = old.copy(
            title = title,
            kind = update.string("kind") ?: old.kind,
            status = update.string("status") ?: old.status,
            output = output.takeLast(MAX_OUTPUT).ifEmpty { old.output },
            diffs = diffs.ifEmpty { old.diffs },
            intent = update.obj("_meta")?.string("intent") ?: old.intent,
            path = update.objects("locations").firstOrNull()?.string("path") ?: old.path,
        )
        if (at >= 0) entries[at] = next else entries += next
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
            "image" -> "[이미지]"
            else -> ""
        }
    }
}
