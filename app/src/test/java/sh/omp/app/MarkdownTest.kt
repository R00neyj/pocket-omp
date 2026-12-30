package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Test
import androidx.compose.ui.text.LinkAnnotation
import sh.omp.app.ui.DarkColors
import sh.omp.app.ui.inline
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

    /** Shown text, and each link as "text -> where a tap leads". */
    private fun links(source: String): Pair<String, List<String>> {
        val text = inline(source, DarkColors)
        return text.text to text.getLinkAnnotations(0, text.length).map { text.text.substring(it.start, it.end) + " -> " + (it.item as LinkAnnotation.Url).url }
    }

    @Test fun plainAddressesBecomeLinks() {
        fun same(url: String) = "$url -> $url"
        assertEquals("문서는 https://omp.sh/docs?a=1&b=2에서 보세요." to listOf(same("https://omp.sh/docs?a=1&b=2")), links("문서는 https://omp.sh/docs?a=1&b=2에서 보세요."))
        assertEquals(listOf(same("https://a.com/x"), same("http://b.com")), links("(https://a.com/x), http://b.com.").second)
        assertEquals(listOf(same("https://en.wikipedia.org/wiki/A_(b)")), links("https://en.wikipedia.org/wiki/A_(b)").second)
        assertEquals(listOf(same("https://ko.wikipedia.org/wiki/한국")), links("https://ko.wikipedia.org/wiki/한국 참고").second)
        assertEquals("보기 https://a.com 끝" to listOf(same("https://a.com")), links("보기 <https://a.com> 끝"))
        assertEquals("https://a.com" to listOf(same("https://a.com")), links("**https://a.com**"))
        assertEquals("https://a.com" to listOf(same("https://a.com")), links("`https://a.com`"))
        assertEquals("curl https://a.com" to emptyList<String>(), links("`curl https://a.com`"))
    }

    @Test fun aHiddenAddressIsStillAskedAbout() {
        assertEquals(listOf("문서 -> hidden:https://a.com/x"), links("[문서](https://a.com/x)").second)
        assertEquals(listOf("https://a.com -> hidden:https://evil.com"), links("[https://a.com](https://evil.com)").second)
        assertEquals(listOf("https://a.com -> https://a.com/"), links("[https://a.com](https://a.com/)").second)
        assertEquals(listOf("https://google.com@evil.com/x -> hidden:https://google.com@evil.com/x"), links("https://google.com@evil.com/x").second)
    }

    @Test fun previewsKeepPlainAddresses() = assertEquals("see https://a.com/b.", plainText("see https://a.com/b."))

    @Test fun previewsHaveNoMarks() {
        assertEquals("docs and code, bold 2 * 3 * 4", plainText("[docs](https://omp.sh/?a=1) and `code`, **bold** 2 * 3 * 4"))
        assertEquals("Title\nfirst\n-5 degrees", plainText("## Title\n- first\n-5 degrees"))
    }
}
