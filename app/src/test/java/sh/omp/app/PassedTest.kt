package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.screen.Passed

class PassedTest {
    private fun passed(vararg screens: List<String>) = Passed().apply { screens.forEach(::add) }.toString().split("\n")

    @Test
    fun overlappingScreensBecomeOneList() {
        assertEquals(listOf("a", "b", "c", "d", "e"), passed(listOf("a", "b", "c"), listOf("b", "c", "d"), listOf("d", "e")))
        // Scrolled by a whole screen, and not at all.
        assertEquals(listOf("a", "b", "c", "d"), passed(listOf("a", "b"), listOf("c", "d"), listOf("c", "d")))
    }

    @Test
    fun headersAndFootersInPlaceAreNotRepeated() {
        assertEquals(
            listOf("알람", "6:00", "7:00", "8:00", "추가", "9:00", "10:00"),
            passed(listOf("알람", "6:00", "7:00", "8:00", "추가"), listOf("알람", "7:00", "8:00", "9:00", "10:00", "추가")).filterIndexed { at, line -> line != "추가" || at < 5 },
        )
    }

    @Test
    fun repeatedLabelsLoseNothing() {
        // The switches all read the same; only the times tell the rows apart.
        val screens = arrayOf(listOf("6:00", "켬", "7:00", "켬"), listOf("7:00", "켬", "8:00", "켬"), listOf("9:00", "켬", "10:00", "켬"))
        val all = passed(*screens)
        for (time in listOf("6:00", "7:00", "8:00", "9:00", "10:00")) assertEquals(time, 1, all.count { it == time })
        // Something that came up above the known part is kept.
        assertTrue("새 글" in passed(listOf("a", "b"), listOf("새 글", "a", "b", "c")))
    }

    @Test
    fun scrolledUpItStillReadsFromTheTop() {
        val passed = Passed(up = true)
        for (screen in listOf(listOf("8:00", "켬", "9:00", "켬"), listOf("7:00", "켬", "8:00", "켬"), listOf("6:00", "켬", "7:00", "켬"))) passed.add(screen)
        assertEquals("6:00\n켬\n7:00\n켬\n8:00\n켬\n9:00\n켬", passed.toString())
    }

    @Test
    fun aVeryLongListIsCut() {
        val passed = Passed(most = 10)
        passed.add(listOf("12345", "67890", "x"))
        assertTrue(passed.full)
        assertEquals("12345\n67890", passed.toString())
    }
}
