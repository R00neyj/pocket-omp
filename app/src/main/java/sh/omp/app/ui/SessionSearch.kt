package sh.omp.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sh.omp.app.i18n.t

/** Every session of the hub, in its order, to be found by title, project or what was said in it. [onFind] hears of the search a session is opened with. */
@Composable
internal fun SessionSearch(sessions: List<HubState.Session>, texts: SessionTexts?, onFind: (id: String, query: String) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val typed = query.trim()
    val words = remember(typed) { Words(typed) }
    // By session, the text around the place found in it.
    var said by remember(typed) { mutableStateOf(emptyMap<String, String>()) }
    var reading by remember(typed) { mutableStateOf(texts != null && !words.short) }
    LaunchedEffect(typed) {
        if (!reading) return@LaunchedEffect
        delay(300)
        texts!!.search(sessions.mapTo(HashSet()) { it.id }, words).collect { said = said + it }
        reading = false
    }
    val shown = sessions.filter { it.id in said || words.inNames(it.title, it.project) }
    PickSheet(t("hub.search"), onDismiss) {
        searchRow(query) { query = it }
        items(shown, key = { it.key }) {
            Row(it, words, said[it.id]) {
                onDismiss()
                if (typed.isNotEmpty()) onFind(it.id, typed)
                it.open()
            }
        }
        val status = if (reading) "hub.search_reading" else if (shown.isEmpty()) "field.no_match" else null
        if (status != null) item { Text(t(status, "query" to typed), Modifier.padding(space12), style = Type.caption, color = colors.ink3) }
    }
}

@Composable
private fun Row(session: HubState.Session, words: Words, said: String?, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().pressable(onClick, shape = RoundedCornerShape(12.dp), role = Role.Button).heightIn(min = 48.dp).padding(horizontal = space12, vertical = space8),
) {
    val colors = colors
    Text(remember(session.title, words, colors) { AnnotatedString(session.title).marked(words, colors, talk = false) }, style = Type.body, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    session.project?.let { Text(remember(it, words, colors) { AnnotatedString(it).marked(words, colors, talk = false) }, style = Type.caption, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    if (session.archived) Text(t("session.archived"), style = Type.caption, color = colors.ink3)
    if (said != null) Text(remember(said, words, colors) { AnnotatedString(said).marked(words, colors, talk = true) }, style = Type.caption, color = colors.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
