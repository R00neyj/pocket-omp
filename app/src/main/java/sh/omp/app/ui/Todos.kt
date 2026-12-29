package sh.omp.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.omp.app.acp.PlanStep
import sh.omp.app.i18n.t

/** One line above the composer: how far the agent's own list is, and what it is on. A tap shows all of it. */
@Composable
internal fun Todos(plan: List<PlanStep>) {
    if (plan.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val done = plan.count { it.status == "completed" }
    val now = plan.firstOrNull { it.status == "in_progress" } ?: plan.firstOrNull { it.status != "completed" } ?: return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).pressable({ open = true }, shape = RoundedCornerShape(8.dp), role = Role.Button).heightIn(min = 32.dp),
        Arrangement.spacedBy(space8), Alignment.CenterVertically,
    ) {
        val tint = colors.add
        val track = colors.ink3
        Canvas(Modifier.size(14.dp)) {
            val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
            val box = Size(size.width - stroke.width, size.height - stroke.width)
            val at = Offset(stroke.width / 2, stroke.width / 2)
            drawArc(track.copy(alpha = .35f), 0f, 360f, false, at, box, style = stroke)
            if (done > 0) drawArc(tint, -90f, 360f * done / plan.size, false, at, box, style = stroke)
        }
        Text(now.text, Modifier.weight(1f), style = Type.caption, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("$done/${plan.size}", style = Type.captionNumber, color = colors.ink3, softWrap = false)
    }
    if (open) PickSheet("${t("conversation.todo_list")} $done/${plan.size}", { open = false }) { items(plan) { TodoRow(it) } }
}

@Composable
private fun TodoRow(step: PlanStep) {
    val done = step.status == "completed"
    val now = step.status == "in_progress"
    val said = t(if (done) "hub.section.done" else if (now) "hub.section.running" else "conversation.todo_left")
    val check = colors.add
    val on = colors.card
    val run = colors.run
    val rest = colors.ink3
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { stateDescription = said }.padding(horizontal = space12, vertical = space8),
        Arrangement.spacedBy(space12),
    ) {
        Canvas(Modifier.padding(top = 2.dp).size(16.dp)) {
            val center = Offset(size.width / 2, size.height / 2)
            val ring = Stroke(1.5.dp.toPx())
            when {
                done -> {
                    drawCircle(check)
                    val mark = 1.75.dp.toPx()
                    drawLine(on, Offset(size.width * .28f, size.height * .52f), Offset(size.width * .44f, size.height * .68f), mark, StrokeCap.Round)
                    drawLine(on, Offset(size.width * .44f, size.height * .68f), Offset(size.width * .73f, size.height * .36f), mark, StrokeCap.Round)
                }
                now -> {
                    drawCircle(run, size.width / 2 - ring.width / 2, center, style = ring)
                    drawCircle(run, size.width * .18f, center)
                }
                else -> drawCircle(rest, size.width / 2 - ring.width / 2, center, style = ring)
            }
        }
        Text(
            step.text, Modifier.weight(1f), style = if (now) Type.bodyStrong else Type.body, color = if (done) colors.ink3 else colors.ink,
            textDecoration = if (done) TextDecoration.LineThrough else null,
        )
    }
}
