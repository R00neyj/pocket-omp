package sh.omp.app.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import sh.omp.app.i18n.t
import java.text.Normalizer

private const val INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
private const val VOWELS_AND_FINALS = 21 * 28
/** Two initials are in nearly every conversation. */
private const val INITIALS_IN_TALK = 3

/** The words of a typed search. Case and spaces in what is searched do not count, and Korean is found by its initial consonants too. */
internal class Words(query: String) {
    private val words = nfc(query).lowercase().split(Regex("\\s+")).filter(String::isNotEmpty)

    /** Too little to look for in whole conversations. */
    val short = words.sumOf { it.length } < 2

    /** Whether every word is in one of [names], such as a title and a project. */
    fun inNames(vararg names: String?): Boolean {
        val searched = names.mapNotNull { it?.let(::nfc) }
        return words.all { word -> searched.any { next(it, word, 0, talk = false) != null } }
    }

    /** Whether every word is in [text], a message. Initials count only from three on and at the start of a word. */
    fun inTalk(text: String): Boolean = words.isNotEmpty() && words.all { next(text, it, 0, talk = true) != null }

    /** Every place in [text] where a word stands, in order. */
    fun places(text: String, talk: Boolean): List<IntRange> = words.flatMap { word ->
        generateSequence(next(text, word, 0, talk)) { next(text, word, it.last + 1, talk) }.toList()
    }.sortedBy { it.first }

    private fun next(text: String, word: String, from: Int, talk: Boolean): IntRange? {
        val initials = word.any { it in INITIALS }
        if (talk && initials && word.length < INITIALS_IN_TALK) return null
        for (start in from until text.length) {
            if (!same(word[0], text[start])) continue
            if (talk && initials && start > 0 && text[start - 1].isLetterOrDigit()) continue
            var at = start + 1
            var matched = 1
            while (matched < word.length && at < text.length) {
                val c = text[at]
                if (c == '\n') break
                if (!c.isWhitespace()) {
                    if (!same(word[matched], c)) break
                    matched++
                }
                at++
            }
            if (matched == word.length) return start until at
        }
        return null
    }

    private fun same(typed: Char, c: Char) =
        typed == c.lowercaseChar() || c in '가'..'힣' && INITIALS[(c - '가') / VOWELS_AND_FINALS] == typed

    private companion object {
        /** Names from a Mac come with their jamo apart. */
        fun nfc(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
    }
}

/** [text] with the found places as if gone over with a marker. */
internal fun AnnotatedString.marked(words: Words, colors: Colors, talk: Boolean): AnnotatedString {
    val places = words.places(text, talk)
    if (places.isEmpty()) return this
    val pen = SpanStyle(color = colors.ink, background = colors.mark)
    return AnnotatedString.Builder(this).apply { places.forEach { addStyle(pen, it.first, it.last + 1) } }.toAnnotatedString()
}

/** A search carried into a conversation. */
internal class Find(val query: String) {
    val words = Words(query)

    /** The starts of the lines with a match, newest first as the list is; null until looked for. */
    var found by mutableStateOf<List<Int>?>(null)
    /** Which of [found] is shown. */
    var at by mutableIntStateOf(0)
    val line get() = found?.getOrNull(at)

    /** Where matches stand in the line shown, as distances from the top of the window. */
    val spots = LinkedHashSet<() -> Float?>()

    /** Puts the first match of the line shown a third down [list], whose layout runs from the bottom up. */
    suspend fun reach(list: LazyListState, top: Float) {
        val spot = spots.mapNotNull { it() }.minOrNull() ?: return
        list.scrollBy(list.layoutInfo.viewportSize.height / 3f - (spot - top))
    }
}

internal val LocalFind = staticCompositionLocalOf<Find?> { null }
/** Whether this is the line the search shows now. */
internal val LocalFindHere = staticCompositionLocalOf { false }

/** A text of a conversation, marked where a search found something. */
@Composable
internal fun TalkText(
    text: AnnotatedString, modifier: Modifier = Modifier, style: TextStyle, color: Color = Color.Unspecified, softWrap: Boolean = true,
    // Code that does not wrap must not get an ellipsis: that cuts all its lines but the first.
    maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Clip, onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    val find = LocalFind.current
    val formulas = formulas(text, style)
    if (find == null) return Text(text, modifier, style = style, color = color, softWrap = softWrap, maxLines = maxLines, overflow = overflow, inlineContent = formulas, onTextLayout = onTextLayout)
    val colors = colors
    val shown = remember(text, find, colors) { text.marked(find.words, colors, talk = true) }
    val first = remember(text, find) { find.words.places(text.text, talk = true).firstOrNull()?.first }
    if (first != null && LocalFindHere.current) {
        val laid = remember { arrayOfNulls<Any>(2) }
        DisposableEffect(find, first) {
            val spot = {
                val at = laid[0] as LayoutCoordinates?
                val layout = laid[1] as TextLayoutResult?
                if (at?.isAttached == true && layout != null && first < layout.layoutInput.text.length) at.positionInRoot().y + layout.getBoundingBox(first).top else null
            }
            find.spots += spot
            onDispose { find.spots -= spot }
        }
        return Text(
            shown, modifier.onGloballyPositioned { laid[0] = it }, style = style, color = color, softWrap = softWrap, maxLines = maxLines, overflow = overflow, inlineContent = formulas,
            onTextLayout = { laid[1] = it; onTextLayout(it) },
        )
    }
    Text(shown, modifier, style = style, color = color, softWrap = softWrap, maxLines = maxLines, overflow = overflow, inlineContent = formulas, onTextLayout = onTextLayout)
}

/** Under the title while a search is shown: which match, the way to the others, and the end of it. */
@Composable
internal fun FindBar(find: Find, onClose: () -> Unit) = Row(Modifier.fillMaxWidth().padding(start = space16, end = space4), verticalAlignment = Alignment.CenterVertically) {
    val count = find.found?.size ?: 0
    Text("‘${find.query}’", Modifier.weight(1f), style = Type.caption, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (count > 0) {
        Text("${count - find.at}/$count", Modifier.padding(horizontal = space8), style = Type.captionNumber, color = colors.ink3, softWrap = false)
        OmpIconButton(Icons.Outlined.ExpandLess, t("find.older"), { find.at++ }, enabled = find.at < count - 1)
        OmpIconButton(Icons.Outlined.ExpandMore, t("find.newer"), { find.at-- }, enabled = find.at > 0)
    }
    OmpIconButton(Icons.Outlined.Close, t("find.close"), onClose)
}
