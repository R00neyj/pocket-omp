package sh.omp.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import sh.omp.app.i18n.t
import java.text.Normalizer

private const val INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
private const val VOWELS_AND_FINALS = 21 * 28

/** Case and spaces do not count, and names from a Mac come with their jamo apart. */
private fun folded(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC).filterNot(Char::isWhitespace).lowercase()

private fun initials(text: String) = String(CharArray(text.length) { i ->
    val c = text[i]
    if (c in '가'..'힣') INITIALS[(c - '가') / VOWELS_AND_FINALS] else c
})

/** Whether every word of [query] is in one of [texts]; Korean is found by its initial consonants too. */
internal fun matches(query: String, vararg texts: String?): Boolean {
    val searched = texts.mapNotNull { it?.let(::folded) }
    return query.split(Regex("\\s+")).map(::folded).filter(String::isNotEmpty).all { word ->
        val byInitials = word.any { it in INITIALS }
        searched.any { word in it || byInitials && word in initials(it) }
    }
}

/** Every session of the hub, in its order, to be found by title or project. */
@Composable
internal fun SessionSearch(sessions: List<HubState.Session>, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(sessions, query) { sessions.filter { matches(query, it.title, it.project) } }
    PickSheet(t("hub.search"), onDismiss) {
        searchRow(query) { query = it }
        if (shown.isEmpty()) item { Text(t("field.no_match", "query" to query.trim()), Modifier.padding(space12), style = Type.caption, color = colors.ink3) }
        items(shown, key = { it.key }) {
            Choose(it.title, it.project, null, false) {
                onDismiss()
                it.open()
            }
        }
    }
}
