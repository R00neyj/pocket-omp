package sh.omp.app

import sh.omp.app.acp.Usage
import sh.omp.app.acp.Fill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sh.omp.app.ui.Format
import sh.omp.app.i18n.Languages
import java.io.File
import java.time.Instant
import java.time.ZoneId

class FormatTest {
    @Test
    fun aConversationFillsUpByShareOrByTokens() {
        fun fill(used: Int, size: Int) = Usage(used, size, null).fill
        assertEquals(listOf(Fill.Fine, Fill.Much, Fill.Much, Fill.Full), listOf(99_999, 100_000, 179_999, 180_000).map { fill(it, 200_000) })
        assertEquals(listOf(Fill.Fine, Fill.Much, Fill.Much, Fill.Full), listOf(149_999, 150_000, 499_999, 500_000).map { fill(it, 1_000_000) })
        // The size is not known yet.
        assertEquals(Fill.Fine, fill(10, 0))
    }
    private val languages = Languages({ File("src/main/assets", it).inputStream() }, File("no packs")) { pattern, _, args ->
        args.entries.fold(pattern) { text, (name, value) -> text.replace("{$name}", value.toString()) }
    }
    private val korean = languages.select("ko")
    private val english = languages.select("en")

    @Test
    fun numbersStayShortAndNeverRoundIntoTheNextUnit() {
        assertEquals(listOf("0", "950", "1K", "12K", "999K", "1M", "1.2M"), listOf(0, 950, 1_000, 12_300, 999_499, 999_950, 1_234_567).map(Format::tokens))
        assertEquals(listOf("999", "1,234,567"), listOf(999, 1_234_567).map(Format::count))
        assertEquals(
            listOf("$0", "cost.under", "$1.84", "$999.99", "$1,000", "$1,234"),
            listOf(0.0, 0.004, 1.84, 999.99, 999.996, 1234.4).map(Format::cost),
        )
    }

    @Test
    fun percentIsOnlyEmptyOrFullWhenItReallyIs() {
        assertEquals(listOf(0, 1, 42, 99, 100, 100), listOf(0, 1, 420_000, 999_999, 1_000_000, 1_200_000).map { Format.percent(it, 1_000_000) })
        assertNull(Format.percent(5, 0))
        assertEquals(50, Format.percent(1_000_000_000, 2_000_000_000))
    }

    @Test
    fun durationsUseTwoUnitsAtMost() {
        val seconds = listOf(-5L, 0, 59, 60, 72, 3600, 7_500, 86_399, 86_400, 300_000)
        assertEquals(
            listOf("0초", "0초", "59초", "1분", "1분 12초", "1시간", "2시간 5분", "23시간 59분", "1일", "3일"),
            seconds.map { Format.duration(it * 1000, korean) },
        )
    }

    @Test
    fun momentsFollowTheLocalCalendar() {
        val now = Instant.parse("2026-12-29T17:30:00Z") // 02:30 on the 30th in Seoul
        fun at(iso: String) = Format.moment(iso, korean, now, ZoneId.of("Asia/Seoul"))
        assertEquals("방금", at("2026-12-29T17:29:30Z"))
        assertEquals("방금", at("2026-12-29T18:00:00Z"))
        assertEquals("30분 전", at("2026-12-29T17:00:00Z"))
        assertEquals("오전 12:05", at("2026-12-29T15:05:00Z"))
        assertEquals("어제", at("2026-12-29T14:59:00Z"))
        assertEquals("12월 28일", at("2026-12-28T03:00:00Z"))
        assertEquals("2025년 3월 2일", at("2025-03-02T03:00:00Z"))
        assertEquals("", at("soon"))
        assertEquals("2h 5m", Format.duration(7_500_000, english))
        assertEquals("Mar 2, 2025", Format.moment("2025-03-02T03:00:00Z", english, now, ZoneId.of("Asia/Seoul")))
    }

    @Test
    fun titlesComeFromTheFirstLineWithTextAndKeepCharactersWhole() {
        assertNull(Format.title(" \n\t "))
        assertEquals("환불 고쳐 줘", Format.title("\n  환불 고쳐 줘 \n자세히는…"))
        assertEquals("가".repeat(60) + "…", Format.title("가".repeat(200)))
        assertEquals("가".repeat(59) + "…", Format.title("가".repeat(59) + "😀".repeat(5)))
    }
}
