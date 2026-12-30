package sh.omp.app.companion

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import sh.omp.app.i18n.Language

private val DEFAULT_MORNING: LocalTime = LocalTime.of(8, 0)

/** The one morning news: as saved, or what it is like before the user ever turned it on. */
internal fun morningNews(all: List<Schedule>, language: Language): Schedule = all.firstOrNull { it.id == Schedule.MORNING } ?: Schedule(
    Schedule.MORNING, language.text("companion.morning"), language.text("companion.morning_what"),
    DEFAULT_MORNING, DayOfWeek.entries.toSet(), null, ZoneId.systemDefault(), true, enabled = false,
)

/** What people call it, without spaces. */
private val MORNING_NAMES = listOf("아침소식", "아침브리핑", "아침뉴스", "모닝브리핑", "모닝뉴스", "morningnews", "morningbrief")

/** Whether a new schedule would be a second morning news. A single time on a date never is. */
internal fun duplicatesMorning(name: String, date: LocalDate?, morningName: String): Boolean {
    fun plain(text: String) = text.filterNot { it.isWhitespace() }.lowercase()
    val asked = plain(name)
    return date == null && (asked == plain(morningName) || MORNING_NAMES.any { it in asked })
}
