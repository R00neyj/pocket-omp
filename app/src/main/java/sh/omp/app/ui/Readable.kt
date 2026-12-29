package sh.omp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp

private val MaxWidth = 640.dp

/** On tablets and in landscape the app keeps to a column that is easy to read; what reaches its sides, the planet, thins out there. */
@Composable
fun Readable(content: @Composable () -> Unit) {
    val pane = colors.pane
    Box(Modifier.fillMaxSize().background(pane), Alignment.TopCenter) {
        Box(
            Modifier.widthIn(max = MaxWidth).fillMaxSize().drawWithContent {
                drawContent()
                if (size.width < MaxWidth.toPx() - 1) return@drawWithContent
                val fade = space16.toPx()
                drawRect(Brush.horizontalGradient(listOf(pane, pane.copy(alpha = 0f)), 0f, fade), size = Size(fade, size.height))
                drawRect(Brush.horizontalGradient(listOf(pane.copy(alpha = 0f), pane), size.width - fade, size.width), Offset(size.width - fade, 0f), Size(fade, size.height))
            },
        ) { content() }
    }
}
