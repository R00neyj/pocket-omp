package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.omp.app.ui.changedLines

class DiffTest {
    @Test
    fun linesBeyondThoseShownAreStillCounted() {
        val old = (1..150).joinToString("\n") { "old $it" }
        val new = (1..300).joinToString("\n") { "new $it" }
        val changes = changedLines("first\n$old\nlast", "first\n$new\nlast")
        assertEquals(300 to 150, changes.added to changes.removed)
        assertEquals(200, changes.lines.size)
        assertEquals('-' to "old 150", changes.lines[149])
        assertEquals('+' to "new 50", changes.lines.last())
    }

    @Test
    fun aRemovalLongerThanWhatIsShownLeavesNoRoomForAdditions() {
        val changes = changedLines((1..250).joinToString("\n"), "x")
        assertEquals(1 to 250, changes.added to changes.removed)
        assertEquals(List(200) { '-' to "${it + 1}" }, changes.lines)
    }
}
