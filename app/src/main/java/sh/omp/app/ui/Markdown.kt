package sh.omp.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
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
import sh.omp.app.i18n.say
import sh.omp.app.i18n.t

sealed interface Block {
    data class Paragraph(val text: String) : Block
    data class Header(val level: Int, val text: String) : Block
    /** [done] is set for a task that can be ticked off. */
    data class Item(val marker: String, val indent: Int, val text: String, val done: Boolean? = null) : Block

    data class Code(val text: String, val language: String = "") : Block
    /** TeX on lines of its own. */
    data class Math(val text: String) : Block
    /** [kind] is set for GitHub's alerts, such as "warning". */
    data class Quote(val kind: String?, val blocks: List<Block>) : Block
    data object Rule : Block
    data class Details(val summary: String, val blocks: List<Block>) : Block
    data class Footnote(val name: String, val text: String) : Block
    /** Only one on this phone: fetching any other would tell its server that, and what, someone read. */
    data class Picture(val path: String, val alt: String) : Block

    /** [header] and every row have exactly as many cells as [aligns]. */
    data class Table(val header: List<String>, val aligns: List<Align>, val rows: List<List<String>>) : Block

    enum class Align { Start, Center, End }
}

/** The address in a Markdown link. Brackets in it come in pairs, as in the names of Wikipedia's pages. */
internal const val LINKED = "https?://(?:[^()\\s]++|\\([^()\\s]*+\\))++"

private val HEADER = Regex("^(#{1,6})\\s+(.*)")
private val ITEM = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)")
// Not CommonMark on purpose: bold and italics must render with a Korean particle attached (**"결제"**를), and
// `\w` would count Hangul on Android, so italics only refuse ASCII word characters as neighbours.
private val INLINE = Regex("`([^`]+)`|\\*\\*(.+?)\\*\\*|\\[([^\\]]+)]\\(($LINKED)\\)|(?<![A-Za-z0-9_*])\\*([^*\\s][^*]*)\\*(?![A-Za-z0-9_])|<?(https?://$URL_PART+)>?" +
    "|~~(.+?)~~|\\[\\^([^\\]\\s]+)]|!\\[([^\\]]*)]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)" +
    // Formulas. A dollar beside a space, a digit or a word is money or a shell variable. The last form is not GitHub's, but models write it.
    // \x24 is the dollar, which Kotlin would read as the start of a name.
    """|(?<![\\\x24])\x24\x24([^\x24]+)\x24\x24|(?<![\\\x24A-Za-z0-9])\x24`([^`]+)`\x24""" +
    """|(?<![\\\x24A-Za-z0-9])\x24(?![\s\x24])((?:\\.|[^\x24\\\n`])+)(?<!\s)\x24(?![A-Za-z0-9\x24])|\\\((.+?)\\\)""")

/** The TeX of a match of [INLINE], or null when it is something else. */
private fun formula(match: MatchResult): String? = match.groupValues.drop(FORMULA_GROUPS).firstOrNull(String::isNotEmpty)?.trim()?.ifEmpty { null }

private const val FORMULA_GROUPS = 11

/**
 * A Korean particle follows an address without a space, so Hangul ends one, except where a name in it begins.
 * Brackets, pipes and stars end one too: they are Markdown.
 */
internal const val URL_PART = "(?:[A-Za-z0-9\\-._~:/?#@!$&'+,;=%()]|(?<=[/=_\\-+])[가-힣]+)"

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

private fun startsBlock(line: String) = line.trimStart().startsWith("```") || line.trimStart().startsWith(">") || HEADER.containsMatchIn(line) || ITEM.containsMatchIn(line)

/** For one line in a list, where the marks would only be noise. */
internal fun plainText(source: String): String = INLINE.replace(source.lineSequence().mapNotNull(::unmarked).joinToString("\n")) { match ->
    val (code, bold, label, _, italic, _, struck, note, alt, picture) = match.destructured
    if (note.isNotEmpty()) "" else if (picture.isNotEmpty()) alt
    else code.ifEmpty { bold.ifEmpty { label.ifEmpty { italic.ifEmpty { struck.ifEmpty { match.value } } } } }
}

/** Null for a line that only draws something. */
private fun unmarked(line: String): String? {
    if (RULE.matches(line)) return null
    val row = (if (line.trimStart().startsWith("|")) cells(line) else null) ?: return line.replace(LEADING, "")
    return if (row.all(DELIMITER::matches)) null else row.filter(String::isNotBlank).joinToString(" · ")
}

private val LEADING = Regex("^\\s*(#{1,6}\\s+|[-*+]\\s+|>\\s?)")

private val RULE = Regex("^ {0,3}([-*_])(?:\\s*\\1){2,}\\s*$")
private val QUOTE = Regex("^ {0,3}> ?")
private val ALERT = Regex("^\\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)]\\s*$", RegexOption.IGNORE_CASE)
private val TASK = Regex("^\\[([ xX])]\\s+(.*)")
private val FOOTNOTE = Regex("^\\[\\^([^\\]\\s]+)]:\\s*(.*)")
private val PICTURE = Regex("^\\s*!\\[([^\\]]*)]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)\\s*$")
private val SUMMARY = Regex("<summary[^>]*>(.*?)</summary>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val DETAILS = Regex("^\\s*<details[^>]*>", RegexOption.IGNORE_CASE)
private val DETAILS_ANY = Regex("<(/?)details[^>]*>", RegexOption.IGNORE_CASE)
/** Quotes within quotes beyond this are shown as written. */
private const val DEEPEST = 8

fun parseMarkdown(source: String): List<Block> = parse(source, 0)

/**
 * [parseMarkdown] for a text that grows at its end. Nothing after a blank line outside every fence, quote and
 * details can change what stands before it, so that part is parsed once.
 */
internal class StreamingMarkdown {
    private var settled = ""
    private val done = ArrayList<Block>()

    fun blocks(source: String): List<Block> {
        if (!source.startsWith(settled)) {
            settled = ""
            done.clear()
        }
        val tail = source.substring(settled.length)
        var lines = 0
        var count = 0
        val open = parse(tail, 0) { line, blocks ->
            lines = line
            count = blocks
        }
        val all = ArrayList<Block>(done.size + open.size)
        all.addAll(done)
        all.addAll(open)
        if (lines > 0) {
            done.addAll(open.subList(0, count))
            settled = source.substring(0, settled.length + lineStart(tail, lines))
        }
        return all
    }
}

/** Where line [index] of [text] begins, the lines being those of [String.lines]. */
private fun lineStart(text: String, index: Int): Int {
    var at = 0
    repeat(index) {
        while (text[at] != '\n' && text[at] != '\r') at++
        if (text[at] == '\r' && at + 1 < text.length && text[at + 1] == '\n') at++
        at++
    }
    return at
}

/** [settle] hears of each finished blank line at this level: the lines and blocks up to it are final. */
private fun parse(source: String, depth: Int, settle: ((lines: Int, blocks: Int) -> Unit)? = null): List<Block> {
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
            val language = trimmed.drop(fence.length).trim().substringBefore(' ')
            val code = ArrayList<String>()
            // An unclosed fence is one still streaming in.
            while (i < lines.size && !(lines[i].trim().startsWith(fence) && lines[i].trim().all { it == '`' })) code += lines[i++]
            i++
            val text = code.joinToString("\n")
            blocks += if (language.equals("math", ignoreCase = true)) Block.Math(text) else Block.Code(text, language)
            continue
        }
        val mathEnd = if (trimmed.startsWith("$$")) "$$" else if (trimmed.startsWith("\\[")) "\\]" else null
        if (mathEnd != null) {
            // A blank line ends TeX too, so what is not closed by then is only text.
            val body = StringBuilder(trimmed.drop(2))
            var next = i
            while (body.indexOf(mathEnd) < 0 && next < lines.size && lines[next].isNotBlank()) body.append('\n').append(lines[next++])
            val end = body.indexOf(mathEnd)
            if (end >= 0 && body.substring(end + 2).isBlank() && body.substring(0, end).isNotBlank()) {
                flush()
                i = next
                blocks += Block.Math(body.substring(0, end).trim())
                continue
            }
        }
        if (depth < DEEPEST && QUOTE.containsMatchIn(line)) {
            flush()
            val quoted = arrayListOf(line.replace(QUOTE, ""))
            while (i < lines.size && QUOTE.containsMatchIn(lines[i])) quoted += lines[i++].replace(QUOTE, "")
            val kind = ALERT.find(quoted[0])?.groupValues?.get(1)?.lowercase()
            if (kind != null) quoted.removeAt(0)
            blocks += Block.Quote(kind, parse(quoted.joinToString("\n"), depth + 1))
            continue
        }
        if (depth < DEEPEST && DETAILS.containsMatchIn(line)) {
            flush()
            // Without its end it is still streaming in.
            val inside = StringBuilder(line)
            fun opened(text: String) = DETAILS_ANY.findAll(text).sumOf { (if (it.groupValues[1].isEmpty()) 1 else -1).toInt() }
            var open = opened(line)
            while (open > 0 && i < lines.size) {
                open += opened(lines[i])
                inside.append('\n').append(lines[i++])
            }
            val body = inside.replace(DETAILS, "").let { text -> DETAILS_ANY.findAll(text).lastOrNull()?.takeIf { it.groupValues[1] == "/" && open <= 0 }?.let { text.take(it.range.first) + text.drop(it.range.last + 1) } ?: text }
            val summary = SUMMARY.find(body)
            blocks += Block.Details(summary?.groupValues?.get(1)?.trim().orEmpty(), parse(if (summary == null) body else body.removeRange(summary.range), depth + 1))
            continue
        }
        val picture = PICTURE.find(line)
        if (picture != null && "://" !in picture.groupValues[2]) {
            flush()
            blocks += Block.Picture(picture.groupValues[2], picture.groupValues[1])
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
        val note = FOOTNOTE.find(line)
        when {
            line.isBlank() -> {
                flush()
                if (i < lines.size) settle?.invoke(i, blocks.size)
            }
            RULE.matches(line) -> {
                flush()
                blocks += Block.Rule
            }
            note != null -> {
                flush()
                blocks += Block.Footnote(note.groupValues[1], note.groupValues[2])
            }
            header != null -> {
                flush()
                blocks += Block.Header(header.groupValues[1].length, header.groupValues[2])
            }
            item != null -> {
                flush()
                val (space, marker, text) = item.destructured
                val task = TASK.find(text)
                blocks += Block.Item(if (marker[0].isDigit()) marker else "•", space.length / 2, task?.groupValues?.get(2) ?: text, task?.let { it.groupValues[1] != " " })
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
        val (code, bold, label, url, italic, bare, struck, note, alt, picture) = match.destructured
        val formula = formula(match)
        when {
            formula != null -> appendInlineContent(FORMULA + formula, match.value)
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
            struck.isNotEmpty() -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(inline(struck, colors)) }
            note.isNotEmpty() -> withStyle(SpanStyle(color = colors.ink3, fontSize = Type.caption.fontSize)) { append("[$note]") }
            // Never fetched by itself; the address is shown before it is opened.
            picture.startsWith("https://") || picture.startsWith("http://") -> link(picture, alt.ifEmpty { picture })
            picture.isNotEmpty() -> append(alt.ifEmpty { picture })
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
    val markdown = remember { StreamingMarkdown() }
    Blocks(remember(source) { markdown.blocks(source) }, modifier, fresh)
}

/** A long document: only the blocks on screen are composed. */
@Composable
internal fun LazyMarkdown(blocks: List<Block>, modifier: Modifier, header: (@Composable () -> Unit)? = null) = AskBeforeOpening {
    LazyColumn(modifier, contentPadding = PaddingValues(space16)) {
        if (header != null) item { header() }
        items(blocks.size) { BlockView(blocks[it], blocks.getOrNull(it - 1), 0) }
    }
}

@Composable
private fun Blocks(blocks: List<Block>, modifier: Modifier, fresh: Int) {
    Column(modifier) {
        blocks.forEachIndexed { i, block -> BlockView(block, blocks.getOrNull(i - 1), if (i == blocks.lastIndex) fresh else 0) }
    }
}

@Composable
private fun BlockView(block: Block, previous: Block?, fading: Int) {
    val colors = colors
    // 8 between paragraphs, 4 between list lines, and 8 more above a heading; less above one within a part.
    val top = when {
        previous == null -> 0.dp
        block is Block.Item && previous is Block.Item -> space4
        block is Block.Header -> if (block.level < 3) space16 else space12
        else -> space8
    }
    val spaced = Modifier.padding(top = top)
    when (block) {
        is Block.Paragraph -> TalkText(remember(block, colors, fading) { inline(block.text, colors, fading) }, spaced, style = Type.body)
        is Block.Header -> TalkText(
            remember(block, colors, fading) { inline(block.text, colors, fading) }, spaced, style = Type.bodyStrong,
            color = if (block.level < 3) Color.Unspecified else colors.ink2,
        )
        is Block.Item -> Row(Modifier.padding(start = space16 * block.indent, top = top)) {
            // Bullets sit in the 16dp list indent; a longer number widens it.
            if (block.done == null) Text(block.marker, Modifier.widthIn(min = space16).padding(end = space4), color = colors.ink3, style = Type.body)
            else Icon(
                if (block.done) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, t(if (block.done) "markdown.done" else "markdown.open"),
                Modifier.padding(top = 3.dp, end = space8).size(16.dp), tint = colors.ink3,
            )
            TalkText(remember(block, colors, fading) { inline(block.text, colors, fading) }, style = Type.body)
        }
        is Block.Code -> if (block.language.equals("mermaid", ignoreCase = true)) Diagram(block.text, spaced) { CodeBlock(block, spaced) } else CodeBlock(block, spaced)
        is Block.Math -> Formula(block.text, spaced)
        is Block.Quote -> Quote(block, spaced, fading)
        is Block.Details -> Details(block, spaced, fading)
        is Block.Rule -> HorizontalDivider(Modifier.padding(top = top + space4, bottom = space4), color = colors.line)
        is Block.Footnote -> TalkText(
            remember(block, colors) { inline("[^${block.name}] ${block.text}", colors, 0, colors.ink3) }, spaced, style = Type.caption, color = colors.ink3,
        )
        is Block.Picture -> Picture(block.path, block.alt, spaced)
        is Block.Table -> Table(block, spaced, fading)
    }
}

@Composable
private fun CodeBlock(code: Block.Code, modifier: Modifier) = Column(modifier.fillMaxWidth().background(colors.card, RoundedCornerShape(8.dp))) {
    val context = LocalContext.current
    val colors = colors
    Row(Modifier.fillMaxWidth().padding(start = space12), verticalAlignment = Alignment.CenterVertically) {
        Text(code.language, Modifier.weight(1f), style = Type.caption, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        CompositionLocalProvider(LocalContentColor provides colors.ink3) { OmpIconButton(Icons.Outlined.ContentCopy, t("markdown.copy_code"), { copy(context, code.text) }) }
    }
    TalkText(
        remember(code, colors) { highlight(code.text, code.language, colors) },
        Modifier.fillMaxWidth().sideScroll().padding(start = space12, end = space12, bottom = space12), style = Type.code, softWrap = false,
    )
}

@Composable
private fun Quote(quote: Block.Quote, modifier: Modifier, fresh: Int) {
    val colors = colors
    val tint = when (quote.kind) {
        null -> colors.line
        "warning" -> colors.fire
        "caution" -> colors.red
        "tip" -> colors.add
        "important" -> colors.omp
        else -> colors.run
    }
    Column(modifier.fillMaxWidth().drawBehind { drawRect(tint, size = Size(3.dp.toPx(), size.height)) }.padding(start = space16), Arrangement.spacedBy(space4)) {
        if (quote.kind != null) Text(t("markdown.${quote.kind}"), style = Type.captionStrong, color = tint)
        CompositionLocalProvider(LocalContentColor provides if (quote.kind == null) colors.ink2 else colors.ink) { Blocks(quote.blocks, Modifier, fresh) }
    }
}

@Composable
private fun Details(details: Block.Details, modifier: Modifier, fresh: Int) = Column(modifier.fillMaxWidth()) {
    var open by rememberSaveable { mutableStateOf(false) }
    val colors = colors
    Row(
        Modifier.fillMaxWidth().pressable({ open = !open }, shape = RoundedCornerShape(8.dp), role = Role.Button).heightIn(min = 48.dp),
        Arrangement.spacedBy(space8), Alignment.CenterVertically,
    ) {
        Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(16.dp), tint = colors.ink3)
        val summary = details.summary.ifEmpty { t("markdown.details") }
        TalkText(remember(summary, colors) { inline(summary, colors) }, Modifier.weight(1f), style = Type.bodyStrong)
    }
    if (open || LocalFind.current != null) Blocks(details.blocks, Modifier.padding(start = space24), fresh)
}

internal fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("omp", text))
    // From Android 13 on the phone says so itself.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, say("command.copied"), Toast.LENGTH_SHORT).show()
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
                TalkText(
                    text,
                    semantics.padding(
                        start = if (column == 0) 0.dp else space8,
                        end = if (column == columns - 1) 0.dp else space8,
                        top = space8,
                        bottom = space8,
                    ),
                    color = if (i < columns) colors.ink2 else colors.ink,
                    style = (if (i < columns) Type.captionStrong else Type.body).copy(
                        textAlign = when (table.aligns[column]) {
                            Block.Align.Start -> TextAlign.Start
                            Block.Align.Center -> TextAlign.Center
                            Block.Align.End -> TextAlign.End
                        },
                    ),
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
