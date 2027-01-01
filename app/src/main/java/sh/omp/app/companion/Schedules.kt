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
    /** Off keeps the item and everything the user changed in it; it never runs. */
    val enabled: Boolean = true,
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
    if (!schedule.enabled) return null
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

/**
 * [old] with the given fields changed. Days and a date exclude each other. Whether it is on stays as it was,
 * so that changing something never turns it on.
 */
internal fun changed(
    old: Schedule,
    now: Instant,
    name: String? = null,
    what: String? = null,
    time: LocalTime? = null,
    days: Set<DayOfWeek>? = null,
    date: LocalDate? = null,
    zone: ZoneId = old.zone,
): Schedule {
    val next = old.copy(
        name = name ?: old.name,
        what = what ?: old.what,
        time = time ?: old.time,
        days = if (date != null) emptySet() else days ?: old.days,
        date = date ?: if (days != null) null else old.date,
        zone = if (time != null || date != null) zone else old.zone,
    )
    // A new time for a single run whose day is over means the next such time.
    val over = date == null && (time != null || days != null) && next.days.isEmpty() &&
        next.date != null && ZonedDateTime.of(next.date, next.time, next.zone).toInstant() <= now
    return if (over) next.copy(date = null) else next
}

/** How the last run of a schedule or watch ended. */
internal enum class Outcome { Told, Nothing, Failed }

internal data class LastRun(val at: Instant, val outcome: Outcome)

private const val MAX_RESULTS = 100
/** How long a run that failed or had no network waits before it is tried again. */
private val SOONEST_RETRY: Duration = Duration.ofMinutes(15)
private val LATEST_RETRY: Duration = Duration.ofHours(3)

/** A due run not finished yet. It survives the process, so it can be run later and marked late. */
internal data class Pending(val schedule: Schedule, val due: Instant, val tries: Int)

internal data class Planned(val schedule: Schedule, val next: Instant)

/**
 * @property off the schedules that are turned off.
 * @property results by the id of a schedule or watch.
 */
internal data class Plan(
    val planned: List<Planned> = emptyList(),
    val pending: List<Pending> = emptyList(),
    val off: List<Schedule> = emptyList(),
    val results: Map<String, LastRun> = emptyMap(),
) {
    /** Also replaces the schedule with the same id. Throws when it is on and its time is already past. */
    fun put(s: Schedule, now: Instant): Plan {
        val rest = without(s.id)
        if (!s.enabled) return rest.copy(off = rest.off + s)
        val next = requireNotNull(nextFire(s, now)) { "The time of this schedule is already past" }
        return rest.copy(planned = rest.planned + Planned(s, next))
    }

    /** Without its runs and itself; [results] stays. */
    fun without(id: String) = copy(
        planned = planned.filterNot { it.schedule.id == id },
        pending = pending.filterNot { it.schedule.id == id },
        off = off.filterNot { it.id == id },
    )

    /** Everything of the schedule or watch [id]: itself, its runs and its last result. */
    fun only(id: String) = Plan(
        planned.filter { owns(id, it.schedule.id) }, pending.filter { owns(id, it.schedule.id) },
        off.filter { owns(id, it.id) }, results.filterKeys { it == id },
    )

    /** All but [only]. */
    fun minus(id: String) = Plan(
        planned.filterNot { owns(id, it.schedule.id) }, pending.filterNot { owns(id, it.schedule.id) },
        off.filterNot { owns(id, it.id) }, results - id,
    )

    /** With what [only] took of [id] as it was, in place of what has taken the id since. */
    fun restored(id: String, kept: Plan): Plan {
        val rest = minus(id)
        return Plan(rest.planned + kept.planned, rest.pending + kept.pending, rest.off + kept.off, rest.results + kept.results)
    }

    private fun owns(id: String, run: String) = run.substringBefore('@') == id

    /** A run of a watch counts for the watch. */
    fun recorded(run: String, result: LastRun): Plan {
        val id = run.substringBefore('@')
        val kept = (results - id).entries.toList().takeLast(MAX_RESULTS - 1).associate { it.key to it.value }
        return copy(results = kept + (id to result))
    }

    /** With the runs of the check at [slots] in [zone]; without slots it has none. */
    fun lookingAfter(slots: List<LocalTime>, zone: ZoneId, now: Instant) = daily(CARE_RUN, "Look after things", slots, zone, now)

    /** With the nightly tidying of the notes at [time] in [zone], or without it. */
    fun dreaming(time: LocalTime?, zone: ZoneId, now: Instant) = daily(DREAM_RUN, "Tidy the notes", listOfNotNull(time), zone, now)

    /** With daily runs whose ids begin with [prefix] at [slots], keeping those planned so already. */
    private fun daily(prefix: String, name: String, slots: List<LocalTime>, zone: ZoneId, now: Instant): Plan {
        val wanted = slots.mapIndexed { i, time -> Schedule("$prefix${i + 1}", name, "", time, DayOfWeek.entries.toSet(), null, zone, true) }
        val (mine, others) = planned.partition { it.schedule.id.startsWith(prefix) }
        return copy(
            planned = others + wanted.map { w -> mine.find { it.schedule == w } ?: Planned(w, nextFire(w, now)!!) },
            pending = if (slots.isEmpty()) pending.filterNot { it.schedule.id.startsWith(prefix) } else pending,
        )
    }

    /** What the user sees, in an order that does not change when one is turned off. The check and the nightly tidying have their own switches. */
    fun shown() = (planned.map { it.schedule }.filter { it.given == null && !it.id.startsWith(CARE_RUN) && !it.id.startsWith(DREAM_RUN) } + off)
        .sortedWith(compareBy({ !it.builtIn }, { it.time }, { it.id }))

    /** When to wake next, for a planned run or one not finished: at once with [retry], else the later it already is the less often. */
    fun wake(now: Instant, retry: Boolean): Instant? {
        val again = pending.minOfOrNull {
            if (retry) now else now + Duration.between(it.due, now).dividedBy(2).coerceIn(SOONEST_RETRY, LATEST_RETRY)
        }
        return listOfNotNull(planned.minOfOrNull { it.next }, again).minOrNull()
    }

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
        return copy(planned = later + again, pending = pending.filterNot { it.schedule.id in ids } + claimed)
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

    /** The last run of each schedule and watch that has run. */
    internal val results: StateFlow<Map<String, LastRun>> get() = state.results

    /** Also replaces the schedule with the same id. Throws when it is on and its time is already past. */
    fun add(s: Schedule) {
        save(state.plan.put(s, Instant.now()))
        arm()
    }

    /** Removes a schedule, or the runs and result of a watch. The returned call puts it all back as it was. */
    fun remove(id: String): () -> Unit {
        val kept = state.plan.only(id)
        save(state.plan.minus(id))
        arm()
        return {
            save(state.plan.restored(id, kept))
            // A run that was left unfinished goes off again.
            arm(retry = true)
        }
    }

    internal fun record(run: String, outcome: Outcome) = save(state.plan.recorded(run, LastRun(Instant.now(), outcome)))

    /** When the watch [id] next runs, if a run of it is planned. */
    internal fun planned(id: String): Instant? = state.plan.planned.filter { it.schedule.id.startsWith("$id@") }.minOfOrNull { it.next }

    /** Puts the changed name and text of a watch into its runs that are not done. */
    internal fun revise(watch: Watch) {
        fun Schedule.revised() = if (id.startsWith("${watch.id}@")) copy(name = watch.name, what = watch.what) else this
        val plan = state.plan
        save(plan.copy(
            planned = plan.planned.map { it.copy(schedule = it.schedule.revised()) },
            pending = plan.pending.map { it.copy(schedule = it.schedule.revised()) },
        ))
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

    /** Forgets the planned runs of a watch that is turned off. */
    internal fun drop(watch: String) {
        val plan = state.plan
        save(plan.copy(planned = plan.planned.filterNot { it.schedule.id.startsWith(watch) }, pending = plan.pending.filterNot { it.schedule.id.startsWith(watch) }))
        arm()
    }

    fun next(now: Instant): Schedule? = all.value
        .mapNotNull { s -> nextFire(s, now)?.let { s to it } }
        .minByOrNull { it.second }?.first

    /**
     * Sets the alarm for the nearest schedule; a missed one goes off at once. A run left unfinished goes off again after
     * a while, or with [retry], as at the start of the app, at once.
     */
    fun arm(retry: Boolean = false) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_FIRE), PendingIntent.FLAG_IMMUTABLE,
        )
        val now = Instant.now()
        val care = LookAfter(context).state.value
        val morning = state.plan.planned.find { it.schedule.id == Schedule.MORNING }?.schedule?.time
        val slots = if (care.on) careSlots(care.limit, morning) else emptyList()
        val night = DreamStore(context).state.value.let { if (it.on) it.time else null }
        save(state.plan.lookingAfter(slots, ZoneId.systemDefault(), now).dreaming(night, ZoneId.systemDefault(), now))
        val at = state.plan.wake(now, retry)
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
        state.results.value = plan.results
        writeAtomic(file, encodePlan(plan).toString())
    }

    private class State(var plan: Plan) {
        val all = MutableStateFlow(plan.shown())
        val results = MutableStateFlow(plan.results)
    }

    private companion object {
        const val MAX_GIVEN = 20
        var shared: State? = null

        fun read(file: File): Plan = readObject(file)?.let(::decodePlan) ?: Plan()
    }
}

internal fun decodePlan(root: JsonObject) = Plan(
    root.getValue("planned").jsonArray.map {
        val o = it.jsonObject
        Planned(decodeSchedule(o), Instant.ofEpochMilli(o.getValue("next").jsonPrimitive.long))
    },
    root.getValue("pending").jsonArray.map {
        val o = it.jsonObject
        Pending(decodeSchedule(o), Instant.ofEpochMilli(o.getValue("due").jsonPrimitive.long), o.getValue("tries").jsonPrimitive.int)
    },
    // Files written before these existed lack them.
    root["off"]?.jsonArray?.map { decodeSchedule(it.jsonObject).copy(enabled = false) }.orEmpty(),
    root["results"]?.jsonObject?.mapValues { (_, value) ->
        val o = value.jsonObject
        LastRun(Instant.ofEpochMilli(o.getValue("at").jsonPrimitive.long), Outcome.valueOf(o.string("outcome")))
    }.orEmpty(),
)

internal fun encodePlan(plan: Plan) = buildJsonObject {
    putJsonArray("planned") {
        for (p in plan.planned) add(JsonObject(fields(p.schedule) + ("next" to JsonPrimitive(p.next.toEpochMilli()))))
    }
    putJsonArray("pending") {
        for (p in plan.pending) {
            add(JsonObject(fields(p.schedule) + ("due" to JsonPrimitive(p.due.toEpochMilli())) + ("tries" to JsonPrimitive(p.tries))))
        }
    }
    putJsonArray("off") { for (s in plan.off) add(fields(s)) }
    put("results", JsonObject(plan.results.mapValues { (_, run) ->
        buildJsonObject { put("at", run.at.toEpochMilli()); put("outcome", run.outcome.name) }
    }))
}

private fun fields(s: Schedule) = buildJsonObject {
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

private fun decodeSchedule(o: JsonObject) = Schedule(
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

/** A run later than this is told as late. Android may hold an alarm back for some minutes while the phone sleeps. */
private val ON_TIME: Duration = Duration.ofMinutes(10)

internal fun lateness(due: Instant, now: Instant): Duration? = Duration.between(due, now).takeIf { it > ON_TIME }
