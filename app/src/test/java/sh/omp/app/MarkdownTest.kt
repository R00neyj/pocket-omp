package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.omp.app.ui.Block
import sh.omp.app.ui.Block.Align.Center
import sh.omp.app.ui.Block.Align.End
import sh.omp.app.ui.Block.Align.Start
import sh.omp.app.ui.parseMarkdown
import sh.omp.app.ui.plainText

class MarkdownTest {
    private fun table(source: String) = parseMarkdown(source).single() as Block.Table

    @Test
    fun alignmentComesFromTheDelimiterRow() {
        assertEquals(
            Block.Table(listOf("a", "b", "c", "d"), listOf(Start, Center, End, Start), listOf(listOf("1", "2", "3", "4"))),
            table("| a | b | c | d |\n|:--|:-:|--:|---|\n| 1 | 2 | 3 | 4 |"),
        )
    }

    @Test
    fun outerPipesAreOptional() {
        assertEquals(Block.Table(listOf("a", "b"), listOf(Start, Start), listOf(listOf("1", "2"))), table("a | b\n--- | ---\n1 | 2"))
    }

    @Test
    fun escapedPipesAndPipesInCodeStayInTheCell() {
        val rows = table("| a | b |\n|-|-|\n| x \\| y | `p | q` |\n| ``r ` | s`` | `t \\| u` |\n| ` | v |").rows
        assertEquals(listOf(listOf("x | y", "`p | q`"), listOf("``r ` | s``", "`t | u`"), listOf("`", "v")), rows)
        assertEquals(listOf("a", "b|"), table("a | b\\|\n-|-").header)
    }

    @Test
    fun shortAndLongRowsFitTheHeader() {
        assertEquals(listOf(listOf("1", ""), listOf("1", "2"), listOf("", "")), table("|a|b|\n|-|-|\n|1|\n|1|2|3|\n|").rows)
    }

    @Test
    fun aHeaderWithoutItsDelimiterRowIsText() {
        for (partial in listOf("", "\n", "\n|", "\n|--", "\n|---|", "\n|:")) {
            val source = "| a | b |$partial"
            assertEquals(source, listOf(Block.Paragraph(source.trimEnd('\n'))), parseMarkdown(source))
        }
        assertEquals(emptyList<List<String>>(), table("| a | b |\n|---|---").rows)
    }

    @Test
    fun theTableEndsBeforeTheNextBlock() {
        val blocks = parseMarkdown("앞 글\n|a|b|\n|-|-|\n|1|2|\n- c | d\n\n뒤")
        assertEquals(listOf(Block.Paragraph("앞 글"), table("|a|b|\n|-|-|\n|1|2|"), Block.Item("•", 0, "c | d"), Block.Paragraph("뒤")), blocks)
    }

    @Test fun previewsHaveNoMarks() {
        assertEquals("docs and code, bold 2 * 3 * 4", plainText("[docs](https://omp.sh/?a=1) and `code`, **bold** 2 * 3 * 4"))
        assertEquals("Title\nfirst\n-5 degrees", plainText("## Title\n- first\n-5 degrees"))
    }
}
