package sh.omp.app.ui

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.Canvas
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sh.omp.app.i18n.t

private class Message(val text: String, val action: String?, val millis: Long, val onAction: () -> Unit) {
    /** When it first came on screen. Kept here, so that leaving a page and coming back does not start the time again. */
    var since = 0L
}

/** What [Notice] shows. A new message replaces the one on screen. Not for errors: it goes away by itself. */
@Stable
class Notices {
    private var message by mutableStateOf<Any?>(null)

    fun show(text: String, action: String? = null, millis: Long = if (action == null) 4_000L else 8_000L, onAction: () -> Unit = {}) {
        message = Message(text, action, millis, onAction)
    }

    @Composable
    internal fun Host(modifier: Modifier) {
        val shown = message as Message? ?: return
        val context = LocalContext.current
        LaunchedEffect(shown) {
            val explored = context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
            if (shown.since == 0L) shown.since = SystemClock.elapsedRealtime()
            delay(shown.since + shown.millis * (if (explored) 2 else 1) - SystemClock.elapsedRealtime())
            message = null
        }
        val c = colors
        Row(
            modifier
                .fillMaxWidth()
                .background(c.ink, RoundedCornerShape(12.dp))
                .padding(start = space16, end = if (shown.action == null) space16 else space4)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                shown.text, Modifier.weight(1f).padding(vertical = space12),
                color = c.pane, style = Type.body, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            // OmpButton's text kind is ink2, which is unreadable on an ink face.
            if (shown.action != null) CompositionLocalProvider(LocalContentColor provides c.pane) {
                Box(
                    Modifier
                        .minimumInteractiveComponentSize()
                        .pressable(
                            {
                                message = null
                                shown.onAction()
                            },
                            shape = RoundedCornerShape(12.dp),
                            role = Role.Button,
                        )
                        .padding(horizontal = space12, vertical = space8),
                    contentAlignment = Alignment.Center,
                ) { Text(shown.action, style = Type.bodyStrong, maxLines = 1) }
            }
        }
    }
}

/** The host of the short notices; place it just above the input box or the bottom of the screen. */
@Composable
fun Notice(notices: Notices, modifier: Modifier = Modifier) = notices.Host(modifier)

/** A lasting problem, placed under the top bar so that it pushes the content down. Remove it when solved. */
@Composable
fun Banner(text: String, action: String, onAction: () -> Unit) = Row(
    Modifier.fillMaxWidth().background(colors.card).padding(start = space16, end = space8, top = space8, bottom = space8),
    Arrangement.spacedBy(space8), Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f), style = Type.body)
    OmpButton(action, onAction, Modifier.widthIn(max = 160.dp).width(IntrinsicSize.Max), ButtonKind.Text)
}

/**
 * How much of a whole there is, [share] from 0 to 1, with a tick at each of [marks]. Red when that is a problem. The words
 * beside it say the same, so a screen reader skips it.
 */
@Composable
internal fun ShareBar(share: Float, low: Boolean = false, marks: List<Float> = emptyList()) {
    val track = colors.line
    val fill = if (low) colors.red else colors.ink
    val tick = colors.ink3
    Canvas(Modifier.fillMaxWidth().height(8.dp).clearAndSetSemantics {}) {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = round)
        // A little is still not nothing.
        if (share > 0) drawRoundRect(fill, size = Size((size.width * share.coerceAtMost(1f)).coerceAtLeast(size.height), size.height), cornerRadius = round)
        for (mark in marks) if (mark in 0f..1f) drawRect(tick, Offset(size.width * mark - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
    }
}

/** [fraction] is done over total. The bar keeps its furthest point, so a new job needs its own `key`. */
@Composable
fun ProgressBar(fraction: Float, label: String) {
    var furthest by rememberSaveable { mutableFloatStateOf(0f) }
    // A total of zero gives NaN, which fails the comparison and leaves the bar where it is.
    val shown = if (fraction > furthest) fraction.coerceAtMost(1f) else furthest
    furthest = shown
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(shown) {
        slow = false
        if (shown < 1f) {
            delay(30_000)
            slow = true
        }
    }
    val percent = when {
        shown <= 0f -> 0
        shown >= 1f -> 100
        // The margin keeps 0.29f from reading as 28%.
        else -> (shown * 100 + 0.001f).toInt().coerceIn(1, 99)
    }
    val c = colors
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f) },
        Arrangement.spacedBy(space4),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(space8)) {
            Text(label, Modifier.weight(1f), color = c.ink2, style = Type.caption)
            Text("$percent%", color = c.ink2, style = Type.captionNumber)
        }
        val round = RoundedCornerShape(2.dp)
        Box(Modifier.fillMaxWidth().height(4.dp).background(c.line, round)) {
            Box(Modifier.fillMaxWidth(shown).fillMaxHeight().background(c.ink, round))
        }
        if (slow) Text(t("feedback.slow"), color = c.ink3, style = Type.caption)
    }
}

/** Says what there is none of, in place of a list, with at most one thing to do next. */
@Composable
fun Empty(text: String, action: String? = null, onAction: () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(space24),
    Arrangement.spacedBy(space12), Alignment.CenterHorizontally,
) {
    Text(text, color = colors.ink2, style = Type.body.copy(textAlign = TextAlign.Center))
    if (action != null) OmpButton(action, onAction, Modifier.width(IntrinsicSize.Max), ButtonKind.Quiet)
}
