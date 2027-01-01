package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Test
import androidx.compose.ui.text.LinkAnnotation
import sh.omp.app.acp.Entry
import sh.omp.app.companion.News
import sh.omp.app.ui.DarkColors
import sh.omp.app.ui.Line
import sh.omp.app.ui.StreamingMarkdown
import sh.omp.app.ui.firstUnread
import sh.omp.app.ui.highlight
import java.time.Instant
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
    fun aGrowingTextParsesAsTheWholeWould() {
        val sample = listOf(
            "# 제목", "", "$$", "x^2", "$$", "", "$$", "닫히지 않음", "", "$$ y $$", "", "문단 **굵게**", "이어지는 줄[^1]", "  ", "- [ ] 할 일", "  - [x] 끝", "1. 하나", "",
            "```kotlin", "val a = 1", "", "> not a quote", "```", "",
            "> [!WARNING]", "> 조심", ">", "> ```", "> x", "", "> 다음",
            "<details><summary>더 보기</summary>", "", "- a", "<details>", "", "b", "</details>", "", "</details>", "",
            "| a | b |", "|:--|--:|", "| 1 | 2 |", "", "a | b", "", "-|-", "---", "![그림](out/a.png)", "",
            "[^1]: 설명", "", "", "끝",
        )
        for (break_ in listOf("\n", "\r\n", "\r")) {
            val text = sample.joinToString(break_)
            val streaming = StreamingMarkdown()
            for (end in 0..text.length) {
                val shown = text.substring(0, end)
                assertEquals(shown, parseMarkdown(shown), streaming.blocks(shown))
            }
            // Replaced by another text.
            assertEquals(parseMarkdown("새 글\n\n둘"), streaming.blocks("새 글\n\n둘"))
        }
    }

    @Test
    fun alignmentComesFromTheDelimiterRow() {
        assertEquals(
            Block.Table(listOf("a", "b", "c", "d"), listOf(Start, Center, End, Start), listOf(listOf("1", "2", "3", "4"))),
            table("| a | b | c | d |\n|:--|:-:|--:|---|\n| 1 | 2 | 3 | 4 |"),
        )
    }

    @Test
    fun quotesHoldOtherBlocksAndAlerts() {
        assertEquals(listOf(Block.Paragraph("앞"), Block.Quote(null, listOf(Block.Paragraph("a **b**"), Block.Item("•", 0, "c"), Block.Quote(null, listOf(Block.Paragraph("d"))))), Block.Paragraph("뒤")), parseMarkdown("앞\n> a **b**\n> - c\n>> d\n\n뒤"))
        assertEquals(listOf(Block.Quote("warning", listOf(Block.Paragraph("조심")))), parseMarkdown("> [!WARNING]\n> 조심"))
        // Still streaming in.
        for (partial in listOf(">", "> [!WARN", "> [!NOTE]")) assertEquals(partial, 1, parseMarkdown(partial).size)
        // Long and unclosed, it must not take ever longer.
        parseMarkdown("<details>\n" + "\n".repeat(90_000))
        // Deep nesting ends in plain text instead of an overflow.
        parseMarkdown(">".repeat(5000) + " x")
    }

    @Test
    fun formulasAreToldFromMoneyAndShell() {
        fun formulas(text: String) = inline(text, DarkColors).let { shown ->
            assertEquals(text.replace("**", ""), shown.text)
            shown.getStringAnnotations(0, shown.length).filter { it.item.startsWith("formula:") }.map { it.item.removePrefix("formula:") }
        }
        assertEquals(listOf("x^2", "a_1 * b * c"), formulas("값은 \$x^2\$이고 **\$a_1 * b * c\$**"))
        assertEquals(listOf("a", "b", "c"), formulas("\$`a`\$, \\(b\\), \$\$c\$\$"))
        for (plain in listOf("\$5 and \$10", "\$5~\$10", "\$HOME/bin:\$PATH", "echo \$a \$b", "\\\$x\$ y", "US\$x\$", "\$ x \$", "\$\$"))
            assertEquals(plain, emptyList<String>(), formulas(plain))
        assertEquals("값 \$x\$", plainText("값 \$x\$"))
    }

    @Test
    fun formulasOnTheirOwnLines() {
        val x = Block.Math("x")
        assertEquals(listOf(Block.Paragraph("a"), x, Block.Paragraph("b"), x, x, Block.Math("x\ny")), parseMarkdown("a\n\$\$x\$\$\nb\n\\[\nx\n\\]\n```math\nx\n```\n\$\$\nx\ny\n\$\$"))
        // Not closed before a blank line, or with words after it: only text.
        assertEquals(listOf(Block.Paragraph("\$\$\na"), Block.Paragraph("b")), parseMarkdown("\$\$\na\n\nb"))
        assertEquals(listOf(Block.Paragraph("\$\$x\$\$ 입니다")), parseMarkdown("\$\$x\$\$ 입니다"))
    }

    @Test
    fun rulesTasksAndFootnotes() {
        assertEquals(listOf(Block.Paragraph("a"), Block.Rule, Block.Rule, Block.Rule, Block.Item("•", 0, "b")), parseMarkdown("a\n\n---\n***\n- - -\n- b"))
        assertEquals(listOf(Block.Item("•", 0, "할 일", false), Block.Item("•", 1, "끝", true), Block.Item("•", 0, "[링크](https://a.b)")), parseMarkdown("- [ ] 할 일\n  - [x] 끝\n- [링크](https://a.b)"))
        assertEquals(listOf(Block.Paragraph("글[^1]"), Block.Footnote("1", "설명")), parseMarkdown("글[^1]\n[^1]: 설명"))
        assertEquals("글[1] 지움", inline("글[^1] ~~지움~~", DarkColors).text)
    }

    @Test
    fun detailsHoldBlocksAndMayNest() {
        val blocks = parseMarkdown("<details><summary>더 보기</summary>\n\n- a\n\n<details>\n<summary>안</summary>\nb\n</details>\n</details>\n뒤")
        assertEquals(listOf(Block.Details("더 보기", listOf(Block.Item("•", 0, "a"), Block.Details("안", listOf(Block.Paragraph("b"))))), Block.Paragraph("뒤")), blocks)
        assertEquals(listOf(Block.Details("s", listOf(Block.Paragraph("아직")))), parseMarkdown("<details><summary>s</summary>\n아직"))
    }

    @Test
    fun remotePicturesAreOnlyLinks() {
        assertEquals(listOf(Block.Picture("out/a.png", "그림")), parseMarkdown("![그림](out/a.png)"))
        assertEquals("그림" to listOf("그림 -> hidden:https://a.com/x.png"), links("![그림](https://a.com/x.png)"))
    }

    @Test
    fun codeKeepsItsLanguageAndText() {
        assertEquals(listOf(Block.Code("val a = 1", "kotlin")), parseMarkdown("```kotlin\nval a = 1\n```"))
        val code = "val a = \"x // y\" // 끝\n/* 안 닫힘"
        val shown = highlight(code, "kotlin", DarkColors)
        assertEquals(code, shown.text)
        assertEquals(listOf("val", "\"x // y\"", "// 끝", "/* 안 닫힘"), shown.spanStyles.map { code.substring(it.start, it.end) })
        assertEquals(0, highlight(code, "brainfuck", DarkColors).spanStyles.size)
    }

    @Test
    fun theFirstUnreadLineIsFound() {
        val news = { at: Long -> Entry.Card(News("n$at", Instant.ofEpochMilli(at), "t", "b", emptyList(), null, null)) }
        val reply = Entry.Agent("r", null)
        val lines = listOf(reply, Entry.User("3"), reply, news(20), Entry.User("2"), reply, news(5), Entry.User("1")).mapIndexed { i, it -> Line(100 - i, listOf(it)) }
        val never = Long.MAX_VALUE
        assertEquals(null, firstUnread(lines, 0, never))
        assertEquals(0, firstUnread(lines, 1, never))
        assertEquals(3, firstUnread(lines, 2, never))
        assertEquals(6, firstUnread(lines, 9, never))
        assertEquals(3, firstUnread(lines, 1, 10))
        assertEquals(null, firstUnread(emptyList(), 2, 0))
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
        assertEquals("위키 참고" to listOf("위키 -> hidden:https://en.wikipedia.org/wiki/A_(b)"), links("[위키](https://en.wikipedia.org/wiki/A_(b)) 참고"))
        assertEquals("(문서)" to listOf("문서 -> hidden:https://a.com/x"), links("([문서](https://a.com/x))"))
        assertEquals(listOf("https://a.com -> hidden:https://evil.com"), links("[https://a.com](https://evil.com)").second)
        assertEquals(listOf("https://a.com -> https://a.com/"), links("[https://a.com](https://a.com/)").second)
        assertEquals(listOf("https://google.com@evil.com/x -> hidden:https://google.com@evil.com/x"), links("https://google.com@evil.com/x").second)
    }

    @Test fun previewsKeepPlainAddresses() = assertEquals("see https://a.com/b.", plainText("see https://a.com/b."))

    @Test fun previewsHaveNoMarks() {
        assertEquals("docs and code, bold 2 * 3 * 4", plainText("[docs](https://omp.sh/?a=1) and `code`, **bold** 2 * 3 * 4"))
        assertEquals("Title\nfirst\n-5 degrees", plainText("## Title\n- first\n-5 degrees"))
        assertEquals("a\n지수 · 값\n나스닥 · +1.2%\nb | c", plainText("a\n---\n| 지수 | 값 |\n|:--|--:|\n| **나스닥** | +1.2% |\nb | c"))
    }
}
