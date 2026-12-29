package sh.omp.app.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp

/** Shapes are told apart by outline and fill, never by color alone. The rules are in docs/design/components/selection.md. */
enum class Mark { Switch, Check, Radio }

/** Off is an outline in ink3 and on is filled with ink, so both stand out from any face. */
@Composable
fun MarkIcon(mark: Mark, on: Boolean, enabled: Boolean) {
    val ink = if (!enabled) colors.ink3 else if (on) colors.ink else colors.ink3
    val inner = colors.card
    val line = 2.dp
    if (mark == Mark.Switch) Canvas(Modifier.size(48.dp, 28.dp)) {
        val stroke = line.toPx()
        val round = CornerRadius(size.height / 2)
        val middle = size.height / 2
        if (on) drawRoundRect(ink, cornerRadius = round)
        else drawRoundRect(ink, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), round, Stroke(stroke))
        drawCircle(if (on) inner else ink, if (on) 10.dp.toPx() else 8.dp.toPx(), Offset(if (on) size.width - middle else middle, middle))
    } else Canvas(Modifier.size(24.dp)) {
        val stroke = line.toPx()
        val box = 20.dp.toPx()
        val at = (size.width - box) / 2
        val round = CornerRadius(if (mark == Mark.Radio) box / 2 else 6.dp.toPx())
        if (on) drawRoundRect(ink, Offset(at, at), Size(box, box), round)
        else drawRoundRect(ink, Offset(at + stroke / 2, at + stroke / 2), Size(box - stroke, box - stroke), round, Stroke(stroke))
        if (!on) return@Canvas
        if (mark == Mark.Radio) drawCircle(inner, 4.dp.toPx())
        else drawPath(
            Path().apply { moveTo(7.5.dp.toPx(), 12.5.dp.toPx()); lineTo(10.7.dp.toPx(), 15.5.dp.toPx()); lineTo(16.5.dp.toPx(), 9.dp.toPx()) },
            inner, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/** The whole row toggles. When it cannot, [detail] says why. */
@Composable
fun MarkRow(mark: Mark, title: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val view = LocalView.current
    val change = {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onChange(!on)
    }
    val role = when (mark) { Mark.Switch -> Role.Switch; Mark.Check -> Role.Checkbox; Mark.Radio -> Role.RadioButton }
    Row(
        modifier.fillMaxWidth().pressable(change, enabled = enabled, shape = RoundedCornerShape(12.dp), role = role)
            .semantics { toggleableState = ToggleableState(on) }.heightIn(min = 48.dp).padding(vertical = space8),
        Arrangement.spacedBy(space12), Alignment.CenterVertically,
    ) {
        if (mark != Mark.Switch) MarkIcon(mark, on, enabled)
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.body, color = if (enabled) colors.ink else colors.ink3)
            if (!detail.isNullOrBlank()) Text(detail, style = Type.caption, color = colors.ink3)
        }
        if (mark == Mark.Switch) MarkIcon(mark, on, enabled)
    }
}
