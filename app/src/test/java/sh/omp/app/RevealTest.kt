package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.ui.Reveal

class RevealTest {
    private fun ticks(reveal: Reveal, text: String): List<Int> {
        val ends = ArrayList<Int>()
        while (ends.lastOrNull() != text.length) ends += reveal.advance(text).end
        return ends
    }

    @Test
    fun aBurstCatchesUpFastAndSlowsDownAtTheEnd() {
        val ends = ticks(Reveal(0), "가".repeat(400))
        val steps = ends.zipWithNext { a, b -> b - a }
        assertEquals(50, ends.first())
        assertTrue("$steps", steps == steps.sortedDescending() || steps.dropLast(1) == steps.dropLast(1).sortedDescending())
        assertTrue("took ${ends.size} ticks", ends.size < 45)
    }

    @Test
    fun charactersAreNeverShownInParts() {
        val family = "\uD83D\uDC4D\uD83C\uDFFD"
        for (end in ticks(Reveal(0), "값$family".repeat(9))) assertEquals("$end", 0, minOf(end % 5, if (end % 5 == 1) 0 else end % 5))
    }

    @Test
    fun aReplacedTextDoesNotLeaveTheEndOutside() {
        val reveal = Reveal(100)
        assertEquals(3, reveal.advance("짧은글").end)
        assertEquals(0, reveal.advance("").end)
    }
}
