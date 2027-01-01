package sh.omp.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import sh.omp.app.i18n.t

/** omp keeps a title in a slot of fixed size; this many UTF-16 units fit it in any script. */
private const val MAX_SESSION_NAME = 50

private enum class Step { Actions, Rename, Delete }

/** What a long press on a session opens. One sheet at a time: each choice takes the place of the panel. */
@Composable
internal fun SessionSheets(session: HubState.Done, onClose: () -> Unit) {
    var step by rememberSaveable(session.key) { mutableStateOf(Step.Actions) }
    when (step) {
        Step.Actions -> PickSheet(session.title, onClose) {
            if (session.rename != null) item { Action(Icons.Outlined.Edit, t("session.rename")) { step = Step.Rename } }
            session.archive?.let { archive ->
                item { Action(if (session.archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive, t(if (session.archived) "session.unarchive" else "session.archive")) { onClose(); archive() } }
            }
            if (session.delete != null) item { Action(Icons.Outlined.DeleteOutline, t("session.delete")) { step = Step.Delete } }
        }
        Step.Rename -> RenameSession(session.title, onClose) { session.rename?.invoke(it) }
        Step.Delete -> DeleteSession(session.title, onClose) { session.delete?.invoke() }
    }
}

@Composable
private fun Action(icon: ImageVector, name: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().pressable(onClick, shape = RoundedCornerShape(12.dp), role = Role.Button).heightIn(min = 48.dp).padding(horizontal = space12, vertical = space8),
    Arrangement.spacedBy(space12), Alignment.CenterVertically,
) {
    Icon(icon, null, Modifier.size(22.dp), tint = colors.ink2)
    Text(name, style = Type.body, color = colors.ink)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RenameSession(title: String, onDismiss: () -> Unit, onRename: (String) -> Unit) = ModalBottomSheet(
    onDismiss, sheetState = feltSheetState(),
    containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
) {
    var text by rememberSaveable { mutableStateOf(title) }
    val name = text.trim()
    val long = name.length > MAX_SESSION_NAME
    // A lambda, not a local function: references to one compare equal whatever it captured, so the button would keep the first name.
    val save = {
        if (name.isNotEmpty() && !long) {
            onDismiss()
            if (name != title) onRename(name)
        }
    }
    Column(Modifier.fillMaxWidth().imePadding().padding(start = space16, end = space16, bottom = space12), Arrangement.spacedBy(space12)) {
        Text(t("session.rename_title"), Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
        CompositionLocalProvider(LocalOnCard provides true) {
            Field(
                text, { text = it }, t("session.name"),
                help = "${name.length}/$MAX_SESSION_NAME".takeIf { name.length > MAX_SESSION_NAME * 4 / 5 },
                error = if (long) t("session.name_too_long", "max" to MAX_SESSION_NAME) else null,
                onDone = save,
            )
        }
        OmpButton(t("session.save"), save, enabled = name.isNotEmpty() && !long)
    }
}
