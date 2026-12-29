package sh.omp.app.ui

import android.animation.ValueAnimator
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private const val LAUNCH_MILLIS = 2600
private const val FRAME_MILLIS = 33
private const val CONTENT_AT = .8

internal val LOGO = arrayOf("████████████", "   ██  ██   ", "   ██  ██   ", "   ▒▒  ██   ", "       ██   ")
private const val BLOCK = 6
private const val LOGO_W = 12 * BLOCK
private const val LOGO_H = 10 * BLOCK

/** Logo dots packed as y * LOGO_W + x. */
private val logoCells: IntArray by lazy {
    (0 until LOGO_W * LOGO_H).filter {
        val x = it % LOGO_W
        val y = it / LOGO_W
        val mark = LOGO[y / BLOCK / 2][x / BLOCK]
        mark == '█' || mark == '▒' && hash(x, y, 20) < .5
    }.toIntArray()
}

private val DarkStops = intArrayOf(0xF84FCC, 0x9362F4, 0x00DBE4)
private val LightStops = intArrayOf(0xCD1AA5, 0x5B45E0, 0x006D76)

private fun clamp(v: Double) = v.coerceIn(0.0, 1.0)

private fun mix(from: Int, to: Int, k: Double, shift: Int): Int {
    val a = from shr shift and 0xFF
    val b = to shr shift and 0xFF
    return (a + (b - a) * k).roundToInt() shl shift
}

/** The logo's diagonal gradient at [t] 0..1. */
internal fun logoColor(t: Double, light: Boolean): Int {
    val stops = if (light) LightStops else DarkStops
    val step = t.coerceIn(0.0, 1.0) * 2
    val j = min(1, floor(step).toInt())
    val k = step - j
    return (0xFF shl 24) or mix(stops[j], stops[j + 1], k, 16) or mix(stops[j], stops[j + 1], k, 8) or mix(stops[j], stops[j + 1], k, 0)
}

/** Pure renderer of the logo turning into the hero planet (`drawIntro` without the nebula). */
internal class LaunchRenderer {
    private var end = IntArray(0)
    private var lit = IntArray(0)

    /**
     * Writes [width] x [height] ARGB cells for [progress] 0..1. [ms] drives the stars and
     * [top] is the row where the hero planet begins.
     */
    fun render(pixels: IntArray, width: Int, height: Int, planet: Planet, top: Int, progress: Double, ms: Long, light: Boolean) {
        val palette = planetPalette(light)
        if (end.size != width * HERO_ROWS) {
            end = IntArray(width * HERO_ROWS)
            lit = IntArray(width * HERO_ROWS)
        }
        planet.render(end, width, light)
        var litCount = 0
        for (i in end.indices) if (end[i] != palette.ground) lit[litCount++] = i

        val bottom = top + HERO_ROWS
        val fly = clamp((progress - .56) / .4)
        val formed = clamp((fly - .35) / .65)
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            // Once the content appears, everything below the planet lets it through.
            var color = if (progress > CONTENT_AT && y >= bottom) 0 else palette.ground
            if (hash(x, y, 11) < .005 && hash(x, y, 15) > fly * 1.3) {
                val period = 900 + hash(x, y, 12) * 1800
                if ((ms + hash(x, y, 13) * period) % period < period * .7) {
                    color = if (hash(x, y, 14) < .4) palette.dust else palette.idle[2]
                }
            }
            if (y >= top && y < bottom && formed > hash(x, y - top, 18)) color = end[(y - top) * width + x]
            pixels[i] = color
        }

        val left = floor((width - LOGO_W) / 2.0 + .5).toInt()
        val logoTop = floor((height - LOGO_H) / 2.0 + .5).toInt()
        val turn = clamp(progress / .56)
        val spin = (1 - turn).pow(3) * 2.5
        val shine = turn * 3 % 1
        val strength = (1 - turn).pow(.8)
        val cells = logoCells
        for (n in cells.indices) {
            val x = cells[n] % LOGO_W
            val y = cells[n] / LOGO_W
            val diagonal = (x.toDouble() / LOGO_W + y.toDouble() / LOGO_H) / 2
            val near = clamp(progress / .3 * 1.5 - diagonal * .5)
            if (near <= hash(x, y, 21) * .8 && near < 1) continue
            val away = (1 - near) * (1 - near) * 70
            val sx = left + x + (hash(x, y, 25) - .5) * away
            val sy = logoTop + y + (hash(x, y, 26) - .5) * away
            var f = 0.0
            var target = 0
            var tx = sx
            var ty = sy
            var sway = 0.0
            if (litCount > 0) {
                val t = clamp(fly * 1.45 - hash(x, y, 22) * .45)
                f = t * t * (3 - 2 * t)
                // Some dots stay together as the small logo; the rest become the planet.
                val small = if (hash(n, 1, 23) < .3) planet.logoCell(width, x.toDouble() / LOGO_W, y.toDouble() / LOGO_H) else -1
                target = if (small in end.indices && end[small] != palette.ground) small else lit[floor(hash(n, 0, 23) * litCount).toInt()]
                tx = (target % width).toDouble()
                ty = (top + target / width).toDouble()
                sway = sin(PI * f) * (hash(x, y, 24) - .5) * 40
            }
            val px = floor(sx + (tx - sx) * f + sway + .5).toInt()
            val py = floor(sy + (ty - sy) * f + .5).toInt()
            if (px < 0 || py < 0 || px >= width || py >= height) continue
            pixels[py * width + px] = when {
                f > .8 -> end[target]
                clamp(1 - abs(diagonal - shine) / .18) * strength > hash(x, y, 28) -> palette.dust
                else -> {
                    // Eight colour steps, dithered per dot.
                    logoColor(min(7, floor((diagonal + spin) % 1 * 7 + hash(x, y, 27)).toInt()) / 7.0, light)
                }
            }
        }
    }
}

/**
 * Covers the screen while the logo becomes [planet]. [from] is the progress to start at.
 * [onContent] and [onDone] are each called once; a tap or disabled animations call both at once.
 */
@Composable
fun LaunchOverlay(planet: Planet, from: Float, light: Boolean, onContent: () -> Unit, onDone: () -> Unit) {
    val content by rememberUpdatedState(onContent)
    val done by rememberUpdatedState(onDone)
    val elapsed = remember { mutableLongStateOf(0) }
    val run = remember { LaunchRun() }
    val frame = remember { PixelFrame() }
    val renderer = remember { LaunchRenderer() }

    fun showContent() {
        if (run.contentShown) return
        run.contentShown = true
        content()
    }

    fun finish() {
        if (run.finished) return
        run.finished = true
        showContent()
        done()
    }

    LaunchedEffect(Unit) {
        if (ValueAnimator.areAnimatorsEnabled()) {
            val start = withFrameMillis { it }
            var ms = 0L
            while (!run.finished && from + ms.toDouble() / LAUNCH_MILLIS < 1) {
                ms = withFrameMillis { it } - start
                if (from + ms.toDouble() / LAUNCH_MILLIS > CONTENT_AT) showContent()
                if (ms / FRAME_MILLIS != elapsed.longValue / FRAME_MILLIS) elapsed.longValue = ms
            }
        }
        finish()
    }

    Spacer(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onGloballyPositioned { run.topInRoot = it.positionInRoot().y }
            .pointerInput(Unit) { detectTapGestures { finish() } }
            .drawBehind {
                val ms = elapsed.longValue
                val cell = HERO_CELL_DP.dp.toPx()
                val width = ceil(size.width / cell).toInt()
                val planetTop = planet.topInRoot - run.topInRoot
                // Start the bitmap up to one cell above the screen so planet rows land on the hero's pixels.
                val top = ceil(planetTop / cell).toInt()
                val origin = planetTop - top * cell
                val height = ceil((size.height - origin) / cell).toInt()
                if (width > 0 && height > 0) {
                    frame.resize(width, height)
                    val progress = min(1.0, from + ms.toDouble() / LAUNCH_MILLIS)
                    renderer.render(frame.pixels, width, height, planet, top, progress, ms, light)
                    frame.draw(this, cell, origin)
                }
            },
    )
}

private class LaunchRun {
    var contentShown = false
    var finished = false
    var topInRoot = 0f
}
