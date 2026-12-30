package sh.omp.app.companion

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import sh.omp.app.acp.bool
import sh.omp.app.acp.obj
import sh.omp.app.acp.objects
import sh.omp.app.acp.string
import sh.omp.app.connect.Connections
import sh.omp.app.hideSecrets
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

data class Section(val title: String, val lines: List<String>)

/**
 * What the connected mail and files hold that is news, for a scheduled run. The app calls the reading tools itself,
 * with arguments of its own, so no model chooses what is read. What comes back is untrusted text.
 */
class ServiceNews internal constructor(
    private val included: () -> Set<String>,
    private val call: suspend (service: String, tool: String, arguments: JsonObject) -> JsonObject,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val now: () -> Instant = Instant::now,
    private val limit: Duration = Duration.ofSeconds(15),
) {
    constructor(connections: Connections) : this(
        { connections.accounts.value.filterValues { it.briefs && !it.ended }.keys },
        { id, tool, arguments -> connections.call(connections.services.value.first { it.id == id }, tool, arguments) },
    )

    /** A request blocks its thread for longer than a briefing waits, so it runs apart and is left behind. */
    private val requests = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** A service that is switched off is not asked anything; one that fails or is slow is left out. */
    suspend fun read(since: Instant): List<Section> = coroutineScope {
        val on = included()
        listOfNotNull(
            if ("gmail" in on) async { section("Gmail") { gmail(since, it) } } else null,
            if ("drive" in on) async { section("Google Drive") { drive(since, it) } } else null,
        ).mapNotNull { it.await() }
    }

    /** What was collected before the time ran out still counts. */
    private suspend fun section(title: String, collect: suspend (MutableList<String>) -> Unit): Section? {
        val lines = ArrayList<String>()
        withTimeoutOrNull(limit.toMillis()) { collect(lines) }
        return if (lines.isEmpty()) null else Section(title, lines.take(MAX_LINES))
    }

    /** Null when the tool could not be asked or did not answer with an object. */
    private suspend fun ask(service: String, tool: String, arguments: JsonObject): JsonObject? {
        require(tool in ALLOWED.getValue(service)) { "$tool is not a tool the app calls by itself" }
        val request = requests.async {
            try {
                answer(call(service, tool, arguments))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not signed in, no such tool or no network: the briefing goes without it.
                null
            }
        }
        try {
            return request.await()
        } finally {
            request.cancel()
        }
    }

    private suspend fun gmail(since: Instant, lines: MutableList<String>) {
        // The query takes days, not times, in a time zone Google does not say; the exact time is checked here.
        val day = DAY.format(since.minus(Duration.ofDays(1)).atZone(ZoneOffset.UTC))
        val seen = HashSet<String>()
        suspend fun search(query: String, tag: (labels: List<String>) -> String?) {
            val answer = ask(
                "gmail", "search_threads",
                buildJsonObject { put("query", "$query after:$day"); put("pageSize", PAGE); put("view", "THREAD_VIEW_SUMMARY") },
            ) ?: return
            for (thread in answer.objects("threads")) {
                // Ordered by time, so the last one is the newest.
                val mail = thread.objects("messages").lastOrNull() ?: continue
                val at = time(mail["date"])
                if (at != null && at < since) continue
                val labels = (mail["labelIds"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
                val kind = tag(labels) ?: continue
                if (!seen.add(thread.string("id") ?: mail.string("id") ?: mail.toString())) continue
                line(kind, at, sender(mail), mail.string("subject"), mail.string("snippet"))?.let(lines::add)
            }
        }
        search("(from:no-reply@accounts.google.com OR subject:\"security alert\" OR subject:\"보안 알림\") -category:promotions") { "security" }
        search("in:inbox -category:promotions -category:social -category:forums") {
            when {
                // The user wrote last.
                "SENT" in it -> null
                "UNREAD" in it -> "unread"
                // Automatic mail that was read seldom waits for an answer.
                "CATEGORY_UPDATES" in it -> null
                else -> "read, no reply"
            }
        }
        val drafts = ask("gmail", "list_drafts", buildJsonObject { put("pageSize", DRAFTS); put("view", "DRAFT_VIEW_FULL") }) ?: return
        val oldest = now().minus(DRAFT_AGE)
        val unsent = drafts.objects("drafts").mapNotNull { draft ->
            val at = time(draft["date"])
            if (at != null && at < oldest) return@mapNotNull null
            val to = (draft["toRecipients"] as? kotlinx.serialization.json.JsonArray)?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.content }
            line("unsent draft", at, to?.let { "to $it" }, draft.string("subject"), draft.string("snippet"))
        }
        // Room is kept for them, or a full inbox would push them all out.
        while (lines.size > MAX_LINES - unsent.size) lines.removeAt(lines.lastIndex)
        lines.addAll(unsent)
    }

    private suspend fun drive(since: Instant, lines: MutableList<String>) {
        // No tool says who the user is, but a file of their own does.
        val me = ask(
            "drive", "search_files",
            buildJsonObject { put("query", "owner = 'me'"); put("pageSize", 1); put("excludeContentSnippets", true) },
        )?.objects("files")?.firstOrNull()?.string("owner")
        val changed = ask(
            "drive", "search_files",
            buildJsonObject {
                put("query", "modifiedTime > '$since'")
                put("orderBy", "modifiedTime desc")
                put("pageSize", PAGE)
                put("excludeContentSnippets", true)
                put("includeRichMetadata", true)
            },
        )
        // A file shared just now need not be a changed one, and the search cannot ask for the time of sharing.
        val recent = ask(
            "drive", "list_recent_files",
            buildJsonObject { put("orderBy", "recency"); put("pageSize", PAGE); put("excludeContentSnippets", true) },
        )
        val files = LinkedHashMap<String, JsonObject>()
        for (file in changed?.objects("files").orEmpty() + recent?.objects("files").orEmpty()) {
            val id = file.string("id") ?: file.string("title") ?: continue
            files[id] = JsonObject(file + files[id].orEmpty())
        }
        files.values.mapNotNull { file -> fileNews(file, since, me) }.sortedByDescending { it.first }.forEach { lines.add(it.second) }
    }

    private fun fileNews(file: JsonObject, since: Instant, me: String?): Pair<Instant, String>? {
        if (file.bool("trashed") == true) return null
        fun after(key: String) = time(file[key])?.takeIf { it >= since }
        val news = ArrayList<Pair<Instant, String>>()
        after("sharedWithMeTime")?.let { news += it to "shared with you, owner ${file.string("ownerName") ?: file.string("owner") ?: "unknown"}" }
        val editor = file.string("lastModifyingUserEmail")
        val editorName = file.string("lastModifyingUserName") ?: editor
        // Without the editor it cannot be told from the user's own change.
        if (editorName != null && (me == null || editor != me)) after("modifiedTime")?.let { news += it to "changed by $editorName" }
        // The tools do not say who commented.
        after("lastCommentedTime")?.let { news += it to "new comment" }
        val at = news.maxOfOrNull { it.first } ?: return null
        val line = line(news.joinToString(", ") { it.second }, at, null, file.string("title"), null) ?: return null
        return at to line
    }

    private fun sender(mail: JsonObject): String? {
        val address = mail.string("sender") ?: return null
        val name = mail.objects("addressDisplayNames").firstOrNull { it.string("emailAddress").equals(address, ignoreCase = true) }?.string("displayName")
        // A header such as "Name <address>" in the sender itself.
        return name?.takeIf { it.isNotBlank() } ?: address.substringBefore('<').trim().trim('"').ifEmpty { address.trim('<', '>', ' ') }
    }

    /** One line of plain text, or null when it holds a one-time code or resets a password. */
    private fun line(kind: String, at: Instant?, who: String?, title: String?, snippet: String?): String? {
        val said = listOfNotNull(who, title, snippet).map(::plain).filter { it.isNotEmpty() }
        val all = said.joinToString("\n")
        if (looksLikeOneTimeCode(all) || PASSWORD_RESET.containsMatchIn(all)) return null
        val head = "[${plain(kind)}]" + at?.let { " " + MINUTE.format(it.atZone(zone())) }.orEmpty()
        // Hidden before the cut, which could leave half a key that no pattern knows.
        return hideSecrets((listOf(head) + said).joinToString(" · ")).take(MAX_LINE)
    }

    companion object {
        /** The only tools called without a model or the user, by exact name. All of them only read. */
        internal val ALLOWED = mapOf(
            "gmail" to setOf("search_threads", "list_drafts"),
            "drive" to setOf("search_files", "list_recent_files"),
        )

        private const val MAX_LINES = 30
        private const val MAX_LINE = 300
        private const val PAGE = 50
        private const val DRAFTS = 10
        private val DRAFT_AGE: Duration = Duration.ofDays(7)
    }
}

private val DAY = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.ROOT)
private val MINUTE = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)

/** Line breaks, control and invisible direction characters, which could make one line look like several or like another. */
private val UNSEEN = Regex("[\\s\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}\\p{Zs}]+")

private val PASSWORD_RESET = Regex(
    "(reset|recover)\\S* (your |my |the )?password|password (reset|recovery)|(비밀번호|비번|암호)\\s*(재\\s*설정|초기화|찾기)",
    RegexOption.IGNORE_CASE,
)

private fun plain(text: String) = text.replace(UNSEEN, " ").trim()

/** RFC 3339 text, or an object of seconds, both of which Google's documentation shows. */
private fun time(value: Any?): Instant? = when (value) {
    is JsonPrimitive -> try {
        java.time.OffsetDateTime.parse(value.content).toInstant()
    } catch (_: DateTimeParseException) {
        null
    }
    is JsonObject -> value.string("seconds")?.toLongOrNull()?.let { runCatching { Instant.ofEpochSecond(it) }.getOrNull() }
    else -> null
}

/** The object a tool answered with: as structured content, or written out as text. */
private fun answer(result: JsonObject): JsonObject {
    if (result.bool("isError") == true) throw IOException("The tool failed")
    result.obj("structuredContent")?.let { return it }
    val text = result.objects("content").firstOrNull { it.string("type") == "text" }?.string("text") ?: throw IOException("Empty answer")
    return try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: throw IOException("The answer is not JSON")
}
