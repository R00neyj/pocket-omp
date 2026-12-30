package sh.omp.app.ui

import sh.omp.app.i18n.say
import sh.omp.app.i18n.Language
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** How changing values are written. The rules are in docs/design/foundations/data.md. */
object Format {
    fun count(value: Int): String = String.format(Locale.US, "%,d", value)

    fun tokens(value: Int): String = tokens(value.toLong())

    fun tokens(value: Long): String = when {
        value < 1_000 -> "$value"
        // Rounded first, so 999,950 does not become "1000K".
        value < 999_500 -> "${(value + 500) / 1_000}K"
        else -> String.format(Locale.US, "%.1f", value / 1_000_000.0).removeSuffix(".0") + "M"
    }

    fun cost(dollars: Double): String = when {
        dollars <= 0 -> "$0"
        dollars < 0.01 -> say("cost.under")
        dollars < 999.995 -> String.format(Locale.US, "$%.2f", dollars)
        else -> String.format(Locale.US, "$%,.0f", dollars)
    }

    /** Null when the whole is unknown. Neither empty nor full until it really is. */
    fun percent(used: Int, size: Int): Int? = when {
        size <= 0 -> null
        used <= 0 -> 0
        used >= size -> 100
        else -> Math.round(used * 100.0 / size).toInt().coerceIn(1, 99)
    }

    /** For finished steps, where a tenth of a second says something: "9.1초". */
    fun worked(millis: Long, language: Language): String =
        if (millis < 60_000) language.text("time.tenths", "value" to String.format(Locale.US, "%.1f", millis / 1000.0)) else duration(millis, language)

    fun duration(millis: Long, language: Language): String {
        val seconds = millis.coerceAtLeast(0) / 1000
        val minutes = seconds / 60
        val hours = minutes / 60
        fun unit(name: String, value: Long) = language.text("time.$name", "count" to value)
        fun pair(big: String, bigValue: Long, small: String, smallValue: Long) =
            if (smallValue == 0L) unit(big, bigValue) else unit(big, bigValue) + " " + unit(small, smallValue)
        return when {
            seconds < 60 -> unit("seconds", seconds)
            minutes < 60 -> pair("minutes", minutes, "seconds", seconds % 60)
            hours < 24 -> pair("hours", hours, "minutes", minutes % 60)
            else -> unit("days", hours / 24)
        }
    }

    /** When something happened. Empty when [iso] is not a time. */
    fun moment(iso: String, language: Language, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val then = try {
            Instant.parse(iso)
        } catch (_: DateTimeException) {
            return ""
        }
        // A clock that runs behind must not produce "minus three minutes ago".
        val passed = Duration.between(then, now).toMinutes()
        val at = then.atZone(zone)
        val today = now.atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(at.toLocalDate(), today)
        fun pattern(key: String) = try {
            DateTimeFormatter.ofPattern(language.text(key), language.locale)
        } catch (_: IllegalArgumentException) {
            // A language pack may carry a pattern that means nothing.
            DateTimeFormatter.ISO_LOCAL_DATE
        }.format(at)
        return when {
            passed < 1 -> language.text("time.now")
            passed < 60 -> language.text("time.ago", "count" to passed)
            days == 0L -> pattern("time.pattern.clock")
            days == 1L -> language.text("time.yesterday")
            at.year == today.year -> pattern("time.pattern.day")
            else -> pattern("time.pattern.year")
        }
    }

    /** A conversation without a title is named after its first message. */
    fun title(message: String): String? = message.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.let { line ->
        if (line.length <= MAX_TITLE) line
        // Cutting inside a pair or a joined emoji would leave a broken character.
        else java.text.BreakIterator.getCharacterInstance().run { setText(line); line.substring(0, preceding(MAX_TITLE + 1)) }.trimEnd() + "…"
    }

    private const val MAX_TITLE = 60
}
