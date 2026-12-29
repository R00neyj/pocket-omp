package sh.omp.app.ui

import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/** How changing values are written. The rules are in docs/design/foundations/data.md. */
object Format {
    fun count(value: Int): String = String.format(Locale.US, "%,d", value)

    fun tokens(value: Int): String = when {
        value < 1_000 -> "$value"
        // Rounded first, so 999,950 does not become "1000K".
        value < 999_500 -> "${(value + 500) / 1_000}K"
        else -> String.format(Locale.US, "%.1f", value / 1_000_000.0).removeSuffix(".0") + "M"
    }

    fun cost(dollars: Double): String = when {
        dollars <= 0 -> "$0"
        dollars < 0.01 -> "$0.01 미만"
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

    fun duration(millis: Long): String {
        val seconds = millis.coerceAtLeast(0) / 1000
        val minutes = seconds / 60
        val hours = minutes / 60
        fun pair(big: Long, bigUnit: String, small: Long, smallUnit: String) =
            if (small == 0L) "$big$bigUnit" else "$big$bigUnit $small$smallUnit"
        return when {
            seconds < 60 -> "${seconds}초"
            minutes < 60 -> pair(minutes, "분", seconds % 60, "초")
            hours < 24 -> pair(hours, "시간", minutes % 60, "분")
            else -> "${hours / 24}일"
        }
    }

    /** When something happened. Empty when [iso] is not a time. */
    fun moment(iso: String, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val then = try {
            Instant.parse(iso)
        } catch (_: DateTimeException) {
            return ""
        }
        // A clock that runs behind must not produce "minus three minutes ago".
        val passed = Duration.between(then, now).toMinutes()
        val day = then.atZone(zone)
        val days = ChronoUnit.DAYS.between(day.toLocalDate(), now.atZone(zone).toLocalDate())
        return when {
            passed < 1 -> "방금"
            passed < 60 -> "${passed}분 전"
            days == 0L -> {
                val hour = if (day.hour % 12 == 0) 12 else day.hour % 12
                String.format(Locale.US, "%s %d:%02d", if (day.hour < 12) "오전" else "오후", hour, day.minute)
            }
            days == 1L -> "어제"
            day.year == now.atZone(zone).year -> "${day.monthValue}월 ${day.dayOfMonth}일"
            else -> "${day.year}년 ${day.monthValue}월 ${day.dayOfMonth}일"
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
