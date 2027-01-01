package sh.omp.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import java.text.BreakIterator

/** Where the text shown so far ends, and how much of its end is still fading in. */
data class Revealed(val end: Int, val fresh: Int)

/** Lets text that arrives in uneven chunks flow at an even pace. The rules are in docs/design/foundations/motion.md. */
class Reveal(private var end: Int) {
    private val recent = IntArray(FADE_TICKS)
    private var tick = 0
    private val characters = BreakIterator.getCharacterInstance()

    val settled get() = recent.all { it == 0 }

    fun advance(text: String): Revealed {
        // Not a continuation: the agent replaced what it had written.
        if (end > text.length) end = text.length
        val start = end
        val waiting = text.length - end
        if (waiting > 0) {
            // Whole characters only: a joined emoji or a syllable must not appear in parts.
            characters.setText(text)
            val next = characters.following((end + maxOf(MIN_STEP, (waiting + CATCH_UP - 1) / CATCH_UP) - 1).coerceAtMost(text.length - 1))
            end = if (next == BreakIterator.DONE) text.length else next
        }
        recent[tick++ % FADE_TICKS] = end - start
        return Revealed(end, recent.sum())
    }

    companion object {
        const val TICK_MS = 1000L / 30
        private const val MIN_STEP = 2
        private const val CATCH_UP = 8
        private const val FADE_TICKS = 6
    }
}

/** A reply. What is there when it first appears shows at once; what arrives [live] afterwards flows in. */
@Composable
fun Reply(text: String, live: Boolean, animate: Boolean, modifier: Modifier = Modifier) {
    val latest by rememberUpdatedState(text)
    var shown by remember { mutableStateOf(Revealed(text.length, 0)) }
    val reveal = remember { Reveal(text.length) }
    if (animate) LaunchedEffect(live) {
        while (live || shown.end < latest.length || !reveal.settled) {
            delay(Reveal.TICK_MS)
            if (shown.end != latest.length || !reveal.settled) shown = reveal.advance(latest)
        }
    }
    val end = if (animate) shown.end.coerceAtMost(text.length) else text.length
    Markdown(if (end == text.length) text else text.substring(0, end), modifier, if (animate) shown.fresh else 0)
}
