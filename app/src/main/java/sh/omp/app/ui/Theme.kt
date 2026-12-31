package sh.omp.app.ui

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font as PlatformFont
import android.graphics.fonts.FontFamily as PlatformFontFamily
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import sh.omp.app.R

/** Colour tokens of docs/design/foundations/color.md. */
@Immutable
class Colors(
    val pane: Color,
    val card: Color,
    val raised: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val line: Color,
    val omp: Color,
    val ompfill: Color,
    val run: Color,
    val red: Color,
    val add: Color,
    val fire: Color,
    val mark: Color,
    val scrim: Color,
    val isLight: Boolean,
)

val DarkColors = Colors(
    pane = Color(0xFF0B0B0D), card = Color(0xFF18181C), raised = Color(0xFF26262C),
    ink = Color(0xFFF4F4F6), ink2 = Color(0xFFC6C6CC), ink3 = Color(0xFF96969F), line = Color(0xFF2C2C33),
    omp = Color(0xFFFA8CD7), ompfill = Color(0xFFFF62CF), run = Color(0xFF2FD3DC), red = Color(0xFFFF7C6F),
    add = Color(0xFF6FD384), fire = Color(0xFFFF9A3D), mark = Color(0xFF6B5600), scrim = Color.Black.copy(alpha = 0.6f), isLight = false,
)

val LightColors = Colors(
    pane = Color(0xFFF5F6F8), card = Color(0xFFFFFFFF), raised = Color(0xFFE4E6EB),
    ink = Color(0xFF101116), ink2 = Color(0xFF43454E), ink3 = Color(0xFF62656F), line = Color(0xFFDFE1E6),
    omp = Color(0xFFAC0089), ompfill = Color(0xFFCD1AA5), run = Color(0xFF006D76), red = Color(0xFFC4271C),
    add = Color(0xFF1B7337), fire = Color(0xFFB45309), mark = Color(0xFFFFE066), scrim = Color(0xFF101116).copy(alpha = 0.4f), isLight = true,
)

internal val LocalColors = staticCompositionLocalOf { DarkColors }

val colors: Colors
    @Composable @ReadOnlyComposable get() = LocalColors.current

/** Spacing scale of docs/design/foundations/layout.md. */
val space4 = 4.dp
val space8 = 8.dp
val space12 = 12.dp
val space16 = 16.dp
val space24 = 24.dp
val space32 = 32.dp

@OptIn(ExperimentalTextApi::class)
private fun pretendard(weight: FontWeight) =
    Font(R.font.pretendard, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

private val Pretendard = FontFamily(
    pretendard(FontWeight.Normal), pretendard(FontWeight.Medium),
    pretendard(FontWeight.SemiBold), pretendard(FontWeight.Bold),
)

/** JetBrains Mono has no Hangul, so those glyphs continue in Pretendard. */
private object CodeFontLoader : AndroidFont.TypefaceLoader {
    override fun loadBlocking(context: Context, font: AndroidFont): Typeface {
        fun family(id: Int) = PlatformFontFamily.Builder(PlatformFont.Builder(context.resources, id).build()).build()
        return Typeface.CustomFallbackBuilder(family(R.font.jetbrains_mono))
            .addCustomFallback(family(R.font.pretendard))
            .setSystemFallback("monospace")
            .build()
    }

    override suspend fun awaitLoad(context: Context, font: AndroidFont) = loadBlocking(context, font)
}

@OptIn(ExperimentalTextApi::class)
private class CodeFont : AndroidFont(FontLoadingStrategy.Blocking, CodeFontLoader, FontVariation.Settings()) {
    override val weight = FontWeight.Normal
    override val style = FontStyle.Normal
}

private val Mono400 = FontFamily(CodeFont())

private fun style(size: Int, line: Int, weight: FontWeight, family: FontFamily = Pretendard) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    // Korean breaks between words, not between syllables.
    lineBreak = LineBreak.Paragraph.copy(wordBreak = LineBreak.WordBreak.Phrase),
)

/** The four sizes of docs/design/foundations/typography.md. */
object Type {
    val title = style(24, 32, FontWeight.Bold).copy(letterSpacing = (-0.02).em)
    val heading = style(17, 24, FontWeight.SemiBold)
    val body = style(15, 22, FontWeight.Normal)
    val bodyStrong = style(15, 22, FontWeight.SemiBold)
    val caption = style(13, 18, FontWeight.Normal)
    val captionStrong = style(13, 18, FontWeight.SemiBold)

    /** Tabular figures, so that a changing number does not shift its neighbours. */
    val captionNumber = caption.copy(fontFeatureSettings = "tnum")
    val code = style(13, 18, FontWeight.Normal, Mono400).copy(lineBreak = LineBreak.Simple)
}

private val MaterialType = Typography(
    headlineSmall = Type.title,
    titleLarge = Type.heading,
    titleMedium = Type.heading,
    titleSmall = Type.bodyStrong,
    bodyLarge = Type.body,
    bodyMedium = Type.body,
    bodySmall = Type.caption,
    labelLarge = Type.bodyStrong,
    labelMedium = Type.caption,
    labelSmall = Type.caption,
)

private fun materialColors(c: Colors) = (if (c.isLight) lightColorScheme() else darkColorScheme()).copy(
    primary = c.ink, onPrimary = c.pane, primaryContainer = c.raised, onPrimaryContainer = c.ink,
    secondary = c.ink2, onSecondary = c.pane, secondaryContainer = c.raised, onSecondaryContainer = c.ink,
    tertiary = c.run, onTertiary = c.pane,
    background = c.pane, onBackground = c.ink,
    surface = c.pane, onSurface = c.ink, surfaceVariant = c.raised, onSurfaceVariant = c.ink3,
    surfaceTint = Color.Transparent,
    // Menus read surfaceContainer, sheets Low, dialogs High, filled fields Highest.
    surfaceContainerLowest = c.pane, surfaceContainerLow = c.card, surfaceContainer = c.raised,
    surfaceContainerHigh = c.card, surfaceContainerHighest = c.raised,
    outline = c.line, outlineVariant = c.line,
    error = c.red, onError = c.pane,
    scrim = c.scrim,
)

@Composable
fun OmpTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) DarkColors else LightColors
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = colors.isLight
            isAppearanceLightNavigationBars = colors.isLight
        }
    }
    MaterialTheme(colorScheme = materialColors(colors), typography = MaterialType) {
        CompositionLocalProvider(LocalColors provides colors, LocalContentColor provides colors.ink, content = content)
    }
}

// Names used by the screens that predate the design; they go away with those screens.
object Palette {
    val background: Color @Composable @ReadOnlyComposable get() = colors.pane
    val panel: Color @Composable @ReadOnlyComposable get() = colors.card
    val raised: Color @Composable @ReadOnlyComposable get() = colors.raised
    val line: Color @Composable @ReadOnlyComposable get() = colors.line
    val text: Color @Composable @ReadOnlyComposable get() = colors.ink
    val muted: Color @Composable @ReadOnlyComposable get() = colors.ink3
    val accent: Color @Composable @ReadOnlyComposable get() = colors.omp
    val good: Color @Composable @ReadOnlyComposable get() = colors.add
    val bad: Color @Composable @ReadOnlyComposable get() = colors.red
}

val Mono = Type.code

@Composable
fun Panel(modifier: Modifier = Modifier, border: Color = Palette.line, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier = modifier,
    color = colors.card,
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, border),
) { Column(Modifier.padding(space12), content = content) }

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) = Text(text, modifier, color = colors.ink3, style = Type.caption)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = Type.bodyStrong)
