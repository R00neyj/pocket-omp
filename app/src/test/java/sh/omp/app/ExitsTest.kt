package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ExitsTest {
    @Test
    fun keepsEachExitOnceInOrder() {
        val first = Exits.line(1_000, "LOW_MEMORY", 0, 100, 2048, 4096, "a\nb")
        val second = Exits.line(2_000, "CRASH", 1, 125, 0, 0, null)
        assertEquals("1970-01-01T00:00:01Z LOW_MEMORY status=0 importance=100 pss=2MB rss=4MB a b", first)
        // Android lists the newest first, and lists old ones again at every start.
        assertEquals(listOf(first, second), Exits.merged(listOf(first), listOf(second, first)))
    }
}
