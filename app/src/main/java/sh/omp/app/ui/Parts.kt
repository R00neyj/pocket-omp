package sh.omp.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The one press, hover and focus look of docs/design/components/states.md, coloured by the content colour
 * in effect where the modifier is applied. The focus ring lies outside [shape], so do not clip before this.
 */
@Composable
fun Modifier.pressable(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    shape: Shape,
    role: Role? = null,
    tap: Tap = LocalTap.current,
): Modifier = combinedClickable(
    interactionSource = null,
    indication = PressIndication(shape),
    enabled = enabled,
    role = role,
    onLongClick = onLongClick,
    onClick = withHaptic(tap, onClick),
).then(if (enabled) Modifier else Modifier.refusing())

private data class PressIndication(val shape: Shape) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource, shape)
}

private class PressNode(private val source: InteractionSource, private val shape: Shape) :
    Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val cover = Animatable(0f)
    private var goal = 0f
    private var fade: Job? = null
    private var presses = 0
    private var hovered = false
    private var focused = false

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect {
                when (it) {
                    is PressInteraction.Press -> presses++
                    is PressInteraction.Release, is PressInteraction.Cancel -> presses--
                    is HoverInteraction.Enter -> hovered = true
                    is HoverInteraction.Exit -> hovered = false
                    is FocusInteraction.Focus -> focused = true
                    is FocusInteraction.Unfocus -> focused = false
                }
                invalidateDraw()
                val target = if (presses > 0) 0.12f else if (hovered) 0.06f else 0f
                if (target != goal) {
                    goal = target
                    val pressed = presses > 0
                    // Started in place and one at a time: a quick tap's press and release must not overtake each other.
                    fade?.cancel()
                    fade = launch(start = CoroutineStart.UNDISPATCHED) {
                        // A press shows at once; everything else fades over "quick" (motion.md).
                        if (pressed) cover.snapTo(target) else cover.animateTo(target, tween(100, easing = LinearEasing))
                        invalidateDraw()
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val alpha = cover.value
        if (alpha > 0f) {
            drawOutline(shape.createOutline(size, layoutDirection, this), currentValueOf(LocalContentColor), alpha)
        }
        if (focused) {
            val width = 2.dp.toPx()
            // The stroke is centred: a 2dp gap plus half of the 2dp ring.
            val out = 3.dp.toPx()
            val ring = when (val outline = shape.createOutline(size, layoutDirection, this)) {
                is Outline.Rounded -> outline.roundRect.let {
                    fun CornerRadius.grow() = CornerRadius(x + out, y + out)
                    Outline.Rounded(
                        RoundRect(
                            it.left - out, it.top - out, it.right + out, it.bottom + out,
                            it.topLeftCornerRadius.grow(), it.topRightCornerRadius.grow(),
                            it.bottomRightCornerRadius.grow(), it.bottomLeftCornerRadius.grow(),
                        ),
                    )
                }
                else -> Outline.Rectangle(outline.bounds.inflate(out))
            }
            drawOutline(ring, currentValueOf(LocalColors).ompfill, style = Stroke(width))
        }
    }
}

enum class ButtonKind { Primary, Quiet, Text, Stop }

/** For rows inside a card: the pressed look reaches 8dp past the text on both sides. */
val RowShape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        Outline.Rounded(RoundRect(-space8.toPx(), 0f, size.width + space8.toPx(), size.height, CornerRadius(12.dp.toPx())))
    }
}

private val ButtonShape = RoundedCornerShape(12.dp)

// The mockup sets buttons on a 20px line, so two lines still fit the 44dp height.
private val ButtonStyle = Type.bodyStrong.copy(lineHeight = 20.sp, textAlign = TextAlign.Center)
private val TextButtonStyle = ButtonStyle.copy(fontWeight = FontWeight.Medium)

private fun buttonStyle(kind: ButtonKind) = if (kind == ButtonKind.Text) TextButtonStyle else ButtonStyle

/** Fills the width it is given, except [ButtonKind.Stop], which is 80dp wide. The touch area grows to 48dp by itself. */
@Composable
fun OmpButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    enabled: Boolean = true,
    /** Beside the text, where a picture is read faster than the word (docs/design/components/button.md). */
    icon: ImageVector? = null,
    /** The English under a word from a language pack. Apart from it, so that no long word can push it out of sight. */
    original: String? = null,
) {
    val c = colors
    val background = when {
        !enabled -> c.raised
        kind == ButtonKind.Primary -> c.ink
        kind == ButtonKind.Quiet -> c.raised
        kind == ButtonKind.Stop -> c.red
        else -> Color.Transparent
    }
    val content = when {
        !enabled -> c.ink3
        kind == ButtonKind.Quiet -> c.ink
        kind == ButtonKind.Text -> c.ink2
        else -> c.pane
    }
    CompositionLocalProvider(LocalContentColor provides content) {
        Box(
            modifier
                .then(if (kind == ButtonKind.Stop) Modifier.width(80.dp) else Modifier.fillMaxWidth())
                .heightIn(min = 44.dp)
                .background(background, ButtonShape)
                .pressable(onClick, enabled = enabled, shape = ButtonShape, role = Role.Button)
                .padding(horizontal = space8),
            contentAlignment = Alignment.Center,
        ) {
            if (original != null) Column(Modifier.padding(vertical = space4), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text, style = buttonStyle(kind), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(original, style = Type.caption.copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else if (icon == null) Text(text, style = buttonStyle(kind), maxLines = 2, overflow = TextOverflow.Ellipsis)
            else Row(horizontalArrangement = Arrangement.spacedBy(space8), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(18.dp))
                Text(text, Modifier.weight(1f, fill = false), style = buttonStyle(kind), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun OmpIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
    enabled: Boolean = true,
) = OmpIconButton(rememberVectorPainter(icon), label, onClick, modifier, solid, enabled)

/** A 36dp circle with a 22dp icon in a 48dp touch area; a long press shows [label]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmpIconButton(
    icon: Painter,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
    enabled: Boolean = true,
) {
    val c = colors
    val content = when {
        !enabled -> c.ink3
        solid -> c.pane
        else -> LocalContentColor.current
    }
    val tooltip = rememberTooltipState()
    val scope = rememberCoroutineScope()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = tooltip,
        modifier = modifier,
        enableUserInput = false,
    ) {
        CompositionLocalProvider(LocalContentColor provides content) {
            Box(
                Modifier
                    .minimumInteractiveComponentSize()
                    .size(36.dp)
                    .then(if (solid) Modifier.background(if (enabled) c.ink else c.raised, CircleShape) else Modifier)
                    .pressable(
                        onClick,
                        onLongClick = { scope.launch { tooltip.show() } },
                        enabled = enabled,
                        shape = CircleShape,
                        role = Role.Button,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, label, Modifier.size(22.dp))
            }
        }
    }
}

/**
 * Two equal-width buttons, [start] the one that steps back and [end] the one that goes on. They stack,
 * [end] on top, when either label would need more than two lines.
 */
@Composable
fun Pair(
    start: String,
    onStart: () -> Unit,
    end: String,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
    startKind: ButtonKind = ButtonKind.Quiet,
    endKind: ButtonKind = ButtonKind.Primary,
    endEnabled: Boolean = true,
    startOriginal: String? = null,
    endOriginal: String? = null,
) {
    val measurer = rememberTextMeasurer()
    Layout(
        content = {
            OmpButton(start, onStart, kind = startKind, original = startOriginal)
            OmpButton(end, onEnd, kind = endKind, enabled = endEnabled, original = endOriginal)
        },
        modifier = modifier,
    ) { (first, second), constraints ->
        val gap = space8.roundToPx()
        val width = constraints.maxWidth
        val half = (width - gap) / 2
        val room = Constraints(maxWidth = (half - 2 * space8.roundToPx()).coerceAtLeast(0))
        fun fits(text: String, kind: ButtonKind) =
            measurer.measure(text, buttonStyle(kind), constraints = room).lineCount <= 2
        if (fits(start, startKind) && fits(end, endKind)) {
            val height = maxOf(first.maxIntrinsicHeight(half), second.maxIntrinsicHeight(half))
            val cell = Constraints.fixed(half, height)
            val left = first.measure(cell)
            val right = second.measure(cell)
            layout(width, height) {
                left.placeRelative(0, 0)
                right.placeRelative(width - half, 0)
            }
        } else {
            val cell = Constraints(minWidth = width, maxWidth = width)
            val top = second.measure(cell)
            val bottom = first.measure(cell)
            layout(width, top.height + gap + bottom.height) {
                top.placeRelative(0, 0)
                bottom.placeRelative(0, top.height + gap)
            }
        }
    }
}

/** True inside a card face: a field there takes the pane colour, elsewhere the card colour. */
val LocalOnCard = compositionLocalOf { false }

/** A card that holds rows, which bring their own room above and below. */
@Composable
internal fun RowCard(content: @Composable ColumnScope.() -> Unit) = CompositionLocalProvider(LocalOnCard provides true) {
    Column(Modifier.fillMaxWidth().background(colors.card, RoundedCornerShape(16.dp)).padding(horizontal = space12, vertical = space4), content = content)
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = CompositionLocalProvider(LocalOnCard provides true) {
    Column(
        modifier.background(colors.card, RoundedCornerShape(16.dp)).padding(space12),
        verticalArrangement = Arrangement.spacedBy(space4),
        content = content,
    )
}
