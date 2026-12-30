package sh.omp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import sh.omp.app.i18n.t

sealed interface Block {
    data class Paragraph(val text: String) : Block
    data class Header(val level: Int, val text: String) : Block
    data class Item(val marker: String, val indent: Int, val text: String) : Block

    data class Code(val text: String) : Block

    /** [header] and every row have exactly as many cells as [aligns]. */
    data class Table(val header: List<String>, val aligns: List<Align>, val rows: List<List<String>>) : Block

    enum class Align { Start, Center, End }
}

private val HEADER = Regex("^(#{1,6})\\s+(.*)")
private val ITEM = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)")
// Not CommonMark on purpose: bold and italics must render with a Korean particle attached (**"결제"**를), and
// `\w` would count Hangul on Android, so italics only refuse ASCII word characters as neighbours.
private val INLINE = Regex("`([^`]+)`|\\*\\*(.+?)\\*\\*|\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|(?<![A-Za-z0-9_*])\\*([^*\\s][^*]*)\\*(?![A-Za-z0-9_])|<?(https?://$URL_PART+)>?")

/**
 * A Korean particle follows an address without a space, so Hangul ends one, except where a name in it begins.
 * Brackets, pipes and stars end one too: they are Markdown.
 */
private const val URL_PART = "(?:[A-Za-z0-9\\-._~:/?#@!$&'+,;=%()]|(?<=[/=_\\-+])[가-힣]+)"

/** Without what belongs to the sentence around it: a full stop, or the bracket the address stands in. */
internal fun trimAddress(found: String): String {
    var end = found.length
    while (end > 0) {
        val last = found[end - 1]
        val open = last == ')' && found.take(end).let { text -> text.count { it == ')' } > text.count { it == '(' } }
        if (last !in ".,;:!?'" && !open) break
        end--
    }
    return found.take(end)
}

/** Marks an address the text does not show. */
private const val HIDDEN = "hidden:"

/** What a tap on a link in the text leads to. Google.com@evil.com is no more honest than a hidden address. */
private fun linkTo(url: String, label: String): String {
    val shown = label.removeSuffix("/") == url.removeSuffix("/") && '@' !in url.substringAfter("://").substringBefore('/')
    return if (shown) url else HIDDEN + url
}

private val DELIMITER = Regex(":?-+:?")

/** The cells of a table line, or null when it has no separating pipe. Pipes escaped or inside code do not separate. */
private fun cells(line: String): List<String>? {
    if ('|' !in line) return null
    val text = line.trim()
    val cells = ArrayList<String>()
    val cell = StringBuilder()
    var separated = -1
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\\' && i + 1 < text.length && text[i + 1] == '|') {
            cell.append('|')
            i += 2
        } else if (c == '`') {
            var open = i
            while (open < text.length && text[open] == '`') open++
            val ticks = text.substring(i, open)
            var close = text.indexOf(ticks, open)
            // Only a run of the same length closes the code.
            while (close >= 0 && close + ticks.length < text.length && text[close + ticks.length] == '`') {
                var after = close
                while (after < text.length && text[after] == '`') after++
                close = text.indexOf(ticks, after)
            }
            if (close < 0) {
                cell.append(ticks)
                i = open
            } else {
                cell.append(text.substring(i, close + ticks.length).replace("\\|", "|"))
                i = close + ticks.length
            }
        } else {
            if (c == '|') {
                cells += cell.toString().trim()
                cell.setLength(0)
                separated = i
            } else {
                cell.append(c)
            }
            i++
        }
    }
    if (separated < 0) return null
    if (separated != text.lastIndex) cells += cell.toString().trim()
    if (text[0] == '|') cells.removeAt(0)
    return cells
}

/** The alignments of a delimiter row, or null when [line] is not one. */
private fun alignments(line: String): List<Block.Align>? {
    if ('-' !in line) return null
    val cells = cells(line) ?: return null
    if (cells.isEmpty() || !cells.all { DELIMITER.matches(it) }) return null
    return cells.map {
        when {
            !it.endsWith(':') -> Block.Align.Start
            it.startsWith(':') -> Block.Align.Center
            else -> Block.Align.End
        }
    }
}

private fun startsBlock(line: String) = line.trimStart().startsWith("```") || HEADER.containsMatchIn(line) || ITEM.containsMatchIn(line)

/** For one line in a list, where the marks would only be noise. */
internal fun plainText(source: String): String = INLINE.replace(source.lineSequence().joinToString("\n") { it.replace(LEADING, "") }) { match ->
    val (code, bold, label, _, italic) = match.destructured
    code.ifEmpty { bold.ifEmpty { label.ifEmpty { italic.ifEmpty { match.value } } } }
}

private val LEADING = Regex("^\\s*(#{1,6}\\s+|[-*+]\\s+|>\\s?)")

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
        // A header is a table only once its delimiter row is here; until then, while streaming, it is plain text.
        if (i < lines.size && '|' in line && !startsBlock(line)) {
            val aligns = alignments(lines[i])
            val head = if (aligns == null) null else cells(line)
            if (aligns != null && head != null && head.size == aligns.size) {
                flush()
                i++
                val rows = ArrayList<List<String>>()
                while (i < lines.size && !startsBlock(lines[i])) {
                    val row = cells(lines[i]) ?: break
                    i++
                    rows += List(aligns.size) { row.getOrElse(it) { "" } }
                }
                blocks += Block.Table(head, aligns, rows)
                continue
            }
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

private val ADDRESS = Regex("https?://$URL_PART+")
private const val FADE_STEPS = 4

/** The last [fresh] characters are fainter the newer they are. */
internal fun inline(text: String, colors: Colors, fresh: Int = 0, ink: Color = colors.ink): AnnotatedString = buildAnnotatedString {
    fun link(url: String, label: String) = withLink(LinkAnnotation.Url(linkTo(url, label), TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline)))) { append(label) }
    var at = 0
    for (match in INLINE.findAll(text)) {
        append(text, at, match.range.first)
        at = match.range.last + 1
        val (code, bold, label, url, italic, bare) = match.destructured
        when {
            code.isNotEmpty() -> withStyle(SpanStyle(fontFamily = Type.code.fontFamily, fontSize = Type.code.fontSize, background = colors.card)) {
                if (ADDRESS.matches(code) && trimAddress(code) == code) link(code, code) else append(code)
            }
            url.isNotEmpty() -> link(url, label)
            bare.isNotEmpty() -> {
                val address = trimAddress(bare)
                link(address, address)
                append(bare.removePrefix(address))
                if (match.value.endsWith('>') && !match.value.startsWith('<')) append('>')
            }
            // Hangul has no italic face, so italics are bold too.
            else -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(inline(bold.ifEmpty { italic }, colors)) }
        }
    }
    append(text, at, text.length)
    val fading = minOf(fresh, length)
    val end = length
    for (step in 0 until FADE_STEPS) {
        val from = end - fading + fading * step / FADE_STEPS
        val to = end - fading + fading * (step + 1) / FADE_STEPS
        if (from < to) addStyle(SpanStyle(color = ink.copy(alpha = 1f - (step + 1f) / (FADE_STEPS + 1))), from, to)
    }
}

@Composable
fun Markdown(source: String, modifier: Modifier = Modifier, fresh: Int = 0) = AskBeforeOpening { Blocks(source, modifier, fresh) }

/** A link's text can hide where it leads, and its address can carry something away: the whole address is shown first, unless the text is the address. */
@Composable
private fun AskBeforeOpening(content: @Composable () -> Unit) {
    val browser = LocalUriHandler.current
    var asked by remember { mutableStateOf<String?>(null) }
    val view = LocalView.current
    val asking = remember(browser, view) {
        object : UriHandler {
            override fun openUri(uri: String) {
                view.feel(Tap.Press)
                if (uri.startsWith(HIDDEN)) asked = uri.removePrefix(HIDDEN) else runCatching { browser.openUri(uri) }
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides asking, content)
    asked?.let { url -> LinkSheet(url) { asked = null } }
}

/** Shows the whole address before it is opened. */
@Composable
internal fun LinkSheet(url: String, onDismiss: () -> Unit) {
    val browser = LocalUriHandler.current
    PickSheet(t("link.title"), onDismiss) {
        item { Code(url, Modifier.fillMaxWidth(), wrap = true) }
        item {
            OmpButton(t("link.open"), { onDismiss(); runCatching { browser.openUri(url) } }, Modifier.padding(top = space12))
            OmpButton(t("ai.cancel"), onDismiss, kind = ButtonKind.Text)
        }
    }
}

@Composable
private fun Blocks(source: String, modifier: Modifier, fresh: Int) {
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
                is Block.Table -> Table(block, spaced, fading)
            }
        }
    }
}

private val TableColumnMax = 220.dp

/**
 * Columns take their natural width up to [TableColumnMax] and share any room left over; a wider table scrolls.
 * The children are one face per row, for its divider and spoken text, and then the cells row by row.
 */
@Composable
private fun Table(table: Block.Table, modifier: Modifier, fresh: Int) {
    val colors = colors
    val columns = table.aligns.size
    val rows = table.rows.size + 1
    val cells = remember(table, colors, fresh) {
        val source = ArrayList<String>(rows * columns)
        source.addAll(table.header)
        table.rows.forEach { source.addAll(it) }
        // The newest text is at the end, so the fade is spent from the last cell backwards.
        var left = fresh
        val out = arrayOfNulls<AnnotatedString>(source.size)
        for (i in source.indices.reversed()) {
            val text = inline(source[i], colors, left, if (i < columns) colors.ink2 else colors.ink)
            left = maxOf(0, left - text.length)
            out[i] = text
        }
        out.map { it!! }
    }
    Layout(
        content = {
            repeat(rows) { row ->
                val spoken = (0 until columns).joinToString(", ") {
                    if (row == 0) cells[it].text else "${cells[it].text}: ${cells[row * columns + it].text}"
                }
                Spacer(
                    Modifier.semantics(mergeDescendants = true) { contentDescription = spoken }
                        .drawBehind { if (row > 0) drawRect(colors.line, size = Size(size.width, 1.dp.toPx())) },
                )
            }
            cells.forEachIndexed { i, text ->
                val column = i % columns
                // The row already speaks the text; a link stays reachable on its own.
                val semantics = if (text.hasLinkAnnotations(0, text.length)) Modifier else Modifier.clearAndSetSemantics {}
                Text(
                    text,
                    semantics.padding(
                        start = if (column == 0) 0.dp else space8,
                        end = if (column == columns - 1) 0.dp else space8,
                        top = space8,
                        bottom = space8,
                    ),
                    color = if (i < columns) colors.ink2 else colors.ink,
                    textAlign = when (table.aligns[column]) {
                        Block.Align.Start -> TextAlign.Start
                        Block.Align.Center -> TextAlign.Center
                        Block.Align.End -> TextAlign.End
                    },
                    style = if (i < columns) Type.captionStrong else Type.body,
                )
            }
        },
        // The scroll keeps the minimum width, which tells the layout how much room there is to fill.
        modifier = modifier.fillMaxWidth().sideScroll(),
    ) { measurables, constraints ->
        val cap = TableColumnMax.roundToPx()
        val widths = IntArray(columns)
        for (i in cells.indices) {
            val column = i % columns
            widths[column] = maxOf(widths[column], minOf(cap, measurables[rows + i].maxIntrinsicWidth(Constraints.Infinity)))
        }
        var width = widths.sum()
        val spare = constraints.minWidth - width
        if (spare > 0) {
            for (column in 0 until columns) widths[column] += spare / columns + if (column < spare % columns) 1 else 0
            width = constraints.minWidth
        }
        val heights = IntArray(rows)
        val placed = Array(cells.size) { i ->
            measurables[rows + i].measure(Constraints.fixedWidth(widths[i % columns]))
                .also { heights[i / columns] = maxOf(heights[i / columns], it.height) }
        }
        val faces = Array(rows) { measurables[it].measure(Constraints.fixed(width, heights[it])) }
        layout(width, heights.sum()) {
            var y = 0
            for (row in 0 until rows) {
                faces[row].placeRelative(0, y)
                var x = 0
                for (column in 0 until columns) {
                    placed[row * columns + column].placeRelative(x, y)
                    x += widths[column]
                }
                y += heights[row]
            }
        }
    }
}

/** [color] is the face under the text: the pane inside a card, a card on the pane. */
@Composable
fun Code(text: String, modifier: Modifier = Modifier, wrap: Boolean = false, color: Color = colors.pane) = Text(
    text,
    modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(color)
        .then(if (wrap) Modifier else Modifier.sideScroll())
        .padding(horizontal = space12, vertical = space8),
    style = Type.code,
    softWrap = wrap,
)
