package sh.omp.app.acp

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Tokens and what they would cost at API prices. */
data class Spent(val tokens: Long = 0, val cost: Double = 0.0) {
    operator fun plus(other: Spent) = Spent(tokens + other.tokens, cost + other.cost)
    val none get() = tokens == 0L && cost == 0.0
}

/** One conversation, with what its subagents spent, over the last 7 and 30 days, today among them. [days] has the month by epoch day. */
data class SessionUsage(
    val id: String, val cwd: String, val title: String?, val lastAt: Long, val week: Spent, val month: Spent, val days: Map<Long, Spent> = emptyMap(),
)

private fun isFolder(file: File) = Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)

/** The session files under [folder], following no link: two links back into a folder would never end. */
private fun sessionFiles(folder: File): List<File> {
    val found = ArrayList<File>()
    Files.walkFileTree(folder.toPath(), object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            if (attrs.isRegularFile && file.toString().endsWith(".jsonl")) found += file.toFile()
            return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
    })
    return found.sorted()
}

/** The assistant's conversation goes by the assistant's name, any other by its title or the one omp [listed]. */
internal fun sessionName(session: SessionUsage, assistantHome: String, assistant: String, listed: String?, untitled: String): String =
    if (session.cwd == assistantHome) assistant else session.title ?: listed?.takeIf { it.isNotBlank() } ?: untitled

/**
 * Sums omp's session files: `<folder>/<time>_<id>.jsonl`, and the files of its subagents under the folder of the same
 * name. Read line by line, as they grow to tens of megabytes. [check] is called per line so a caller can cancel.
 */
internal fun readUsage(sessions: File, now: Long, zone: ZoneId = ZoneId.systemDefault(), check: () -> Unit = {}): List<SessionUsage> {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun startOf(daysAgo: Long) = today.minusDays(daysAgo).atStartOfDay(zone).toInstant().toEpochMilli()
    val weekFrom = startOf(6)
    val monthFrom = startOf(29)
    // A forked conversation starts as a copy of its parent's lines.
    val seen = HashSet<String>()
    return sessions.listFiles().orEmpty().filter(::isFolder).sorted().flatMap { folder ->
        folder.listFiles().orEmpty().groupBy { it.name.removeSuffix(".jsonl") }.toSortedMap().mapNotNull { (name, members) ->
            val own = members.firstOrNull { it.name.endsWith(".jsonl") && Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
            val children = members.filter(::isFolder).flatMap(::sessionFiles)
            // A file not written to since then holds nothing recent. The parent is still read, for its name and folder.
            val recent = (listOfNotNull(own) + children).filter { it.lastModified() >= monthFrom }
            if (recent.isEmpty()) return@mapNotNull null
            val tally = SessionTally(weekFrom, monthFrom, zone, seen)
            for (file in listOfNotNull(own) + recent.filter { it != own }) tally.read(file, file == own, check)
            if (tally.month.none) null
            else SessionUsage(name.substringAfterLast('_'), tally.cwd ?: folder.name, tally.title, tally.lastAt, tally.week, tally.month, tally.days)
        }
    }
}

internal class SessionTally(private val weekFrom: Long, private val monthFrom: Long, private val zone: ZoneId, private val seen: HashSet<String>) {
    val days = HashMap<Long, Spent>()
    var cwd: String? = null
        private set
    var title: String? = null
        private set
    private var headerTitle = false
    var lastAt = 0L
        private set
    var week = Spent()
        private set
    var month = Spent()
        private set

    fun read(file: File, own: Boolean, check: () -> Unit) {
        try {
            file.bufferedReader().useLines { lines -> lines.forEach { check(); add(it, own) } }
        } catch (_: IOException) {
            // Deleted or unreadable while being counted: what was read stays.
        }
    }

    /** [own] is false for a subagent's file, whose name and folder are not the conversation's. */
    fun add(line: String, own: Boolean = true) {
        // Parsing only the lines that can matter: tool results make the others large.
        if ("\"usage\":" !in line && "\"type\":\"title" !in line && "\"type\":\"session\"" !in line) return
        val entry = try {
            Json.parseToJsonElement(line) as? JsonObject ?: return
        } catch (_: kotlinx.serialization.SerializationException) {
            return
        }
        when (entry.string("type")) {
            "title", "title_change" -> if (own) entry.string("title")?.takeIf { it.isNotBlank() }?.let {
                title = it
                headerTitle = false
            }
            "session" -> {
                if (own || cwd == null) entry.string("cwd")?.let { cwd = it }
                if (own && title == null) entry.string("title")?.takeIf { it.isNotBlank() }?.let {
                    title = it
                    headerTitle = true
                }
            }
            "model_usage" -> count(entry, entry.obj("usage"))
            "message" -> entry.obj("message")?.takeIf { it.string("role") == "assistant" }?.let { count(entry, it.obj("usage")) }
        }
    }

    private fun count(entry: JsonObject, usage: JsonObject?) {
        if (usage == null) return
        val stamp = entry.string("timestamp") ?: return
        val at = try {
            Instant.parse(stamp).toEpochMilli()
        } catch (_: DateTimeParseException) {
            return
        }
        if (at < monthFrom) return
        val id = entry.string("id")
        if (id != null && !seen.add("$id@$stamp")) return
        fun number(name: String) = usage.double(name)?.toLong() ?: 0L
        val tokens = usage.double("totalTokens")?.toLong()
            ?: (number("input") + number("output") + number("cacheRead") + number("cacheWrite"))
        val spent = Spent(tokens, usage.obj("cost")?.double("total") ?: 0.0)
        month += spent
        days.merge(Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toEpochDay(), spent, Spent::plus)
        if (at >= weekFrom) week += spent
        if (at > lastAt) lastAt = at
    }
}

/** One limit of an account. [left] is the share still to use, 0 to 1; null when omp only gives an amount. */
data class Limit(val label: String, val window: String?, val left: Double?, val remaining: Double?, val used: Double?, val unit: String, val resetsAt: Long?)

data class AccountLimits(val provider: String, val account: String?, val limits: List<Limit>)

/** The reply of omp's `_omp/usage`, a list of its `UsageReport`s. */
internal fun parseLimits(reply: JsonObject): List<AccountLimits> = reply.objects("reports").mapNotNull { report ->
    val provider = report.string("provider") ?: return@mapNotNull null
    val metadata = report.obj("metadata")
    val limits = report.objects("limits").mapNotNull limit@{ limit ->
        val label = limit.string("label") ?: limit.string("id") ?: return@limit null
        val amount = limit.obj("amount")
        val unit = amount?.string("unit") ?: "unknown"
        val used = amount?.double("used")
        val remaining = amount?.double("remaining")
        val whole = amount?.double("limit")?.takeIf { it > 0 }
        val left = amount?.double("remainingFraction")
            ?: amount?.double("usedFraction")?.let { 1 - it }
            ?: whole?.let { total -> remaining?.let { it / total } ?: used?.let { 1 - it / total } }
            ?: used?.takeIf { unit == "percent" }?.let { 1 - it / 100 }
        val window = limit.obj("window")
        Limit(
            label, window?.string("label")?.takeIf { !label.contains(it, ignoreCase = true) },
            left?.coerceIn(0.0, 1.0), remaining, used, unit, window?.double("resetsAt")?.toLong(),
        )
    }
    val account = metadata?.string("email") ?: metadata?.string("accountId")
        ?: report.objects("limits").firstNotNullOfOrNull { it.obj("scope")?.string("accountId") } ?: metadata?.string("projectId")
    AccountLimits(provider, account?.takeIf { it.isNotBlank() }, limits)
}
