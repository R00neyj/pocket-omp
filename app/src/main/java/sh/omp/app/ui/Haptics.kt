package sh.omp.app.ui

import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition.PRIMITIVE_CLICK
import android.os.VibrationEffect.Composition.PRIMITIVE_QUICK_FALL
import android.os.VibrationEffect.Composition.PRIMITIVE_QUICK_RISE
import android.os.VibrationEffect.Composition.PRIMITIVE_THUD
import android.os.VibrationEffect.Composition.PRIMITIVE_TICK
import android.os.Vibrator
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.flow.drop

class Beat(val primitive: Int, val strength: Float, val waitMs: Int = 0)

/** What a tap feels like (docs/design/components/states.md). [plain] stands in where the phone cannot play [beats]. */
enum class Tap(val plain: Int, vararg val beats: Beat) {
    /** CLOCK_TICK can hardly be felt on Samsung phones. */
    Press(HapticFeedbackConstants.VIRTUAL_KEY, Beat(PRIMITIVE_CLICK, .8f)),
    On(HapticFeedbackConstants.VIRTUAL_KEY, Beat(PRIMITIVE_TICK, .8f), Beat(PRIMITIVE_CLICK, 1f, 50)),
    Off(HapticFeedbackConstants.VIRTUAL_KEY, Beat(PRIMITIVE_CLICK, 1f), Beat(PRIMITIVE_TICK, .7f, 50)),
    Send(HapticFeedbackConstants.VIRTUAL_KEY, Beat(PRIMITIVE_CLICK, 1f), Beat(PRIMITIVE_QUICK_FALL, .9f)),
    Allow(HapticFeedbackConstants.CONFIRM, Beat(PRIMITIVE_CLICK, .7f), Beat(PRIMITIVE_CLICK, 1f, 90)),
    Stop(HapticFeedbackConstants.CONFIRM, Beat(PRIMITIVE_THUD, 1f)),

    /** The agent's own: opening it, and its answers. Three quick beats felt like a mistake. */
    Agent(HapticFeedbackConstants.VIRTUAL_KEY, Beat(PRIMITIVE_QUICK_RISE, 1f), Beat(PRIMITIVE_CLICK, 1f)),

    // Not taps: what happens by itself while the app is open.
    Reply(HapticFeedbackConstants.VIRTUAL_KEY, Beat(PRIMITIVE_CLICK, .9f), Beat(PRIMITIVE_CLICK, .9f, 130)),
    Ask(HapticFeedbackConstants.CONFIRM, Beat(PRIMITIVE_CLICK, 1f), Beat(PRIMITIVE_THUD, 1f, 60)),
    Fail(HapticFeedbackConstants.REJECT, Beat(PRIMITIVE_CLICK, 1f), Beat(PRIMITIVE_CLICK, 1f, 60)),

    /** A sheet pulled down far enough to close. */
    Edge(HapticFeedbackConstants.CLOCK_TICK, Beat(PRIMITIVE_CLICK, .7f)),

    /** For a tap that may be ignored: the caller vibrates once it counts. */
    None(HapticFeedbackConstants.VIRTUAL_KEY),
}

/** The [Tap] of buttons that do not say their own. */
val LocalTap = staticCompositionLocalOf { Tap.Press }

@Composable
fun withHaptic(tap: Tap = LocalTap.current, onClick: () -> Unit): () -> Unit {
    val view = LocalView.current
    return {
        view.feel(tap)
        onClick()
    }
}

/** Something that cannot be pressed now answers a tap with [Tap.Fail]. */
@Composable
fun Modifier.refusing(): Modifier {
    val view = LocalView.current
    return pointerInput(view) { detectTapGestures { view.feel(Tap.Fail) } }
}

/** [Tap.Fail] each time [wrong] becomes true, but not for what was already wrong when it came on screen. */
@Composable
fun FeelWrong(wrong: Boolean) {
    val view = LocalView.current
    val now by rememberUpdatedState(wrong)
    LaunchedEffect(view) { snapshotFlow { now }.drop(1).collect { if (it) view.feel(Tap.Fail) } }
}

/** Every sheet uses this state: it ticks once letting go would close the sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun feltSheetState(skipPartiallyExpanded: Boolean = true): SheetState {
    @Suppress("DEPRECATION")
    val state = rememberModalBottomSheetState(skipPartiallyExpanded)
    val view = LocalView.current
    LaunchedEffect(state, view) { snapshotFlow { state.targetValue }.drop(1).collect { if (it == SheetValue.Hidden) view.feel(Tap.Edge) } }
    return state
}

/** The phone's own touch vibration setting applies to every [tap]. */
fun View.feel(tap: Tap) {
    if (tap != Tap.None && !play(tap.beats)) performHapticFeedback(tap.plain)
}

private val EFFORT_BEATS = mapOf(
    "minimal" to arrayOf(Beat(PRIMITIVE_CLICK, .35f)),
    "low" to arrayOf(Beat(PRIMITIVE_CLICK, .5f)),
    "medium" to arrayOf(Beat(PRIMITIVE_CLICK, .7f)),
    "high" to arrayOf(Beat(PRIMITIVE_CLICK, 1f)),
    "xhigh" to arrayOf(Beat(PRIMITIVE_CLICK, 1f), Beat(PRIMITIVE_THUD, .7f)),
    "max" to arrayOf(Beat(PRIMITIVE_CLICK, 1f), Beat(PRIMITIVE_THUD, 1f), Beat(PRIMITIVE_THUD, 1f, 40)),
)

/** The stronger the [effort], the stronger the beat; the two strongest leave a tail. "auto" and "off" only tick. */
fun View.feelEffort(effort: String) {
    val beats = EFFORT_BEATS[effort]
    if (beats == null || !play(beats)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
}

/** False when there is nothing the phone can play. */
private fun View.play(beats: Array<out Beat>): Boolean {
    if (beats.isEmpty()) return false
    val vibrator = context.getSystemService(Vibrator::class.java) ?: return false
    if (!vibrator.areAllPrimitivesSupported(*IntArray(beats.size) { beats[it].primitive })) return false
    // Unlike performHapticFeedback, a vibration of our own is not held back by this setting on every version.
    @Suppress("DEPRECATION")
    if (Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return true
    val effect = VibrationEffect.startComposition().apply { for (beat in beats) addPrimitive(beat.primitive, beat.strength, beat.waitMs) }.compose()
    if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
    else @Suppress("DEPRECATION") vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
    return true
}
