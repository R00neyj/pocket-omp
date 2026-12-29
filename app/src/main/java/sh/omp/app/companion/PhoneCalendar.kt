package sh.omp.app.companion

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The calendars synced to the phone, the user's Google calendar among them. */
class PhoneCalendar(private val context: Context) {
    /** For an all-day event, [start] and [end] are midnights of the phone's time zone and [end] is exclusive. */
    data class Event(
        val id: Long,
        val title: String,
        val start: Instant,
        val end: Instant,
        val allDay: Boolean,
        val place: String,
        val calendar: String,
    )

    val allowed: Boolean
        get() = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
            .all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Events of the visible calendars overlapping [from]..[to], recurring ones once per occurrence, earliest first. */
    suspend fun read(from: Instant, to: Instant): List<Event> = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        // All-day events are stored as UTC days, up to a day away from the local day.
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from.minusSeconds(DAY_SECONDS).toEpochMilli())
            ContentUris.appendId(it, to.plusSeconds(DAY_SECONDS).toEpochMilli())
        }.build()
        val columns = arrayOf(
            Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY,
            Instances.EVENT_LOCATION, Instances.CALENDAR_DISPLAY_NAME,
        )
        val selection = "${Instances.VISIBLE} = 1 AND (${Instances.STATUS} IS NULL OR ${Instances.STATUS} != ${Events.STATUS_CANCELED})"
        val found = ArrayList<Event>()
        context.contentResolver.query(uri, columns, selection, null, null)?.use { row ->
            while (row.moveToNext()) {
                var start = Instant.ofEpochMilli(row.getLong(2))
                var end = Instant.ofEpochMilli(row.getLong(3))
                val allDay = row.getInt(4) != 0
                if (allDay) {
                    start = localMidnight(start, zone)
                    end = localMidnight(end, zone)
                }
                if (!overlaps(start, end, from, to)) continue
                found += Event(
                    row.getLong(0), row.getString(1).orEmpty(), start, end, allDay,
                    row.getString(5).orEmpty(), row.getString(6).orEmpty(),
                )
            }
        }
        found.sortBy { it.start }
        found
    }

    /** Adds to the user's own calendar, inviting nobody, and returns the event id. */
    suspend fun add(title: String, start: Instant, end: Instant, allDay: Boolean, place: String, note: String): Long =
        withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            val values = ContentValues().apply {
                put(Events.CALENDAR_ID, checkNotNull(ownCalendar()) { "The phone has no calendar that can be written to" })
                put(Events.TITLE, title)
                put(Events.EVENT_LOCATION, place)
                put(Events.DESCRIPTION, note)
                if (allDay) {
                    val (first, after) = allDayUtc(start, end, zone)
                    put(Events.ALL_DAY, 1)
                    put(Events.DTSTART, first.toEpochMilli())
                    put(Events.DTEND, after.toEpochMilli())
                    put(Events.EVENT_TIMEZONE, "UTC")
                } else {
                    put(Events.DTSTART, start.toEpochMilli())
                    put(Events.DTEND, end.toEpochMilli())
                    put(Events.EVENT_TIMEZONE, zone.id)
                }
            }
            val added = checkNotNull(context.contentResolver.insert(Events.CONTENT_URI, values)) { "The calendar refused the event" }
            ContentUris.parseId(added)
        }

    /** The account's primary calendar, else the first visible one that can be written to. */
    private fun ownCalendar(): Long? {
        val columns = arrayOf(Calendars._ID, Calendars.IS_PRIMARY, Calendars.OWNER_ACCOUNT, Calendars.ACCOUNT_NAME)
        val selection = "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR} AND ${Calendars.VISIBLE} = 1"
        var first: Long? = null
        context.contentResolver.query(Calendars.CONTENT_URI, columns, selection, null, Calendars._ID)?.use { row ->
            while (row.moveToNext()) {
                val id = row.getLong(0)
                // Some providers leave IS_PRIMARY empty; the primary calendar is then the one the account owns by its own name.
                if (row.getInt(1) == 1 || row.getString(2) == row.getString(3)) return id
                if (first == null) first = id
            }
        }
        return first
    }

    private companion object {
        const val DAY_SECONDS = 24 * 60 * 60L
    }
}

/** The local midnight of the day that [utcMidnight] names. */
internal fun localMidnight(utcMidnight: Instant, zone: ZoneId): Instant =
    utcMidnight.atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant()

/** An event without length counts at its start. */
internal fun overlaps(start: Instant, end: Instant, from: Instant, to: Instant) = start < to && (end > from || start >= from)

/** The UTC midnights of the local days from [start] up to [end]: at least one day, a day begun counting whole. */
internal fun allDayUtc(start: Instant, end: Instant, zone: ZoneId): Pair<Instant, Instant> {
    val first = start.atZone(zone).toLocalDate()
    val until = end.atZone(zone)
    var after = if (until.toLocalTime() == LocalTime.MIDNIGHT) until.toLocalDate() else until.toLocalDate().plusDays(1)
    if (after <= first) after = first.plusDays(1)
    return first.atStartOfDay(ZoneOffset.UTC).toInstant() to after.atStartOfDay(ZoneOffset.UTC).toInstant()
}
