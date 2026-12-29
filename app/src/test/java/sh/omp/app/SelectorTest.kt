package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.omp.app.env.Selector

class SelectorTest {
    @Test
    fun onlyAKnownEffortIsSplitOff() {
        val cases = mapOf(
            "anthropic/claude-opus" to Selector("anthropic/claude-opus"),
            "anthropic/claude-opus:high" to Selector("anthropic/claude-opus", "high"),
            "openrouter/qwen/qwen3:free" to Selector("openrouter/qwen/qwen3:free"),
            "openrouter/qwen/qwen3:free:low" to Selector("openrouter/qwen/qwen3:free", "low"),
            "@smol" to Selector("@smol"),
        )
        for ((text, selector) in cases) {
            assertEquals(text, selector, Selector.parse(text))
            assertEquals(text, selector.toString())
        }
    }
}
