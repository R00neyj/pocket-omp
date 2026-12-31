package sh.omp.app.companion

import android.content.Context
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** The built-in check that looks after things; its planned runs have ids beginning with [CARE_RUN]. */
internal const val CARE = "care"
internal const val CARE_RUN = "$CARE@"
internal val CARE_LIMITS = 1..4

/** A model run that counts for [day], the date where the phone was then. */
internal data class CareRun(val at: Instant, val day: LocalDate)

/**
 * @property limit model runs a day at most.
 * @property checked when the data was last given to a model.
 * @property told keys of what a run was given already.
 */
internal data class Care(
    val on: Boolean = false,
    val limit: Int = 2,
    val runs: List<CareRun> = emptyList(),
    val checked: Instant? = null,
    val told: List<String> = emptyList(),
)

/** What a run reads from the phone and the services. [events] is null without the calendar, [services] when they took too long. */
internal data class Gathered(
    val events: List<PhoneCalendar.Event>?,
    val notices: List<String>,
    val todos: List<Todo>,
    val services: List<Pair<String, List<String>>>?,
    val chat: List<String> = emptyList(),
)

private const val MAX_TOLD = 500
private val AHEAD: Duration = Duration.ofHours(12)
private val FIRST: Duration = Duration.ofDays(1)
private val OLDEST: Duration = Duration.ofDays(7)

internal fun Care.mayRun(now: Instant, zone: ZoneId): Boolean {
    if (!on || quiet(now.atZone(zone).toLocalTime())) return false
    val today = now.atZone(zone).toLocalDate()
    // By both dates, so that changing the time zone gives no new share. Far future ones are from a clock set wrong.
    return runs.count { maxOf(it.day, it.at.atZone(zone).toLocalDate()) in today..today.plusDays(2) } < limit
}

internal fun Care.ran(now: Instant, zone: ZoneId): Care {
    val today = now.atZone(zone).toLocalDate()
    return copy(runs = runs.filter { it.day in today.minusDays(3)..today.plusDays(2) } + CareRun(now, today))
}

/** What in [found] is worth a run unless it was told: events ahead, due to-dos and lines of services. */
internal fun careKeys(found: Gathered, now: Instant, zone: ZoneId): List<String> {
    val today = now.atZone(zone).toLocalDate()
    return found.events.orEmpty().filter { !it.allDay && it.start > now && it.start <= now + AHEAD }.map { "event:${it.id}:${it.start.toEpochMilli()}" } +
        found.todos.filter { it.due != null && it.due <= today }.map { "todo:${it.id}:${it.due}" } +
        // Without the leading tag, so that a mail that was only read is not new.
        found.services.orEmpty().flatMap { it.second }.map { "line:${it.substringAfter("] ").hashCode()}" }
}

internal fun Care.saw(now: Instant, keys: List<String>): Care =
    copy(checked = now, told = (told - keys.toSet() + keys).takeLast(MAX_TOLD))

/** Reads only when a run is allowed, and returns what was read only when something in it is new. */
internal suspend fun Care.look(now: Instant, zone: ZoneId, read: suspend (since: Instant) -> Gathered): Gathered? {
    if (!mayRun(now, zone)) return null
    val found = read(maxOf(checked ?: (now - FIRST), now - OLDEST))
    return found.takeIf { it.notices.isNotEmpty() || careKeys(it, now, zone).any { key -> key !in told } }
}

/** Spread over the hours that are not quiet, each at least an hour from the [morning] news. */
internal fun careSlots(limit: Int, morning: LocalTime?): List<LocalTime> = (0 until limit).map { i ->
    // The waking hours are the 15 from 7:00.
    val time = LocalTime.of(7, 0).plusMinutes(15L * 60 * (2 * i + 1) / (2 * limit))
    if (morning == null || abs(ChronoUnit.MINUTES.between(morning, time)) >= 60) time
    else morning.plusHours(1).takeUnless(::quiet) ?: morning.minusHours(1)
}

/** Every instance shows the same state. Main thread only. */
class LookAfter(context: Context) {
    private val file = companionFile(context, "care.json")
    private val flow = shared ?: MutableStateFlow(readObject(file)?.let(::decodeCare) ?: Care()).also { shared = it }

    internal val state: StateFlow<Care> get() = flow

    internal fun update(change: (Care) -> Care) {
        val next = change(flow.value)
        if (next == flow.value) return
        writeAtomic(file, encodeCare(next).toString())
        flow.value = next
    }

    private companion object {
        var shared: MutableStateFlow<Care>? = null
    }
}

internal fun encodeCare(care: Care) = buildJsonObject {
    put("on", care.on)
    put("limit", care.limit)
    put("runs", JsonArray(care.runs.map { buildJsonObject { put("at", it.at.toEpochMilli()); put("day", it.day.toString()) } }))
    care.checked?.let { put("checked", it.toEpochMilli()) }
    put("told", JsonArray(care.told.map(::JsonPrimitive)))
}

internal fun decodeCare(root: JsonObject) = Care(
    on = (root["on"] as? JsonPrimitive)?.booleanOrNull == true,
    limit = ((root["limit"] as? JsonPrimitive)?.intOrNull ?: Care().limit).coerceIn(CARE_LIMITS),
    runs = root["runs"].objects().mapNotNull {
        val at = (it["at"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
        val day = it["day"].string()?.let { text -> runCatching { LocalDate.parse(text) }.getOrNull() } ?: return@mapNotNull null
        CareRun(Instant.ofEpochMilli(at), day)
    },
    checked = (root["checked"] as? JsonPrimitive)?.longOrNull?.let(Instant::ofEpochMilli),
    told = (root["told"] as? JsonArray)?.mapNotNull { it.string() }.orEmpty(),
)
