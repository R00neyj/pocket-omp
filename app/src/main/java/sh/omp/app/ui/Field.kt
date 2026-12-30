package sh.omp.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.omp.app.i18n.t

/** True inside a card face: a field there takes the pane colour, elsewhere the card colour. */
val LocalOnCard = compositionLocalOf { false }

enum class FieldKind { Line, Lines, Secret, Number, Code, CodeLines }

private val FieldShape = RoundedCornerShape(12.dp)

/**
 * A labelled value field of docs/design/components/field.md. A null [onValueChange] makes it read-only, with
 * a copy button. [onDone] is for the last field of a form; without it the keyboard moves on to the next one.
 * The value reaches the caller as typed: trim it when saving.
 */
@Composable
fun Field(
    value: String,
    onValueChange: ((String) -> Unit)?,
    label: String,
    modifier: Modifier = Modifier,
    kind: FieldKind = FieldKind.Line,
    hint: String? = null,
    help: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    onDone: (() -> Unit)? = null,
) {
    val c = colors
    FeelWrong(error != null)
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var revealed by remember { mutableStateOf(false) }
    val secret = kind == FieldKind.Secret
    val code = kind == FieldKind.Code || kind == FieldKind.CodeLines
    val private = secret || code
    val lines = kind == FieldKind.Lines || kind == FieldKind.CodeLines
    val readOnly = onValueChange == null
    val style = (if (code) Type.code else Type.body).copy(color = if (enabled) c.ink else c.ink3)

    val field = @Composable {
        BasicTextField(
            value = value,
            onValueChange = onValueChange ?: {},
            modifier = modifier.fillMaxWidth().focusRequester(focus).semantics {
                if (secret) password()
                if (error != null) error(error)
            },
            enabled = enabled,
            readOnly = readOnly,
            textStyle = style,
            keyboardOptions = KeyboardOptions(
                capitalization = if (private) KeyboardCapitalization.None else KeyboardCapitalization.Unspecified,
                autoCorrectEnabled = if (private) false else null,
                keyboardType = when (kind) {
                    FieldKind.Secret -> KeyboardType.Password
                    FieldKind.Number -> KeyboardType.Number
                    FieldKind.Code -> KeyboardType.Ascii
                    // JSON may hold Hangul, so CodeLines does not force a Latin keyboard.
                    FieldKind.Line, FieldKind.Lines, FieldKind.CodeLines -> KeyboardType.Text
                },
                imeAction = when {
                    lines -> ImeAction.Default
                    onDone != null -> ImeAction.Done
                    else -> ImeAction.Next
                },
            ),
            keyboardActions = if (onDone != null) KeyboardActions(onDone = { onDone() }) else KeyboardActions.Default,
            singleLine = !lines,
            minLines = if (lines) 3 else 1,
            maxLines = if (lines) 8 else 1,
            visualTransformation = if (secret && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
            cursorBrush = SolidColor(c.ink),
            // The label and help are drawn inside the field so that a screen reader reads them as part of it.
            decorationBox = { input ->
                Column(Modifier.fillMaxWidth()) {
                    Text(label, Modifier.padding(bottom = space4), color = c.ink2, style = Type.captionStrong)
                    val border = when {
                        readOnly -> null
                        !enabled -> 1.dp to c.line
                        error != null -> (if (focused) 2.dp else 1.dp) to c.red
                        focused -> 2.dp to c.ink
                        else -> 1.dp to c.ink3
                    }
                    // Lines keep the room for the button, or the text would rewrap when it appears.
                    val button = secret || (readOnly && value.isNotEmpty()) ||
                        (!readOnly && enabled && (lines || (focused && value.isNotEmpty())))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .onFocusChanged {
                                focused = it.hasFocus
                                if (!it.hasFocus) revealed = false
                            }
                            .background(if (LocalOnCard.current) c.pane else c.card, FieldShape)
                            // A border is drawn over the box, so its width never moves the text.
                            .then(if (border != null) Modifier.border(border.first, border.second, FieldShape) else Modifier)
                            .heightIn(min = 48.dp)
                            .padding(start = space12, end = if (button) 0.dp else space12),
                        verticalAlignment = if (lines) Alignment.Top else Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f).padding(vertical = if (lines) space12 else space4)) {
                            if (value.isEmpty() && hint != null) Text(hint, style = style.copy(color = c.ink3))
                            input()
                        }
                        when {
                            !button -> {}
                            readOnly -> OmpIconButton(Icons.Outlined.ContentCopy, t("field.copy"), {
                                context.getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText(label, value))
                            })
                            else -> {
                                if (focused && enabled && value.isNotEmpty()) {
                                    OmpIconButton(Icons.Outlined.Close, t("field.clear"), { onValueChange("") })
                                } else if (lines) {
                                    Box(Modifier.size(48.dp))
                                }
                                if (secret) OmpIconButton(
                                    if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    t(if (revealed) "field.hide" else "field.show"),
                                    {
                                        // Focus first: leaving the field is what hides the value again.
                                        if (!focused) focus.requestFocus()
                                        revealed = !revealed
                                    },
                                    enabled = enabled,
                                )
                            }
                        }
                    }
                    val below = error ?: help
                    if (below != null) {
                        Text(below, Modifier.padding(top = space4), color = if (error != null) c.red else c.ink3, style = Type.caption)
                    }
                }
            },
        )
    }
    if (private) Unlearned(field) else field()
}

/** A search box; [label] is heard by a screen reader only. */
@Composable
fun SearchField(value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier) {
    val c = colors
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        textStyle = Type.body.copy(color = c.ink),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        singleLine = true,
        cursorBrush = SolidColor(c.ink),
        decorationBox = { input ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.hasFocus }
                    .background(if (LocalOnCard.current) c.pane else c.card, FieldShape)
                    .border(if (focused) 2.dp else 1.dp, if (focused) c.ink else c.ink3, FieldShape)
                    .heightIn(min = 48.dp)
                    .padding(start = space12, end = if (value.isEmpty()) space12 else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Search, label, Modifier.padding(end = space8).size(22.dp), tint = c.ink3)
                Box(Modifier.weight(1f).padding(vertical = space4)) {
                    if (value.isEmpty()) Text(label, Modifier.clearAndSetSemantics {}, style = Type.body, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    input()
                }
                if (value.isNotEmpty()) OmpIconButton(Icons.Outlined.Close, t("field.clear"), { onValueChange("") })
            }
        },
    )
}

/** Asks the keyboard not to learn from or suggest for what is typed in [content]; Compose has no option for it. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Unlearned(content: @Composable () -> Unit) = InterceptPlatformTextInput(
    interceptor = { request, next ->
        next.startInputMethod(
            PlatformTextInputMethodRequest { attributes ->
                request.createInputConnection(attributes).also {
                    attributes.imeOptions = attributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    attributes.inputType = attributes.inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
            },
        )
    },
    content = content,
)
