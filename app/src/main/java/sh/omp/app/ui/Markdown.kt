package sh.omp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

sealed interface Block {
    data class Paragraph(val text: String) : Block
    data class Header(val level: Int, val text: String) : Block
    data class Item(val marker: String, val indent: Int, val text: String) : Block

    /** Code, and tables, which keep their columns only in a fixed-width font. */
    data class Code(val text: String) : Block
}

private val HEADER = Regex("^(#{1,6})\\s+(.*)")
private val ITEM = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)")
private val INLINE = Regex("`([^`]+)`|\\*\\*(.+?)\\*\\*|\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|(?<![\\w*])\\*([^*\\s][^*]*)\\*(?!\\w)")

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

private fun inline(text: String): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (match in INLINE.findAll(text)) {
        append(text, at, match.range.first)
        at = match.range.last + 1
        val (code, bold, label, url, italic) = match.destructured
        when {
            code.isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, background = Palette.raised)) { append(code) }
            bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(bold) }
            url.isNotEmpty() -> withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = Palette.accent)))) { append(label) }
            else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(italic) }
        }
    }
    append(text, at, text.length)
}

@Composable
fun Markdown(source: String, modifier: Modifier = Modifier) {
    val blocks = remember(source) { parseMarkdown(source) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is Block.Paragraph -> Text(remember(block) { inline(block.text) }, fontSize = 15.sp, lineHeight = 23.sp)
                is Block.Header -> Text(
                    remember(block) { inline(block.text) },
                    fontSize = if (block.level <= 2) 18.sp else 16.sp, fontWeight = FontWeight.SemiBold,
                )
                is Block.Item -> Row(Modifier.padding(start = (block.indent * 16).dp)) {
                    Text(block.marker, Modifier.padding(end = 8.dp), color = Palette.muted, fontSize = 15.sp, lineHeight = 23.sp)
                    Text(remember(block) { inline(block.text) }, fontSize = 15.sp, lineHeight = 23.sp)
                }
                is Block.Code -> Code(block.text)
            }
        }
    }
}

@Composable
fun Code(text: String, modifier: Modifier = Modifier, wrap: Boolean = false) = Text(
    text,
    modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.raised)
        .then(if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState())).padding(10.dp),
    style = Mono,
    softWrap = wrap,
)
