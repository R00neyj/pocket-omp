package sh.omp.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** Thins the content out on the side where more of it can be scrolled into view, and only there. */
fun Modifier.sideHint(state: ScrollableState): Modifier = graphicsLayer {
    // A layer of its own is needed only while something fades.
    compositingStrategy = if (state.canScrollForward || state.canScrollBackward) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithContent {
    drawContent()
    val width = 32.dp.toPx().coerceAtMost(size.width / 3)
    if (state.canScrollBackward) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, width), Offset.Zero, Size(width, size.height), blendMode = BlendMode.DstIn)
    if (state.canScrollForward) drawRect(
        Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - width, size.width), Offset(size.width - width, 0f), Size(width, size.height), blendMode = BlendMode.DstIn,
    )
}

/** Sideways scrolling that shows there is more. */
@Composable
fun Modifier.sideScroll(state: ScrollState = rememberScrollState()): Modifier = sideHint(state).horizontalScroll(state)
