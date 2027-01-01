package sh.omp.app.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import sh.omp.app.i18n.original
import sh.omp.app.i18n.t

/** A button that decides something, named by [key]. */
@Composable
internal fun DecisionButton(key: String, onClick: () -> Unit, kind: ButtonKind = ButtonKind.Primary, enabled: Boolean = true) =
    OmpButton(t(key), onClick, kind = kind, enabled = enabled, original = original(key))

/** The English under a question a language pack words; nothing in the app's own languages. */
@Composable
internal fun Original(text: String?, modifier: Modifier = Modifier) {
    if (!text.isNullOrBlank()) Text(text, modifier, style = Type.caption, color = colors.ink3)
}
