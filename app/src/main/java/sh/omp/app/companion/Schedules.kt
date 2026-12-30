package sh.omp.app.companion

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.io.File
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import kotlinx.serialization.json.putJsonArray

/**
 * @property what what the user asked to be told.
 * @property days empty for a one-time schedule, which fires on [date], or at the next [time] without one.
 */
data class Schedule(
    val id: String,
    val name: String,
    val what: String,
    val time: LocalTime,
    val days: Set<DayOfWeek>,
    val date: LocalDate?,
    val zone: ZoneId,
    val builtIn: Boolean,
    /** Set for a run a [Watch] started: what set it off, as collected. Such a run is not one the user planned. */
    val given: List<String>? = null,
) {
    companion object {
        /** The built-in morning news. Absent until the user turns it on. */
        const val MORNING = "morning"
    }
}

/**
 * The first time after [now] that [schedule] is due, or null when it never is again.
 * A time the clock skips moves forward by the skipped length; a time the clock repeats fires the first time only.
 */
fun nextFire(schedule: Schedule, now: Instant): Instant? {
    fun at(date: LocalDate) = ZonedDateTime.of(date, schedule.time, schedule.zone).toInstant()
    if (schedule.days.isEmpty() && schedule.date != null) return at(schedule.date).takeIf { it > now }
    var day = now.atZone(schedule.zone).toLocalDate()
    if (schedule.date != null && schedule.date > day) day = schedule.date
    // Today may be over already, so a weekly schedule can be eight days ahead.
    for (ahead in 0L..8L) {
        val date = day.plusDays(ahead)
        if (schedule.days.isNotEmpty() && date.dayOfWeek !in schedule.days) continue
        val instant = at(date)
        if (instant > now) return instant
    }
    return null
}

/** A due run not finished yet. It survives the process, so it can be run later and marked late. */
internal data class Pending(val schedule: Schedule, val due: Instant, val tries: Int)

internal data class Planned(val schedule: Schedule, val next: Instant)

internal data class Plan(val planned: List<Planned> = emptyList(), val pending: List<Pending> = emptyList()) {
    /**
     * Moves what is due to [pending] and on to its next time. However many times were missed,
     * a schedule is pending once, for the earliest of them.
     */
    fun claim(now: Instant): Plan {
        val (due, later) = planned.partition { it.next <= now }
        if (due.isEmpty()) return this
        val again = due.mapNotNull { p ->
            if (p.schedule.days.isEmpty()) null else nextFire(p.schedule, now)?.let { Planned(p.schedule, it) }
        }
        val claimed = due.map { p -> pending.find { it.schedule.id == p.schedule.id } ?: Pending(p.schedule, p.next, 0) }
        val ids = due.mapTo(HashSet()) { it.schedule.id }
        return Plan(later + again, pending.filterNot { it.schedule.id in ids } + claimed)
    }
}

/**
 * The schedules and the one alarm for the nearest of them. Every instance shows the same list. Main thread only.
 */
class Schedules(context: Context) {
    private val context = context.applicationContext
    private val file = companionFile(context, "schedules.json")
    private val state = shared ?: State(read(file)).also { shared = it }

    val all: StateFlow<List<Schedule>> get() = state.all

    /** Also replaces the schedule with the same id. Throws when its time is already past. */
    fun add(s: Schedule) {
        val next = requireNotNull(nextFire(s, Instant.now())) { "The time of this schedule is already past" }
        val plan = state.plan
        save(Plan(plan.planned.filterNot { it.schedule.id == s.id } + Planned(s, next), plan.pending.filterNot { it.schedule.id == s.id }))
        arm()
    }

    fun remove(id: String) {
        val plan = state.plan
        save(Plan(plan.planned.filterNot { it.schedule.id == id }, plan.pending.filterNot { it.schedule.id == id }))
        arm()
    }

    /** Plans runs of watches; with [replacing], in place of the ones not yet due whose id begins so. */
    internal fun plan(runs: List<Planned>, replacing: String? = null) {
        val now = Instant.now()
        val ids = runs.mapTo(HashSet()) { it.schedule.id }
        val plan = state.plan
        save(plan.copy(planned = plan.planned.filterNot { p ->
            p.schedule.id in ids || (replacing != null && p.schedule.id.startsWith(replacing) && p.next > now)
        } + runs))
        arm()
    }

    /** Adds [line] to a run of a watch that is planned and has not begun. */
    internal fun join(watch: String, line: String): Boolean {
        val plan = state.plan
        val waiting = plan.planned.firstOrNull { it.schedule.id.startsWith(watch) } ?: return false
        val joined = waiting.copy(schedule = waiting.schedule.copy(given = (waiting.schedule.given.orEmpty() + line).takeLast(MAX_GIVEN)))
        save(plan.copy(planned = plan.planned.map { if (it == waiting) joined else it }))
        return true
    }

    /** Forgets the runs of a removed watch. */
    internal fun drop(watch: String) {
        val plan = state.plan
        save(Plan(plan.planned.filterNot { it.schedule.id.startsWith(watch) }, plan.pending.filterNot { it.schedule.id.startsWith(watch) }))
        arm()
    }

    fun next(now: Instant): Schedule? = all.value
        .mapNotNull { s -> nextFire(s, now)?.let { s to it } }
        .minByOrNull { it.second }?.first

    /**
     * Sets the alarm for the nearest schedule; a missed one goes off at once. With [retry], as at the start of the app,
     * a run left unfinished also goes off at once.
     */
    fun arm(retry: Boolean = false) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_FIRE), PendingIntent.FLAG_IMMUTABLE,
        )
        val now = Instant.now()
        val at = if (retry && state.plan.pending.isNotEmpty()) now else state.plan.planned.minOfOrNull { it.next }
        if (at == null) alarms.cancel(intent)
        else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), intent)
    }

    /** After the clock was set: times not due yet are counted again from now. */
    internal fun recount() {
        val now = Instant.now()
        save(state.plan.copy(planned = state.plan.planned.map { p ->
            if (p.next <= now || p.schedule.given != null) p else p.copy(next = nextFire(p.schedule, now) ?: p.next)
        }))
    }

    internal fun claim(now: Instant): List<Pending> {
        save(state.plan.claim(now))
        return state.plan.pending
    }

    /** Counts a try before it starts, so that a run that kills the app is not repeated forever. */
    internal fun started(run: Pending) =
        save(state.plan.copy(pending = state.plan.pending.map { if (it == run) it.copy(tries = it.tries + 1) else it }))

    /** Unless [remove] or [add] dropped or replaced it meanwhile. */
    internal fun finished(run: Pending) =
        save(state.plan.copy(pending = state.plan.pending.filterNot { it.schedule == run.schedule && it.due == run.due }))

    private fun save(plan: Plan) {
        if (plan == state.plan) return
        state.plan = plan
        state.all.value = plan.shown()
        writeAtomic(file, encode(plan).toString())
    }

    private class State(var plan: Plan) {
        val all = MutableStateFlow(plan.shown())
    }

    private companion object {
        const val MAX_GIVEN = 20
        var shared: State? = null

        fun Plan.shown() = planned.map { it.schedule }.filter { it.given == null }

        fun read(file: File): Plan {
            val root = readObject(file) ?: return Plan()
            return Plan(
                root.getValue("planned").jsonArray.map {
                    val o = it.jsonObject
                    Planned(schedule(o), Instant.ofEpochMilli(o.getValue("next").jsonPrimitive.long))
                },
                root.getValue("pending").jsonArray.map {
                    val o = it.jsonObject
                    Pending(schedule(o), Instant.ofEpochMilli(o.getValue("due").jsonPrimitive.long), o.getValue("tries").jsonPrimitive.int)
                },
            )
        }

        fun encode(plan: Plan) = buildJsonObject {
            putJsonArray("planned") {
                for (p in plan.planned) add(JsonObject(fields(p.schedule) + ("next" to JsonPrimitive(p.next.toEpochMilli()))))
            }
            putJsonArray("pending") {
                for (p in plan.pending) {
                    add(JsonObject(fields(p.schedule) + ("due" to JsonPrimitive(p.due.toEpochMilli())) + ("tries" to JsonPrimitive(p.tries))))
                }
            }
        }

        fun fields(s: Schedule) = buildJsonObject {
            put("id", s.id)
            put("name", s.name)
            put("what", s.what)
            put("time", s.time.toString())
            put("days", JsonArray(s.days.map { JsonPrimitive(it.name) }))
            s.date?.let { put("date", it.toString()) }
            put("zone", s.zone.id)
            put("builtIn", s.builtIn)
            s.given?.let { put("given", JsonArray(it.map(::JsonPrimitive))) }
        }

        fun schedule(o: JsonObject) = Schedule(
            id = o.string("id"),
            name = o.string("name"),
            what = o.string("what"),
            time = LocalTime.parse(o.string("time")),
            days = o.getValue("days").jsonArray.mapTo(LinkedHashSet()) { DayOfWeek.valueOf(it.jsonPrimitive.content) },
            date = (o["date"] as? JsonPrimitive)?.let { LocalDate.parse(it.content) },
            zone = ZoneId.of(o.string("zone")),
            builtIn = o.getValue("builtIn").jsonPrimitive.boolean,
            given = (o["given"] as? JsonArray)?.map { it.jsonPrimitive.content },
        )
    }
}

/** A run later than this is told as late. Android may hold an alarm back for some minutes while the phone sleeps. */
private val ON_TIME: Duration = Duration.ofMinutes(10)

internal fun lateness(due: Instant, now: Instant): Duration? = Duration.between(due, now).takeIf { it > ON_TIME }
