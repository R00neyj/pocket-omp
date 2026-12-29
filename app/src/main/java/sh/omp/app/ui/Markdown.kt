package sh.omp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp

sealed interface Block {
    data class Paragraph(val text: String) : Block
    data class Header(val level: Int, val text: String) : Block
    data class Item(val marker: String, val indent: Int, val text: String) : Block

    /** Code, and tables, which keep their columns only in a fixed-width font. */
    data class Code(val text: String) : Block
}

private val HEADER = Regex("^(#{1,6})\\s+(.*)")
private val ITEM = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)")
// Not CommonMark on purpose: bold and italics must render with a Korean particle attached (**"결제"**를), and
// `\w` would count Hangul on Android, so italics only refuse ASCII word characters as neighbours.
private val INLINE = Regex("`([^`]+)`|\\*\\*(.+?)\\*\\*|\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|(?<![A-Za-z0-9_*])\\*([^*\\s][^*]*)\\*(?![A-Za-z0-9_])")

fun parseMarkdown(source: String): List<Block> {
    val blocks = ArrayList<Block>()
    val paragraph = ArrayList<String>()
    fun flush() {
        if (paragraph.isNotEmpty()) blocks += Block.Paragraph(paragraph.joinToString("\n"))
        paragraph.clear()
    }

    val lines = source.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i++]
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            flush()
            val fence = trimmed.takeWhile { it == '`' }
            val code = ArrayList<String>()
            // An unclosed fence is one still streaming in.
            while (i < lines.size && !(lines[i].trim().startsWith(fence) && lines[i].trim().all { it == '`' })) code += lines[i++]
            i++
            blocks += Block.Code(code.joinToString("\n"))
            continue
        }
        if (trimmed.startsWith("|")) {
            flush()
            val rows = arrayListOf(trimmed)
            while (i < lines.size && lines[i].trimStart().startsWith("|")) rows += lines[i++].trimStart()
            blocks += Block.Code(rows.joinToString("\n"))
            continue
        }
        val header = HEADER.find(line)
        val item = ITEM.find(line)
        when {
            line.isBlank() -> flush()
            header != null -> {
                flush()
                blocks += Block.Header(header.groupValues[1].length, header.groupValues[2])
            }
            item != null -> {
                flush()
                val (space, marker, text) = item.destructured
                blocks += Block.Item(if (marker[0].isDigit()) marker else "•", space.length / 2, text)
            }
            else -> paragraph += line
        }
    }
    flush()
    return blocks
}

private const val FADE_STEPS = 4

/** The last [fresh] characters are fainter the newer they are. */
private fun inline(text: String, colors: Colors, fresh: Int = 0): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (match in INLINE.findAll(text)) {
        append(text, at, match.range.first)
        at = match.range.last + 1
        val (code, bold, label, url, italic) = match.destructured
        when {
            code.isNotEmpty() -> withStyle(SpanStyle(fontFamily = Type.code.fontFamily, fontSize = Type.code.fontSize, background = colors.card)) { append(code) }
            url.isNotEmpty() -> withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline)))) { append(label) }
            // Hangul has no italic face, so italics are bold too.
            else -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(bold.ifEmpty { italic }) }
        }
    }
    append(text, at, text.length)
    val fading = minOf(fresh, length)
    val end = length
    for (step in 0 until FADE_STEPS) {
        val from = end - fading + fading * step / FADE_STEPS
        val to = end - fading + fading * (step + 1) / FADE_STEPS
        if (from < to) addStyle(SpanStyle(color = colors.ink.copy(alpha = 1f - (step + 1f) / (FADE_STEPS + 1))), from, to)
    }
}

@Composable
fun Markdown(source: String, modifier: Modifier = Modifier, fresh: Int = 0) {
    val blocks = remember(source) { parseMarkdown(source) }
    val colors = colors
    Column(modifier) {
        blocks.forEachIndexed { i, block ->
            // 8 between paragraphs, 4 between list lines, and 8 more above a heading.
            val top = when {
                i == 0 -> 0.dp
                block is Block.Item && blocks[i - 1] is Block.Item -> space4
                block is Block.Header -> space16
                else -> space8
            }
            val spaced = Modifier.padding(top = top)
            val fading = if (i == blocks.lastIndex) fresh else 0
            when (block) {
                is Block.Paragraph -> Text(remember(block, colors, fading) { inline(block.text, colors, fading) }, spaced, style = Type.body)
                is Block.Header -> Text(remember(block, colors, fading) { inline(block.text, colors, fading) }, spaced, style = Type.bodyStrong)
                is Block.Item -> Row(Modifier.padding(start = space16 * block.indent, top = top)) {
                    // Bullets sit in the 16dp list indent; a longer number widens it.
                    Text(block.marker, Modifier.widthIn(min = space16).padding(end = space4), color = colors.ink3, style = Type.body)
                    Text(remember(block, colors, fading) { inline(block.text, colors, fading) }, style = Type.body)
                }
                is Block.Code -> Code(block.text, spaced, color = colors.card)
            }
        }
    }
}

/** [color] is the face under the text: the pane inside a card, a card on the pane. */
@Composable
fun Code(text: String, modifier: Modifier = Modifier, wrap: Boolean = false, color: Color = colors.pane) = Text(
    text,
    modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(color)
        .then(if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState()))
        .padding(horizontal = space12, vertical = space8),
    style = Type.code,
    softWrap = wrap,
)
