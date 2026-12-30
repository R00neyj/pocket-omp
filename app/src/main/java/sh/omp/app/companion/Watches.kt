package sh.omp.app.companion

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import sh.omp.app.App

/**
 * News for when something happens: a notification comes, or with [minutesBefore] an event is near.
 * No AI looks at anything until it does.
 * @property app the package whose notifications count; null for every app the user shares.
 * @property words any one of them must appear; empty for no such condition.
 */
data class Watch(
    val id: String,
    val name: String,
    val what: String,
    val app: String?,
    val appName: String?,
    val words: List<String>,
    val minutesBefore: Int?,
    /** Gone after the first time. Notifications only. */
    val once: Boolean,
    val enabled: Boolean = true,
) {
    fun hears(text: String) = words.isEmpty() || words.any { text.contains(it, ignoreCase = true) }
    fun matches(notice: Notice) = minutesBefore == null && (app == null || app == notice.app) && hears("${notice.title}\n${notice.text}")

    /** The run this sets off. Its id begins with the watch's own. */
    internal fun run(mark: Any, given: List<String>) =
        Schedule("$id@$mark", name, what, LocalTime.MIDNIGHT, emptySet(), null, ZoneId.systemDefault(), false, given)
}

/** Until when a watch stays quiet after it went off; what comes meanwhile is told together. */
internal val WATCH_PAUSE: Duration = Duration.ofMinutes(5)
/** For all watches on notifications together. An app that notifies all day must not use up the AI plan. */
internal const val WATCH_RUNS_A_DAY = 30
private val DAY: Duration = Duration.ofDays(1)
/** Longer than the time between two checks of the calendar. */
private val AHEAD: Duration = Duration.ofHours(30)
private val CHECK: Duration = Duration.ofHours(6)

/** When a watch may go off again, or null when the day's share is used up. [runs] are the earlier ones by watch. */
internal fun nextRun(id: String, runs: List<Pair<String, Instant>>, now: Instant): Instant? {
    if (runs.count { it.second > now - DAY } >= WATCH_RUNS_A_DAY) return null
    val last = runs.filter { it.first == id }.maxOfOrNull { it.second } ?: return now
    return maxOf(now, last + WATCH_PAUSE)
}

/** Which of [events] a calendar watch is still to tell, and when. [seen] are those planned before. */
internal fun nearEvents(watch: Watch, events: List<PhoneCalendar.Event>, seen: Set<String>, now: Instant): List<Triple<String, Instant, PhoneCalendar.Event>> {
    val before = Duration.ofMinutes((watch.minutesBefore ?: return emptyList()).toLong())
    return events.filter { !it.allDay && it.start > now && watch.hears("${it.title}\n${it.place}") }.mapNotNull { event ->
        val key = "${event.id}:${event.start.toEpochMilli()}"
        val due = event.start - before
        // An event entered late is told at once; one whose time has passed was told already.
        if (due > now) Triple(key, due, event) else if (key !in seen) Triple(key, now, event) else null
    }
}

/** Main thread only, except [onNotice]. */
class Watches(private val app: App) {
    private val file = companionFile(app, "watches.json")
    private val state: MutableStateFlow<List<Watch>>
    private var runs: List<Pair<String, Instant>>
    /** Events already planned, by watch. */
    private var seen: Map<String, Set<String>>
    private val scope = MainScope()
    private val main = Handler(Looper.getMainLooper())
    private var observing = false

    init {
        val root = readObject(file)
        state = MutableStateFlow(root?.get("watches")?.jsonArray?.map { decode(it.jsonObject) }.orEmpty())
        runs = root?.get("runs")?.jsonArray?.map { it.jsonObject.string("id") to Instant.ofEpochMilli(it.jsonObject.getValue("at").jsonPrimitive.long) }.orEmpty()
        seen = root?.get("seen")?.jsonObject?.mapValues { (_, keys) -> keys.jsonArray.map { it.jsonPrimitive.content }.toSet() }.orEmpty()
    }

    val all: StateFlow<List<Watch>> get() = state

    fun add(watch: Watch) {
        state.value += watch
        save()
        if (watch.minutesBefore != null) scope.launch { refresh() }
    }

    /** Changes the watch with the same id. Turned off, it loses the runs planned for it. */
    fun set(watch: Watch) {
        val old = state.value.firstOrNull { it.id == watch.id } ?: return
        state.value = state.value.map { if (it.id == watch.id) watch else it }
        save()
        if (!watch.enabled) return app.schedules.drop("${watch.id}@")
        app.schedules.revise(watch)
        if (!old.enabled && watch.minutesBefore != null) scope.launch { refresh() }
    }

    /** The returned call puts the watch back in its place, with its planned runs and last result. */
    fun remove(id: String): () -> Unit {
        val at = state.value.indexOfFirst { it.id == id }
        if (at < 0) return {}
        val watch = state.value[at]
        val told = seen[id]
        state.value = state.value.filterNot { it.id == id }
        seen = seen - id
        save()
        val runs = app.schedules.remove(id)
        return {
            state.value = state.value.putBack(at, watch) { it.id == id }
            if (told != null) seen = seen + (id to told)
            save()
            runs()
            // Events may have moved meanwhile.
            if (watch.enabled && watch.minutesBefore != null) scope.launch { refresh() }
        }
    }

    /** From any thread; notices are looked at on the main thread in the order they are given. */
    fun onNotice(notice: Notice) {
        main.post { hear(notice) }
    }

    private fun hear(notice: Notice) {
        if (!app.settings.noticeAgreed.value) return
        val now = Instant.now()
        for (watch in state.value.filter { it.enabled && it.matches(notice) }) {
            val line = "${notice.appName} · ${notice.title}: ${notice.text}"
            if (app.schedules.join("${watch.id}@", line)) continue
            val due = nextRun(watch.id, runs, now) ?: continue
            runs = runs.filter { it.second > now - DAY } + (watch.id to due)
            if (watch.once) state.value -= watch
            save()
            app.schedules.plan(listOf(Planned(watch.run(due.toEpochMilli(), listOf(line)), due)))
        }
    }

    /** Plans the runs before events anew, since events move. */
    suspend fun refresh() {
        val watches = state.value.filter { it.enabled && it.minutesBefore != null }
        if (watches.isEmpty() || !app.calendar.allowed) return
        observe()
        val now = Instant.now()
        val events = app.calendar.read(now, now + AHEAD)
        val before = seen
        for (watch in watches) {
            // Removed while the calendar was read.
            if (watch !in state.value) continue
            val near = nearEvents(watch, events, seen[watch.id].orEmpty(), now)
            app.schedules.plan(
                near.map { (key, due, event) -> Planned(watch.run(key, listOf(eventLine(event, ZoneId.systemDefault()))), due) }, replacing = "${watch.id}@",
            )
            val coming = events.filter { it.start > now }.mapTo(HashSet()) { "${it.id}:${it.start.toEpochMilli()}" }
            seen = seen + (watch.id to (seen[watch.id].orEmpty().filter { it in coming } + near.map { it.first }).toSet())
        }
        // Most checks find nothing new.
        if (seen != before) save()
        val again = PendingIntent.getBroadcast(app, 1, Intent(app, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_CHECK), PendingIntent.FLAG_IMMUTABLE)
        app.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, (now + CHECK).toEpochMilli(), again)
    }

    /** For changes while the app runs; otherwise the next check finds them. */
    private fun observe() {
        if (observing) return
        observing = true
        val check = Runnable { scope.launch { refresh() } }
        app.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                // A sync changes many rows.
                main.removeCallbacks(check)
                main.postDelayed(check, 3000)
            }
        })
    }

    private fun save() = writeAtomic(file, buildJsonObject {
        put("watches", JsonArray(state.value.map(::encode)))
        put("runs", JsonArray(runs.map { (id, at) -> buildJsonObject { put("id", id); put("at", at.toEpochMilli()) } }))
        put("seen", JsonObject(seen.mapValues { (_, keys) -> JsonArray(keys.map(::JsonPrimitive)) }))
    }.toString())

    private fun encode(w: Watch) = buildJsonObject {
        put("id", w.id)
        put("name", w.name)
        put("what", w.what)
        w.app?.let { put("app", it) }
        w.appName?.let { put("appName", it) }
        put("words", JsonArray(w.words.map(::JsonPrimitive)))
        w.minutesBefore?.let { put("minutesBefore", it) }
        put("once", w.once)
        if (!w.enabled) put("off", true)
    }

    private fun decode(o: JsonObject) = Watch(
        o.string("id"), o.string("name"), o.string("what"), o["app"]?.jsonPrimitive?.content, o["appName"]?.jsonPrimitive?.content,
        o.getValue("words").jsonArray.map { it.jsonPrimitive.content }, o["minutesBefore"]?.jsonPrimitive?.int, o.getValue("once").jsonPrimitive.boolean,
        o["off"]?.jsonPrimitive?.boolean != true,
    )
}
