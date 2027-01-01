package sh.omp.app.companion

import android.content.Context
import android.service.notification.NotificationListenerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import sh.omp.app.hideSecrets
import sh.omp.app.screen.BlockedApps
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** What became of a notice. [Read] does not tell whether it was answered. */
enum class Seen { Unread, Read, Answered }

data class Notice(val app: String, val appName: String, val title: String, val text: String, val at: Instant, val seen: Seen = Seen.Unread)

/** How a notice's state is written for the agent. */
internal val Seen.word get() = name.lowercase()

/**
 * What the briefing is told: answered conversations are done with. The time tells a message from before the user said they
 * answered from one that came after. Of a long conversation the end stays, which is new.
 */
internal fun briefLines(notices: List<Notice>, zone: ZoneId = ZoneId.systemDefault()): List<String> =
    notices.filter { it.seen != Seen.Answered }.map { "${NOTICE_TIME.format(it.at.atZone(zone))} ${it.appName} [${it.seen.word}] · ${it.title}: ${it.text.takeLast(NOTICE_TEXT)}" }

private val NOTICE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
/** The briefing cuts each line at its end. */
private const val NOTICE_TEXT = 200

/** Opened, or taken back by its own app. Swiping it away says nothing about having read it. */
private fun meansRead(reason: Int) = reason == NotificationListenerService.REASON_CLICK ||
    reason == NotificationListenerService.REASON_APP_CANCEL || reason == NotificationListenerService.REASON_APP_CANCEL_ALL

/** What a status bar notification carries, as far as deciding about it and storing it needs. */
data class Posted(
    val key: String,
    val app: String,
    val appName: String,
    val title: String,
    val text: String,
    val bigText: String = "",
    /** Lines of a conversation, oldest first, as "sender: text". */
    val messages: List<String> = emptyList(),
    val ongoing: Boolean = false,
    val groupSummary: Boolean = false,
    val progress: Boolean = false,
    /** The app keeps it off the lock screen altogether. */
    val secret: Boolean = false,
    /** The last of [messages] is the user's own. */
    val answered: Boolean = false,
    val at: Instant,
) {
    val body: String get() = if (messages.isNotEmpty()) messages.joinToString("\n") else bigText.ifBlank { text }
}

internal const val MAX_NOTICES = 500
internal val NOTICE_AGE: Duration = Duration.ofDays(7)
private const val MAX_TITLE = 200
private const val MAX_TEXT = 1000

/** Raise when [hideSecrets] learns new shapes: files written under an older number are hidden again when loaded. */
private const val HIDING_VERSION = 1
/** A burst of notifications is written once, this long after its first. */
private const val WRITE_DELAY_MS = 2000L

private val CODE_WORDS = Regex(
    "인증|확인\\s*(번호|코드)|보안\\s*(번호|코드)|승인\\s*번호|일회용\\s*(비밀번호|암호)|OTP|" +
        "one[- ]?time|passcode|password|(verification|verify|security|auth(entication)?|login|log-in|sign[- ]?in|confirmation)\\s*(code|number|pin)|" +
        "is your (\\S+ ){0,3}code|your (\\S+ ){0,3}code (is|:)",
    RegexOption.IGNORE_CASE,
)

// Lookarounds rather than \b: a Hangul letter counts as a word character, so "번호123456" has no boundary.
private val CODE = Regex(
    "(?<![\\d,.-])(\\d{4,8}|\\d{3}[- ]\\d{3})(?![\\d,.-]?\\d|\\s*원)|" +
        "(?<![A-Za-z0-9])(?=[A-Z]*\\d)(?=\\d*[A-Z])[A-Z0-9]{6,8}(?![A-Za-z0-9])",
)

/** Google and Facebook send codes that need no words around them. */
private val PREFIXED_CODE = Regex("(?<![A-Za-z0-9])(G|FB)-\\d{4,8}(?!\\d)")

/** What Android puts in place of content it keeps from apps like this one. */
private val REDACTED = Regex("sensitive notification content hidden|민감한 (알림 )?(콘텐츠|내용).{0,6}숨", RegexOption.IGNORE_CASE)

internal fun looksLikeOneTimeCode(text: String): Boolean =
    PREFIXED_CODE.containsMatchIn(text) || (CODE_WORDS.containsMatchIn(text) && CODE.containsMatchIn(text))

/** Whether [posted] may be stored at all. [chosen] are the apps the user picked, [self] is this app. */
internal fun keeps(posted: Posted, chosen: Set<String>, self: String): Boolean {
    if (posted.app == self || !BlockedApps.mayReadNotices(posted.app) || posted.app !in chosen) return false
    if (posted.ongoing || posted.groupSummary || posted.progress || posted.secret) return false
    val all = "${posted.title}\n${posted.body}"
    return posted.body.isNotBlank() && !REDACTED.containsMatchIn(all) && !looksLikeOneTimeCode(all)
}

internal class Stored(val key: String, val notice: Notice)

/**
 * [list] with [next] added. An earlier entry of the same notification is replaced when the new text still
 * holds its last line: a repost, or a conversation that grew. Old and excess entries fall off.
 */
internal fun merged(list: List<Stored>, next: Stored, now: Instant): List<Stored> {
    val out = ArrayList<Stored>(list.size + 1)
    list.filterTo(out) {
        it.key != next.key || it.notice.title != next.notice.title ||
            it.notice.text.substringAfterLast('\n') !in next.notice.text.split('\n')
    }
    out.add(next)
    return pruned(out, now)
}

/** The lines of [text] after the last line of [before], or all of them when that line is gone. */
internal fun added(before: String, text: String): String {
    val lines = text.split('\n')
    val known = lines.lastIndexOf(before.substringAfterLast('\n'))
    return lines.drop(known + 1).joinToString("\n")
}

internal fun pruned(list: List<Stored>, now: Instant): List<Stored> {
    val oldest = now - NOTICE_AGE
    val fresh = list.filter { it.notice.at >= oldest }
    return if (fresh.size > MAX_NOTICES) fresh.sortedBy { it.notice.at }.takeLast(MAX_NOTICES) else fresh
}

/** Writes through a temporary file, so that a reader sees the old or the new content and never a half. */
internal fun File.replaceWith(content: String) {
    parentFile?.mkdirs()
    val temporary = File(parentFile, "$name.tmp")
    temporary.writeText(content)
    Files.move(temporary.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

/** The stored JSON object, or null when there is none or it cannot be read. */
internal fun File.readJson(): JsonObject? = try {
    if (isFile) Json.parseToJsonElement(readText()) as? JsonObject else null
} catch (_: IOException) {
    null
} catch (_: SerializationException) {
    null
}

internal fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonElement?.objects(): List<JsonObject> = (this as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

/**
 * The notices of the apps the user chose, kept for 7 days. Nothing is chosen at first. Safe to call from any
 * thread; the file is read and written on [writer], in order, or read by the first caller if that comes sooner.
 * [later] runs a write that may wait, on [writer] as well.
 */
class NoticeStore internal constructor(
    private val file: File,
    private val self: String,
    private val now: () -> Instant,
    private val writer: Executor,
    private val later: (Runnable) -> Unit = writer::execute,
) {
    constructor(context: Context) : this(context, Executors.newSingleThreadScheduledExecutor())

    private constructor(context: Context, writer: ScheduledExecutorService) : this(
        File(context.filesDir, "companion/notices.json"), context.packageName, Instant::now, writer,
        { writer.schedule(it, WRITE_DELAY_MS, TimeUnit.MILLISECONDS) },
    )

    private val chosen = MutableStateFlow<Set<String>>(emptySet())
    val apps: StateFlow<Set<String>>
        get() {
            load()
            return chosen
        }
    private var entries: List<Stored> = emptyList()
    @Volatile
    private var loaded = false
    /** There are changes the file does not have yet. */
    private var dirty = false
    /** A write given to [later] has not run yet. */
    private var waiting = false

    init {
        // Ahead of the first use, so that starting the app does not wait for the file.
        writer.execute(::load)
    }

    private fun load() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            read()
            loaded = true
        }
    }

    private fun read() {
        val root = file.readJson() ?: return
        chosen.value = (root["apps"] as? JsonArray)?.mapNotNull { it.string() }?.toSet().orEmpty()
        val outdated = ((root["hiding"] as? JsonPrimitive)?.intOrNull ?: 0) < HIDING_VERSION
        fun JsonElement?.hidden() = string().orEmpty().let { if (outdated) hideSecrets(it) else it }
        val stored = root["notices"].objects()
        val read = stored.mapNotNull { o ->
            val at = o["at"].string()?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return@mapNotNull null
            Stored(
                o["key"].string() ?: return@mapNotNull null,
                Notice(
                    o["app"].string() ?: return@mapNotNull null, o["name"].string().orEmpty(), o["title"].hidden(), o["text"].hidden(), at,
                    Seen.entries.firstOrNull { it.word == o["state"].string() } ?: Seen.Unread,
                ),
            )
        }
        entries = pruned(read, now())
        // At once, since the file may still hold what is to be hidden or dropped.
        if (outdated || entries.size != stored.size) save(promptly = true)
    }

    /** Returns what is new in it, or null when it is not kept, only shown again or answered by the user. */
    @Synchronized
    fun add(posted: Posted): Notice? {
        load()
        // Hidden before anything is cut, which could leave half a key that no pattern knows.
        val title = hideSecrets(posted.title).take(MAX_TITLE)
        // Also when the reply itself is not kept, the conversation up to it is answered.
        if (posted.answered) mark({ it.key == posted.key && it.notice.title == title }, Seen.Answered)
        if (!keeps(posted, chosen.value, self)) return null
        // The newest lines of a long conversation are the ones worth keeping.
        val notice = Notice(
            posted.app, posted.appName, title, hideSecrets(posted.body).takeLast(MAX_TEXT), posted.at,
            if (posted.answered) Seen.Answered else Seen.Unread,
        )
        val before = entries.lastOrNull { it.key == posted.key && it.notice.title == notice.title }?.notice?.text
        entries = merged(entries, Stored(posted.key, notice), now())
        save()
        // A conversation is posted again whole with each message.
        val fresh = if (before == null) notice.text else added(before, notice.text)
        return if (fresh.isBlank() || posted.answered) null else notice.copy(text = fresh)
    }

    /** The notification [key] went away for [reason], one of [NotificationListenerService]'s. */
    @Synchronized
    fun removed(key: String, reason: Int) {
        load()
        if (meansRead(reason)) mark({ it.key == key && it.notice.seen == Seen.Unread }, Seen.Read)
    }

    private fun mark(which: (Stored) -> Boolean, seen: Seen) {
        var changed = false
        entries = entries.map {
            if (it.notice.seen == seen || !which(it)) return@map it
            changed = true
            Stored(it.key, it.notice.copy(seen = seen))
        }
        if (changed) save()
    }

    /** Oldest first. */
    @Synchronized
    fun recent(since: Instant): List<Notice> {
        load()
        val kept = pruned(entries, now())
        if (kept.size != entries.size) {
            entries = kept
            save()
        }
        return kept.map { it.notice }.filter { it.at >= since }.sortedBy { it.at }
    }

    /**
     * Leaving an app out also deletes what was stored of it. A money app is taken only with [warned], which
     * says the user confirmed the warning.
     */
    @Synchronized
    fun setChosen(app: String, on: Boolean, warned: Boolean = false) {
        load()
        if (on && (app == self || !BlockedApps.mayReadNotices(app) || (BlockedApps.isMoney(app) && !warned))) return
        chosen.value = if (on) chosen.value + app else chosen.value - app
        if (!on) entries = entries.filter { it.notice.app != app }
        save(promptly = true)
    }

    /** Deletes every stored notice; the chosen apps stay. */
    @Synchronized
    fun forget() {
        load()
        entries = emptyList()
        save(promptly = true)
    }

    /** With [promptly] for what the user did or deleted, which must not be lost with the process. */
    private fun save(promptly: Boolean = false) {
        dirty = true
        if (promptly) {
            writer.execute(::write)
        } else if (!waiting) {
            waiting = true
            later(
                Runnable {
                    synchronized(this) { waiting = false }
                    write()
                },
            )
        }
    }

    /** On [writer] only. */
    private fun write() {
        val apps: Set<String>
        val list: List<Stored>
        synchronized(this) {
            if (!dirty) return
            dirty = false
            apps = chosen.value
            list = entries
        }
        val json = JsonObject(
            mapOf(
                "hiding" to JsonPrimitive(HIDING_VERSION),
                "apps" to JsonArray(apps.map(::JsonPrimitive)),
                "notices" to JsonArray(
                    list.map {
                        JsonObject(
                            listOfNotNull(
                                "key" to JsonPrimitive(it.key),
                                "app" to JsonPrimitive(it.notice.app),
                                "name" to JsonPrimitive(it.notice.appName),
                                "title" to JsonPrimitive(it.notice.title),
                                "text" to JsonPrimitive(it.notice.text),
                                "at" to JsonPrimitive(it.notice.at.toString()),
                                ("state" to JsonPrimitive(it.notice.seen.word)).takeIf { _ -> it.notice.seen != Seen.Unread },
                            ).toMap(),
                        )
                    },
                ),
            ),
        )
        try {
            file.replaceWith(json.toString())
        } catch (_: IOException) {
            // A full disk; the next notice writes everything again.
        }
    }
}
