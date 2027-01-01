package sh.omp.app.ui

import android.animation.ValueAnimator
import android.graphics.Matrix
import android.graphics.SweepGradient
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/**
 * Runs from 0 to 1 again and again, [millis] a time, while the app is in front. Null when the phone has animations off.
 * A small window over another app is never in front, so it goes on [during] a lesser state. To be read only while drawing. It moves every [step] milliseconds, not with every frame, as it may go on for an hour.
 */
@Composable
internal fun rememberTurn(millis: Long, step: Long = 33, during: Lifecycle.State = Lifecycle.State.RESUMED): FloatState? {
    if (!ValueAnimator.areAnimatorsEnabled()) return null
    val at = remember { mutableFloatStateOf(0f) }
    // A change of speed goes on from where it is.
    val pace by rememberUpdatedState(millis)
    val pause by rememberUpdatedState(step)
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(during) {
            var last = SystemClock.uptimeMillis()
            while (true) {
                delay(pause)
                val now = SystemClock.uptimeMillis()
                at.floatValue = (at.floatValue + (now - last) / pace.toFloat()) % 1f
                last = now
            }
        }
    }
    return at
}

/** The assistant's outline: its two colours go around the row very slowly, in the steps of the planet above it. */
@Composable
internal fun Modifier.turningOutline(corner: Dp, working: Boolean, during: Lifecycle.State = Lifecycle.State.RESUMED): Modifier {
    val turn = rememberTurn(if (working) 20_000 else 60_000, step = if (working) 125 else 500, during)
    val pink = colors.ompfill.toArgb()
    val cyan = colors.run.toArgb()
    return drawWithCache {
        val thick = 2.dp.toPx()
        val shader = SweepGradient(size.width / 2, size.height / 2, intArrayOf(pink, cyan, pink), null)
        val brush = ShaderBrush(shader)
        val matrix = Matrix()
        onDrawWithContent {
            drawContent()
            matrix.setRotate((turn?.floatValue ?: REST) * 360, size.width / 2, size.height / 2)
            // Flattened to the shape of the row. A round one would rush along the short sides and crawl along the long ones.
            matrix.postScale(1f, size.height / size.width, size.width / 2, size.height / 2)
            shader.setLocalMatrix(matrix)
            drawRoundRect(
                brush, Offset(thick / 2, thick / 2), Size(size.width - thick, size.height - thick), CornerRadius(corner.toPx() - thick / 2), style = Stroke(thick),
            )
        }
    }
}

/** Pink at the left and cyan at the right, as the outline was before it turned. */
private const val REST = 0.5f
