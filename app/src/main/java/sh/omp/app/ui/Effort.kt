package sh.omp.app.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import sh.omp.app.i18n.t
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The steps a tap walks through, weakest first. `off` and `auto` are choices of the slider only. */
private val LADDER = listOf("minimal", "low", "medium", "high", "xhigh", "max")

internal fun ladder(offered: List<String>) = LADDER.filter { it in offered }

/** The step after [current]; from the top, or from anything outside the ladder, back to the first. */
internal fun nextEffort(current: String, offered: List<String>): String? {
    val steps = ladder(offered)
    return steps.getOrNull(steps.indexOf(current) + 1) ?: steps.firstOrNull()
}

/** How much of the ring is drawn. The two strongest are whole. */
private fun fill(effort: String) = when (effort) {
    "minimal" -> 1 / 8f
    "low" -> 1 / 4f
    "medium" -> 1 / 2f
    "high" -> 3 / 4f
    "xhigh", "max" -> 1f
    else -> 0f
}

/** A quarter ring for the weakest, a whole one near the top, and a burning disc at the very top. */
@Composable
fun EffortRing(effort: String, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(fill(effort), tween(200), label = "effort")
    val hot = effort == "xhigh" || effort == "max"
    val ink = if (hot) colors.fire else colors.run
    val track = colors.ink3
    val burning = effort == "max"
    val flicker = if (burning && ValueAnimator.areAnimatorsEnabled()) {
        rememberInfiniteTransition(label = "fire").animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "flicker")
    } else null
    val flame = remember { Path() }
    Canvas(modifier.size(14.dp)) {
        val center = Offset(size.width / 2, size.height / 2)
        if (burning) {
            // Tongues of fire around a full disc; each breathes at its own moment.
            val phase = flicker?.value ?: 0f
            val inner = size.minDimension * .30f
            flame.rewind()
            for (i in 0 until TONGUES * 8) {
                val angle = i / (TONGUES * 8f) * 2 * Math.PI.toFloat()
                val wave = (1 + cos(angle * TONGUES)) / 2
                val breath = .75f + .25f * sin((phase + (i / 8) * .37f) * 2 * Math.PI.toFloat())
                val radius = inner + size.minDimension * .20f * wave * wave * breath
                val x = center.x + radius * sin(angle)
                val y = center.y - radius * cos(angle)
                if (i == 0) flame.moveTo(x, y) else flame.lineTo(x, y)
            }
            flame.close()
            drawPath(flame, ink)
            return@Canvas
        }
        val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
        val inset = stroke.width / 2
        val box = Size(size.width - stroke.width, size.height - stroke.width)
        drawArc(track.copy(alpha = .35f), 0f, 360f, false, Offset(inset, inset), box, style = stroke)
        if (shown > 0) drawArc(ink, -90f, 360 * shown, false, Offset(inset, inset), box, style = stroke)
    }
}

private const val TONGUES = 7

/** Beside the model name: shows the effort and steps to the next one with each tap. A long press opens [onOpen]. */
@Composable
internal fun EffortButton(option: String, offered: List<String>, onPick: (String) -> Unit, onOpen: () -> Unit) {
    // Quick taps must not wait for omp's answer to each one.
    var shown by remember(option) { mutableStateOf(option) }
    val view = LocalView.current
    val name = effort(shown, shown)
    val label = t("option.thought_level")
    Row(
        Modifier.pressable({
            nextEffort(shown, offered)?.let {
                view.feelEffort(it)
                shown = it
                onPick(it)
            }
        }, onLongClick = onOpen, enabled = offered.isNotEmpty(), shape = RoundedCornerShape(8.dp), role = Role.Button, tap = Tap.None)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .heightIn(min = 48.dp).padding(horizontal = space8),
        Arrangement.spacedBy(space8), Alignment.CenterVertically,
    ) {
        EffortRing(shown)
        Text(name, style = Type.caption, color = colors.ink2, softWrap = false)
    }
}

/** Slides through every offered effort. [onPick] is called when the finger lifts. [note] says what a change costs. */
@Composable
internal fun EffortSlider(current: String?, offered: List<String>, note: String?, onPick: (String) -> Unit) {
    if (offered.isEmpty()) return
    val steps = remember(offered) { listOf("auto", "off").filter { it in offered } + ladder(offered) }
    if (steps.isEmpty()) return
    var at by remember(current, steps) { mutableIntStateOf(steps.indexOf(current).coerceAtLeast(0)) }
    val pick by rememberUpdatedState(onPick)
    val view = LocalView.current
    val effort = steps[at]
    val name = effort(effort, effort)
    val label = t("option.thought_level")
    val fraction by animateFloatAsState((at + 1f) / steps.size, tween(120), label = "slide")
    val hot = effort == "xhigh" || effort == "max"
    val end = if (hot) colors.fire else colors.run
    val start = if (hot) colors.ompfill else colors.run.copy(alpha = .55f)
    val track = colors.raised
    val dot = colors.ink3
    fun move(to: Int) {
        if (to == at) return
        at = to
        view.feelEffort(steps[to])
    }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(space8)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(space8), Alignment.CenterVertically) {
            Text(label, style = Type.captionStrong, color = colors.ink3)
            Text(note.orEmpty(), Modifier.weight(1f), style = Type.caption, color = colors.ink3)
            EffortRing(effort)
            Text(name, style = Type.captionStrong, color = colors.ink)
        }
        Canvas(
            Modifier.fillMaxWidth().height(48.dp)
                .semantics {
                    contentDescription = label
                    stateDescription = name
                    progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..(steps.size - 1).toFloat().coerceAtLeast(1f), (steps.size - 2).coerceAtLeast(0))
                    setProgress { value ->
                        move(value.roundToInt().coerceIn(0, steps.size - 1))
                        pick(steps[at])
                        true
                    }
                }
                .pointerInput(steps) {
                    detectTapGestures {
                        move((it.x / size.width * steps.size).toInt().coerceIn(0, steps.size - 1))
                        pick(steps[at])
                    }
                }
                .pointerInput(steps) {
                    detectHorizontalDragGestures(onDragEnd = { pick(steps[at]) }, onDragCancel = { pick(steps[at]) }) { change, _ ->
                        move((change.position.x / size.width * steps.size).toInt().coerceIn(0, steps.size - 1))
                    }
                },
        ) {
            val bar = 24.dp.toPx()
            val top = (size.height - bar) / 2
            val radius = CornerRadius(bar / 2)
            drawRoundRect(track, Offset(0f, top), Size(size.width, bar), radius)
            val filled = (size.width * fraction).coerceAtLeast(bar)
            drawRoundRect(Brush.horizontalGradient(listOf(start, end), 0f, filled), Offset(0f, top), Size(filled, bar), radius)
            for (i in at + 1 until steps.size) drawCircle(dot, 2.dp.toPx(), Offset(size.width * (i + .5f) / steps.size, size.height / 2))
        }
    }
}
