package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.omp.app.acp.Choice
import sh.omp.app.acp.Compaction
import sh.omp.app.acp.ModelInfo
import sh.omp.app.acp.frontier
import sh.omp.app.acp.newestFirst
import sh.omp.app.ui.nextEffort

class ModelsTest {
    private fun info(id: String, price: Double, score: Double? = null, revision: String? = null) = ModelInfo(id, id, score, null, price, price, null, emptyList(), revision)
    private fun choice(id: String, name: String) = Choice(id, name, null)

    @Test
    fun theNewestModelsComeFirstAndDatedTwinsAreHidden() {
        val choices = listOf(
            choice("a/haiku-4-5", "Claude Haiku 4.5"), choice("a/haiku-4-5-20251001", "Claude Haiku 4.5"), choice("a/opus-5", "Claude Opus 5"),
            choice("a/sonnet-5-10", "Claude Sonnet 5.10"), choice("a/sonnet-5-6", "Claude Sonnet 5.6"), choice("a/opus-5-6", "Claude Opus 5.6"), choice("b/x", "Mystery"), choice("b/gpt-6", "GPT-6"),
        )
        val catalog = listOf(info("a/opus-5-6", 5.0, revision = "5.6.0"), info("a/sonnet-5-6", 2.0, revision = "5.6.0")).associateBy { it.id }
        assertEquals(
            listOf("a/sonnet-5-10", "a/opus-5-6", "a/sonnet-5-6", "a/opus-5", "a/haiku-4-5", "b/gpt-6", "b/x"),
            newestFirst(choices, catalog, "a/opus-5").map { it.value },
        )
        assertEquals("a/haiku-4-5-20251001", newestFirst(choices, catalog, "a/haiku-4-5-20251001").first { it.name == "Claude Haiku 4.5" }.value)
        assertEquals("b/gpt-6", newestFirst(choices, catalog, "b/x").first().value)
    }

    @Test
    fun theFrontierKeepsOnlyWhatNothingCheaperBeats() {
        val models = listOf(info("dear", 10.0, 60.0), info("beaten", 5.0, 40.0), info("cheap", 1.0, 40.0), info("good", 4.0, 55.0), info("unknown", 1.0))
        assertEquals(listOf("cheap", "good", "dear"), frontier(models).map { it.id })
    }

    @Test
    fun tappingWalksUpAndStartsOver() {
        val offered = listOf("auto", "off", "low", "medium", "high", "xhigh", "max")
        assertEquals("medium", nextEffort("low", offered))
        assertEquals("low", nextEffort("max", offered))
        assertEquals("low", nextEffort("auto", offered))
        assertEquals(null, nextEffort("low", emptyList()))
    }

    @Test
    fun preparationStartsWithinOmpsBounds() {
        assertEquals(850_000 - 32_000, Compaction(850_000).prepares)
        assertEquals(83_616 - 10_452, Compaction(83_616).prepares)
        assertEquals(40_000 - 8_192, Compaction(40_000).prepares)
    }
}
