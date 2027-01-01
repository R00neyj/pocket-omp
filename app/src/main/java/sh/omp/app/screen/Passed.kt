package sh.omp.app.screen

/**
 * What a list or page showed while it was scrolled, put together from the screens it passed. Two screens in a row
 * overlap, and apps keep headers in place, so a screen adds only what follows the longest stretch both have in common.
 * Scrolled [up], all of it is taken from the bottom.
 */
internal class Passed(private val up: Boolean = false, private val most: Int = 20_000) {
    private val lines = ArrayList<String>()
    private var last = emptyList<String>()
    private var size = 0

    /** No more is taken: the rest would crowd out the conversation. */
    val full get() = size >= most

    fun add(shown: List<String>) {
        val screen = if (up) shown.reversed() else shown
        val (start, length) = common(last, screen)
        val known = last.toHashSet()
        screen.forEachIndexed { at, line ->
            // Before the stretch are headers seen already, or something that came up meanwhile.
            val new = if (at < start) line !in known else at >= start + length
            if (new && !full) {
                lines += line
                size += line.length + 1
            }
        }
        last = screen
    }

    /** From top to bottom. */
    override fun toString() = (if (up) lines.reversed() else lines).joinToString("\n")

    /** Where the longest common stretch begins in [after], and its length. Of equal ones the first in [after] counts, so nothing is left out. */
    private fun common(before: List<String>, after: List<String>): Pair<Int, Int> {
        var start = 0
        var length = 0
        var row = IntArray(after.size + 1)
        for (line in before) {
            val next = IntArray(after.size + 1)
            for (at in after.indices) if (line == after[at]) {
                next[at + 1] = row[at] + 1
                val begins = at - row[at]
                if (next[at + 1] > length || next[at + 1] == length && begins < start) {
                    length = next[at + 1]
                    start = begins
                }
            }
            row = next
        }
        return start to length
    }
}
