package sh.omp.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Palette {
    val background = Color(0xFF0E0F11)
    val panel = Color(0xFF15171A)
    val raised = Color(0xFF1D2024)
    val line = Color(0xFF2A2E33)
    val text = Color(0xFFE6E7E9)
    val muted = Color(0xFF8C939C)
    val accent = Color(0xFFE8A15B)
    val good = Color(0xFF7FBF8E)
    val bad = Color(0xFFE5746B)
}

val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)

@Composable
fun OmpTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Palette.accent, onPrimary = Color.Black,
        secondaryContainer = Palette.raised, onSecondaryContainer = Palette.text,
        background = Palette.background, onBackground = Palette.text,
        surface = Palette.background, onSurface = Palette.text,
        surfaceVariant = Palette.raised, onSurfaceVariant = Palette.muted,
        surfaceContainer = Palette.panel, surfaceContainerLow = Palette.panel, surfaceContainerHigh = Palette.raised,
        outline = Palette.line, outlineVariant = Palette.line, error = Palette.bad,
    ),
    content = content,
)

@Composable
fun Panel(modifier: Modifier = Modifier, border: Color = Palette.line, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier = modifier,
    color = Palette.panel,
    shape = RoundedCornerShape(10.dp),
    border = BorderStroke(1.dp, border),
) { Column(Modifier.padding(12.dp), content = content) }

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) = Text(text, modifier, color = Palette.muted, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Text(text, modifier, fontSize = 15.sp, style = MaterialTheme.typography.titleSmall)
