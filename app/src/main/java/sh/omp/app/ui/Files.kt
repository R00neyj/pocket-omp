package sh.omp.app.ui

import android.graphics.ImageDecoder
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.omp.app.i18n.t
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** The project's folders and files. [start] is what is open at first. */
@Composable
fun Files(root: File, onBack: () -> Unit, start: File = root, onMention: ((File) -> Unit)?) {
    var path by rememberSaveable(root.path) { mutableStateOf(start.path) }
    val current = remember(path) { File(path) }
    val up = { path = current.parentFile!!.path }
    // At the top the system back is the caller's; the arrow does the same thing.
    BackHandler(current != root, up)
    // Going back up finds the list where it was left.
    val kept = rememberSaveableStateHolder()
    Framed(t("files.title"), { if (current != root) up() else onBack() }) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = space16),
            Arrangement.spacedBy(space8), Alignment.CenterVertically,
        ) {
            val inside = current.relativeTo(root).invariantSeparatorsPath
            Text(
                if (inside.isEmpty()) root.name else "${root.name}/$inside", Modifier.weight(1f),
                style = Type.caption, color = colors.ink3, maxLines = 1, overflow = TextOverflow.StartEllipsis,
            )
            if (onMention != null) OmpButton(t("files.mention"), { onMention(current) }, Modifier.width(IntrinsicSize.Max), ButtonKind.Quiet, icon = Icons.Outlined.AlternateEmail)
        }
        kept.SaveableStateProvider(path) {
            if (current.isDirectory) Listing(current) { path = it.path } else FileView(current)
        }
    }
}

internal class FileEntry(val name: String, val directory: Boolean, val size: Long)

/** Hidden ones last; within each group folders first, then by name as the reader's language sorts it. */
internal fun sortEntries(entries: List<FileEntry>, locale: Locale = Locale.getDefault()): List<FileEntry> {
    val collator = Collator.getInstance(locale)
    return entries.map { it to collator.getCollationKey(Normalizer.normalize(it.name, Normalizer.Form.NFC)) }
        .sortedWith(compareBy({ it.first.name.startsWith('.') }, { !it.first.directory }, { it.second }))
        .map { it.first }
}

internal fun fileSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1L shl 20 -> "${bytes shr 10} KB"
    bytes < 1L shl 30 -> "${bytes shr 20} MB"
    else -> "${bytes shr 30} GB"
}

/** Null when the folder cannot be read. */
private class Folder(val entries: List<FileEntry>?)

@Composable
private fun Listing(directory: File, onOpen: (File) -> Unit) {
    val folder by produceState<Folder?>(null, directory) {
        value = withContext(Dispatchers.IO) {
            Folder(directory.listFiles()?.map { FileEntry(it.name, it.isDirectory, it.length()) }?.let { sortEntries(it) })
        }
    }
    val loaded = folder ?: return
    val entries = loaded.entries
    if (entries == null) Empty(t("files.folder_unreadable"))
    else if (entries.isEmpty()) Empty(t("files.empty"))
    else LazyColumn(Modifier.fillMaxSize()) {
        items(entries, key = { it.name }) { entry ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = space16)
                    .pressable({ onOpen(File(directory, entry.name)) }, shape = RowShape, role = Role.Button)
                    .heightIn(min = 48.dp).padding(vertical = space8),
                Arrangement.spacedBy(space12), Alignment.CenterVertically,
            ) {
                Icon(
                    if (entry.directory) Icons.Outlined.Folder else Icons.Outlined.Description,
                    t(if (entry.directory) "files.folder" else "files.file"), Modifier.size(22.dp), tint = colors.ink3,
                )
                Text(
                    entry.name, Modifier.weight(1f), style = Type.body, color = colors.ink,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
                if (!entry.directory) Text(fileSize(entry.size), style = Type.captionNumber, color = colors.ink3)
            }
        }
    }
}

internal sealed interface Content {
    /** [cp949] when the file was not UTF-8. */
    class Source(val blocks: List<Block>, val cp949: Boolean) : Content
    class Lines(val lines: List<String>, val cp949: Boolean) : Content {
        /** The candidates for the longest line, the only ones that need measuring. */
        val widest = widestLines(lines)
    }
    class Picture(val image: ImageBitmap) : Content
    data object Binary : Content
    data object TooLarge : Content
    data object Unreadable : Content
}

private const val MAX_TEXT = 2 shl 20
/** Markdown is parsed whole, so a longer one is read as plain lines. */
private const val MAX_MARKDOWN = 100_000
/** A longer line is shown in pieces: one text of a whole minified file stalls the screen. */
private const val MAX_LINE = 500
private const val MAX_IMAGE_HEIGHT = 8192
private val IMAGES = setOf("png", "jpg", "jpeg", "webp", "gif")

internal fun readContent(file: File): Content = try {
    when {
        !file.isFile -> Content.Unreadable
        file.length() > MAX_TEXT -> {
            val head = ByteArray(8192)
            val read = file.inputStream().use { it.read(head) }
            if ((0 until read).any { head[it] == 0.toByte() }) Content.Binary else Content.TooLarge
        }
        else -> decode(file.readBytes(), file.extension.equals("md", ignoreCase = true))
    }
} catch (_: IOException) {
    Content.Unreadable
}

private fun decode(bytes: ByteArray, markdown: Boolean): Content {
    if (bytes.any { it == 0.toByte() }) return Content.Binary
    fun strict(charset: Charset) = try {
        charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
    val utf8 = strict(Charsets.UTF_8)
    val text = (utf8 ?: strict(Charset.forName("x-windows-949")) ?: return Content.Binary).removePrefix("\uFEFF")
    return if (markdown && text.length <= MAX_MARKDOWN) Content.Source(parseMarkdown(text), utf8 == null)
    else Content.Lines(splitLines(text), utf8 == null)
}

internal fun splitLines(text: String, max: Int = MAX_LINE): List<String> {
    val lines = ArrayList<String>()
    for (line in text.removeSuffix("\n").lineSequence()) {
        var at = 0
        do {
            var end = minOf(at + max, line.length)
            // Not between the halves of a surrogate pair.
            if (end < line.length && line[end - 1].isHighSurrogate()) end--
            lines += line.substring(at, end).removeSuffix("\r")
            at = end
        } while (at < line.length)
    }
    return lines
}

/** The [count] lines likely to be the widest on screen. */
internal fun widestLines(lines: List<String>, count: Int = 5): List<String> {
    // Widest first.
    val kept = ArrayList<String>(count + 1)
    val widths = IntArray(count)
    for (line in lines) {
        var width = 0
        // Hangul and the like are about half again as wide as a code character.
        for (c in line) width += if (c < '\u1100') 2 else 3
        if (kept.size == count && width <= widths[count - 1]) continue
        var at = minOf(kept.size, count - 1)
        while (at > 0 && widths[at - 1] < width) {
            widths[at] = widths[at - 1]
            at--
        }
        widths[at] = width
        kept.add(at, line)
        if (kept.size > count) kept.removeAt(count)
    }
    return kept
}

/** The first frame, no wider than [width] pixels. */
private fun picture(file: File, width: Int): Content = try {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        val scale = minOf(1f, width.toFloat() / info.size.width, MAX_IMAGE_HEIGHT.toFloat() / info.size.height)
        if (scale < 1f) decoder.setTargetSize(
            (info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1),
        )
    }
    Content.Picture(bitmap.asImageBitmap())
} catch (_: IOException) {
    Content.Unreadable
}

@Composable
private fun FileView(file: File) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val width = constraints.maxWidth
    val content by produceState<Content?>(null, file, width) {
        value = withContext(Dispatchers.IO) {
            if (file.extension.lowercase() in IMAGES) picture(file, width) else readContent(file)
        }
    }
    when (val shown = content) {
        null -> {}
        Content.Binary -> Empty(t("files.binary", "size" to fileSize(file.length())))
        Content.TooLarge -> Empty(t("files.too_large", "size" to fileSize(file.length())))
        Content.Unreadable -> Empty(t("files.unreadable"))
        is Content.Picture -> Image(
            shown.image, file.name,
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(space16),
            contentScale = ContentScale.Inside,
        )
        is Content.Source -> SelectionContainer {
            val note: (@Composable () -> Unit)? = if (shown.cp949) ({ Muted(t("files.cp949")) }) else null
            LazyMarkdown(shown.blocks, Modifier.fillMaxSize(), note)
        }
        is Content.Lines -> Column {
            if (shown.cp949) Muted(t("files.cp949"), Modifier.padding(horizontal = space16))
            Lines(shown.lines, shown.widest)
        }
    }
}

/** Only the lines on screen are laid out. They scroll sideways together, as wide as the longest one. */
@Composable
private fun Lines(lines: List<String>, widest: List<String>) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = Type.code.copy(color = colors.ink)
    val view = maxWidth
    val width = remember(lines, density, view) {
        val longest = widest.maxOfOrNull { measurer.measure(it, style, softWrap = false).size.width } ?: 0
        maxOf(view, with(density) { longest.toDp() } + space32)
    }
    SelectionContainer {
        LazyColumn(Modifier.sideScroll().width(width).fillMaxHeight()) {
            items(lines.size) { Text(lines[it], Modifier.padding(horizontal = space16), style = style, softWrap = false) }
        }
    }
}
