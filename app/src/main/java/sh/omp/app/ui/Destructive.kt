package sh.omp.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import sh.omp.app.i18n.Language
import sh.omp.app.i18n.t

// What a destructive press does is decided by docs/design/components/feedback.md.

/** One for the whole app, so that the message follows the user from the sheet or page the press was on. */
internal val appNotices = Notices()

private const val UNDO_MILLIS = 5_000L

/**
 * Says that something is gone and offers it back. It is deleted already, so nothing of it runs meanwhile,
 * and the next message simply drops [undo].
 */
internal fun deleted(language: Language, message: String, undo: () -> Unit) =
    appNotices.show(message, language.text("common.undo"), UNDO_MILLIS, undo)

/** The one question before something that is troublesome or impossible to get back; [action] names what the press does. */
@Composable
internal fun ConfirmSheet(title: String, lost: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val cancel = t("ai.cancel")
    PickSheet(title, onDismiss) {
        item {
            Column(Modifier.padding(horizontal = space12), Arrangement.spacedBy(space8)) {
                Text(lost, style = Type.body, color = colors.ink2)
                OmpButton(action, { onDismiss(); onConfirm() })
                OmpButton(cancel, onDismiss, kind = ButtonKind.Text)
            }
        }
    }
}
