package sh.omp.app

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.companion.Notice
import sh.omp.app.companion.PhoneCalendar
import sh.omp.app.companion.WATCH_PAUSE
import sh.omp.app.companion.WATCH_RUNS_A_DAY
import sh.omp.app.companion.Watch
import sh.omp.app.companion.added
import sh.omp.app.companion.nearEvents
import sh.omp.app.companion.nextRun
import sh.omp.app.companion.addresses
import sh.omp.app.companion.parseAnswer
import sh.omp.app.companion.parseFindings

class WatchTest {
    private val now = Instant.parse("2026-12-30T03:00:00Z")
    private fun watch(app: String? = null, words: List<String> = emptyList(), minutes: Int? = null) = Watch("w", "n", "what", app, app, words, minutes, false)
    private fun event(id: Long, inMinutes: Long, title: String = "치과", allDay: Boolean = false) =
        (now + Duration.ofMinutes(inMinutes)).let { PhoneCalendar.Event(id, title, it, it.plusSeconds(3600), allDay, "", "") }

    @Test
    fun aNoticeMustComeFromTheAppAndHoldOneOfTheWords() {
        val notice = Notice("kakao", "카카오톡", "CJ대한통운", "상품이 배송 출발했습니다", now)
        assertTrue(watch("kakao", listOf("택배", "배송")).matches(notice))
        assertTrue(watch().matches(notice))
        assertFalse(watch("other").matches(notice))
        assertFalse(watch("kakao", listOf("환불")).matches(notice))
        assertFalse(watch(minutes = 30).matches(notice))
    }

    @Test
    fun runsArePausedAndLimited() {
        assertEquals(now, nextRun("w", emptyList(), now))
        assertEquals(now.minusSeconds(60) + WATCH_PAUSE, nextRun("w", listOf("w" to now.minusSeconds(60)), now))
        assertEquals(now, nextRun("w", listOf("other" to now.minusSeconds(60)), now))
        val many = List(WATCH_RUNS_A_DAY) { "other" to now.minusSeconds(3600) }
        assertNull(nextRun("w", many, now))
        assertEquals(now, nextRun("w", many.map { it.first to now - Duration.ofHours(25) }, now))
    }

    @Test
    fun anEventIsToldOnceAndLateOnesAtOnce() {
        val events = listOf(event(1, 120), event(2, 10), event(3, 10), event(4, 60, "회의"), event(5, 600, allDay = true), event(6, -5))
        val key = "3:${event(3, 10).start.toEpochMilli()}"
        val near = nearEvents(watch(words = listOf("치과"), minutes = 30), events, setOf(key), now)
        assertEquals(listOf(1L to now + Duration.ofMinutes(90), 2L to now), near.map { it.third.id to it.second })
        // Moved to another time, it counts as another event.
        assertEquals(1, nearEvents(watch(minutes = 30), listOf(event(3, 20)), setOf(key), now).size)
    }

    @Test
    fun onlyNewLinesOfAConversationCount() {
        assertEquals("c", added("a\nb", "a\nb\nc"))
        assertEquals("", added("a\nb", "a\nb"))
        assertEquals("x\ny", added("a\nb", "x\ny"))
    }

    @Test
    fun newsShowsSourcesByName() {
        val answer = parseAnswer("""{"silent":false,"title":"t","body":"출처: [뉴시스](https://www.newsis.com/view/1), [B](http://b.c)","proposals":[]}""")!!
        assertEquals("출처: 뉴시스, B", answer.body)
    }

    @Test
    fun newsLinksOnlyWhatTheSearchFound() {
        val found = parseFindings("""{"needed":true,"findings":[{"text":"Up 1%","source":"AP","url":"https://ap.org/1?a=b"},{"text":"x","source":"B","url":"javascript:1"}]}""")!!
        assertEquals(listOf("Up 1% (AP) https://ap.org/1?a=b", "x (B)"), found)
        val links = found.flatMap(::addresses).toSet()
        fun body(text: String) = parseAnswer("""{"silent":false,"title":"t","body":"$text","proposals":[]}""", links)!!.body
        assertEquals("- **Up** [AP](https://ap.org/1?a=b)", body("- **Up** [AP](https://ap.org/1?a=b)"))
        assertEquals("AP", body("[AP](https://ap.org/1?a=secret)"))
        assertEquals("!x", body("![x](https://evil.example/secret)"))
        assertEquals("evil.example/secret", body("https://evil.example/secret"))
        // What the screen takes for an address is wider than what one should look like.
        assertEquals("(@evil.example/secret", body("https://(@evil.example/secret"))
        assertEquals("ap.org/1?a=b(secret)", body("https://ap.org/1?a=b(secret)"))
        assertEquals("(AP, https://ap.org/1?a=b).", body("(AP, https://ap.org/1?a=b)."))
        val wiki = parseFindings("""{"needed":true,"findings":[{"text":"x","source":"W","url":"https://w.org/A_(b)"}]}""")!!.flatMap(::addresses).toSet()
        assertEquals("[W](https://w.org/A_(b)), C", parseAnswer("""{"silent":false,"title":"t","body":"[W](https://w.org/A_(b)), [C](https://w.org/A_(c))","proposals":[]}""", wiki)!!.body)
        // Written into each other, they must not slip through.
        for (nested in listOf("[https://evil.example](https://evil.example/(x)) <https://evil.example/y>", "https://https://evil.example", "httphttps://s://evil.example"))
            assertEquals(nested, emptyList<String>(), addresses(body(nested)))
    }
}
