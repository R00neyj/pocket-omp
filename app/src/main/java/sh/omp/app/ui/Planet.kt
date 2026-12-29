package sh.omp.app.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.delay

enum class PlanetState { Idle, Run, Wait }

internal const val HERO_ROWS = 70
internal const val MINI_CELLS = 28
internal const val HERO_CELL_DP = 2
private const val DUST = 130
private const val SPREAD_SECONDS = .8

/** Cell colours in the order dark, mid, bright, rim. */
internal class PlanetPalette(val ground: Int, val dust: Int, val idle: IntArray, val run: IntArray, val wait: IntArray) {
    fun of(state: PlanetState) = when (state) {
        PlanetState.Idle -> idle
        PlanetState.Run -> run
        PlanetState.Wait -> wait
    }
}

private fun colors(vararg rgb: Long) = IntArray(rgb.size) { (0xFF000000 or rgb[it]).toInt() }

private val DarkPlanet = PlanetPalette(
    0xFF0B0B0D.toInt(), 0xFFF4F4F6.toInt(),
    colors(0x17171B, 0x3B3B44, 0x96969F, 0xD6D6DE),
    colors(0x062A2E, 0x0B6F78, 0x2FD3DC, 0x8EA2FF),
    colors(0x3D0830, 0xA3247F, 0xFF62CF, 0x7FA0FF),
)
private val LightPlanet = PlanetPalette(
    0xFFF5F6F8.toInt(), 0xFF101116.toInt(),
    colors(0xE8E9EE, 0xC3C5CE, 0x62656F, 0x3B3D46),
    colors(0xDCF3F4, 0x8FD3D8, 0x006D76, 0x4059E0),
    colors(0xFDE4F5, 0xF3A3DC, 0xCD1AA5, 0x5B45E0),
)

internal fun planetPalette(light: Boolean) = if (light) LightPlanet else DarkPlanet

/** Same value as `hash` in docs/design/index.html: Int multiplication is Math.imul. */
internal fun hash(x: Int, y: Int, z: Int = 0): Double {
    var n = (x * 374761393) xor (y * 668265263) xor (z * 1274126177)
    n = (n xor (n ushr 13)) * 1103515245
    return ((n xor (n ushr 16)).toLong() and 0xFFFFFFFFL) / 4294967296.0
}

/** The planet's animation state and pixel renderer. */
class Planet(val hero: Boolean) {
    private var shown = false
    private var state = PlanetState.Idle
    private var from = PlanetState.Idle
    private var progress = 1.0
    private var grain = 0.0
    private var drift = 0.0
    private var spin = 0.0
    private val dust = if (hero) DoubleArray(DUST * 3) { i ->
        val n = i / 3
        when (i % 3) {
            0 -> hash(n, 1)
            1 -> hash(n, 2)
            else -> .4 + hash(n, 3)
        }
    } else DoubleArray(0)

    /** Where the hub laid the hero out, so that the launch animation can end on the same pixels. */
    internal var topInRoot = 0f

    val rows get() = if (hero) HERO_ROWS else MINI_CELLS
    val spreading get() = progress < 1

    /** The first state appears at once; later ones spread over the old colour when [animate] is true. */
    fun show(next: PlanetState, animate: Boolean) {
        if (shown && next != state) {
            from = state
            progress = if (animate) 0.0 else 1.0
        } else if (!animate) {
            progress = 1.0
        }
        state = next
        shown = true
    }

    fun step(seconds: Double) {
        // Re-rolls per second, dust speed, spin speed.
        when (state) {
            PlanetState.Idle -> grain += .05 * seconds
            PlanetState.Run -> { grain += .9 * seconds; drift += seconds; spin += seconds }
            PlanetState.Wait -> { grain += .25 * seconds; drift += .15 * seconds; spin += .1 * seconds }
        }
        progress = min(1.0, progress + seconds / SPREAD_SECONDS)
    }

    /** Writes [width] x [rows] ARGB cells. A mini planet is always [MINI_CELLS] wide. */
    fun render(pixels: IntArray, width: Int, light: Boolean) {
        val palette = planetPalette(light)
        if (hero) renderHero(pixels, width, palette) else renderMini(pixels, palette)
    }

    // Every cell draws a new value at its own moment, so the planet never blinks as a whole.
    private fun roll(x: Int, y: Int, salt: Int) = hash(x, y, salt + 8 * floor(grain + hash(x, y, 99)).toInt())

    private fun tone(x: Int, y: Int, light: Double, edge: Double, colors: IntArray, ground: Int): Int = when {
        edge > roll(x, y, 3) -> colors[3]
        light > roll(x, y, 1) -> colors[2]
        light * .9 > roll(x, y, 2) -> colors[1]
        light * 1.2 + .02 > roll(x, y, 4) -> colors[0]
        else -> ground
    }

    private fun rim(x: Int, width: Int): Double {
        val dx = x - width * .6
        return 44 + dx * dx / (width * 3.2)
    }

    private fun ease(t: Double): Double {
        val c = t.coerceIn(0.0, 1.0)
        return c * c * (3 - 2 * c)
    }

    // Dots thin out towards the status bar and the title, so no horizontal cut shows.
    private fun keep(x: Int, y: Int) = min(ease((y - 13) / 20.0), ease((HERO_ROWS - 2 - y) / 26.0)) > hash(x, y, 5)

    private fun renderHero(pixels: IntArray, width: Int, palette: PlanetPalette) {
        val next = palette.of(state)
        val before = palette.of(from)
        for (x in 0 until width) {
            val rim = rim(x, width)
            for (y in 0 until HERO_ROWS) {
                val i = y * width + x
                val d = rim - y
                if (d < 0 || !keep(x, y)) {
                    pixels[i] = palette.ground
                    continue
                }
                // The new colour spreads outwards from the rim along a dithered edge.
                val colors = if (progress * 130 > d + hash(x, y, 7) * 45) next else before
                val light = .62 * exp(-d / 15)
                val edge = if (d < 1.3) 1.0 else .7 * exp(-d / 2.4)
                pixels[i] = tone(x, y, light, edge, colors, palette.ground)
            }
        }
        for (i in 0 until DUST * 3 step 3) {
            val t = (dust[i + 1] + drift * dust[i + 2] * .07) % 1
            val x = floor((dust[i] + drift * .004) % 1 * width).toInt()
            val y = floor(rim(x, width) + 1 + t * t * 30).toInt()
            if (y < HERO_ROWS && 1 - t > hash(x, y, 6) * .9 && keep(x, y)) pixels[y * width + x] = palette.dust
        }
        renderLogo(pixels, width, palette)
    }

    /** Cell of the small logo that belongs to a point of the logo, both given as fractions. */
    internal fun logoCell(width: Int, x: Double, y: Double): Int =
        (logoTop(width) + (y * SMALL_LOGO_H).toInt()) * width + (width - SMALL_LOGO_W) / 2 + (x * SMALL_LOGO_W).toInt()

    /** The logo stands on the horizon. */
    private fun logoTop(width: Int) = rim(width / 2, width).toInt() - SMALL_LOGO_H + 1

    private fun renderLogo(pixels: IntArray, width: Int, palette: PlanetPalette) {
        if (width < SMALL_LOGO_W + 2 * HALO) return
        val left = (width - SMALL_LOGO_W) / 2
        val top = logoTop(width)
        for (y in -HALO until SMALL_LOGO_H) for (x in -HALO until SMALL_LOGO_W + HALO) {
            val i = (top + y) * width + left + x
            if (isLogo(x, y)) {
                val step = ((x.toDouble() / SMALL_LOGO_W + y.toDouble() / SMALL_LOGO_H) * 4).toInt() / 7.0
                pixels[i] = logoColor(step, palette === LightPlanet)
            } else if (y < SMALL_LOGO_H - 1) {
                // The dots keep a little distance, or the logo would drown in them.
                val near = (-1..1).any { dy -> (-1..1).any { dx -> isLogo(x + dx, y + dy) } }
                val around = near || (-HALO..HALO).any { dy -> (-HALO..HALO).any { dx -> isLogo(x + dx, y + dy) } } && hash(x, y, 30) < .6
                if (around) pixels[i] = palette.ground
            }
        }
    }

    private fun isLogo(x: Int, y: Int): Boolean {
        if (x !in 0 until SMALL_LOGO_W || y !in 0 until SMALL_LOGO_H) return false
        val mark = LOGO[y / SMALL_BLOCK / 2][x / SMALL_BLOCK]
        return mark == '█' || mark == '▒' && (x + y) % 2 == 0
    }

    private fun renderMini(pixels: IntArray, palette: PlanetPalette) {
        val next = palette.of(state)
        val before = palette.of(from)
        for (y in 0 until MINI_CELLS) for (x in 0 until MINI_CELLS) {
            val i = y * MINI_CELLS + x
            val nx = (x - 13.5) / 13.5
            val ny = (y - 13.5) / 13.5
            val r = nx * nx + ny * ny
            if (r > 1) {
                pixels[i] = 0
                continue
            }
            val nz = sqrt(1 - r)
            val light = (-.55 * nx - .55 * ny + .62 * nz).coerceAtLeast(0.0)
            val colors = if (progress > hash(x, y, 7)) next else before
            // The pattern is fixed to the sphere's longitude, so it turns with it.
            val lon = floor((atan2(nx, nz) + spin * .8) * 9).toInt()
            val lat = floor(asin(ny) * 9).toInt()
            val v = light * 1.15 - .1 + (hash(lon, lat, 4) - .5) * .55
            pixels[i] = when {
                r > .86 && light > .45 -> colors[3]
                v > hash(x, y, 1) -> colors[2]
                v * 1.4 + .3 > hash(x, y, 2) -> colors[1]
                else -> colors[0]
            }
        }
    }
}

private const val SMALL_BLOCK = 2
private const val SMALL_LOGO_W = 12 * SMALL_BLOCK
private const val SMALL_LOGO_H = 10 * SMALL_BLOCK
private const val HALO = 3

/** The one large planet: the hub draws it and the launch animation ends on it. */
val heroPlanet = Planet(hero = true)

/** A reused bitmap of one pixel per cell. */
internal class PixelFrame {
    var pixels = IntArray(0)
        private set
    var width = 0
        private set
    var height = 0
        private set
    private var bitmap: Bitmap? = null
    private var image: ImageBitmap? = null

    fun resize(width: Int, height: Int) {
        if (width == this.width && height == this.height) return
        this.width = width
        this.height = height
        pixels = IntArray(width * height)
        val next = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap = next
        image = next.asImageBitmap()
    }

    /** Uploads [pixels] and draws each as a [cell] px square, the first row at [top] px. */
    fun draw(scope: DrawScope, cell: Float, top: Float) {
        val image = image ?: return
        bitmap?.setPixels(pixels, 0, width, 0, 0, width, height)
        with(scope) {
            translate(top = top) {
                // Scaling the canvas, not a rounded destination size, keeps cell edges equal for any bitmap size.
                scale(cell, Offset.Zero) {
                    drawImage(image, dstSize = IntSize(width, height), filterQuality = FilterQuality.None)
                }
            }
        }
    }
}

@Composable
fun HeroPlanet(state: PlanetState, light: Boolean, modifier: Modifier = Modifier) = PlanetCanvas(
    heroPlanet, state, light,
    modifier.fillMaxWidth().height(140.dp).onGloballyPositioned { heroPlanet.topInRoot = it.positionInRoot().y },
)

@Composable
fun MiniPlanet(state: PlanetState, light: Boolean, modifier: Modifier = Modifier) {
    val planet = remember { Planet(hero = false).apply { show(state, animate = false) } }
    PlanetCanvas(planet, state, light, modifier.size(MINI_CELLS.dp))
}

@Composable
private fun PlanetCanvas(planet: Planet, state: PlanetState, light: Boolean, modifier: Modifier) {
    val frame = remember { PixelFrame() }
    // Read only while drawing, so a new frame redraws the canvas without recomposing anything.
    val tick = remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(planet, state, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val animate = ValueAnimator.areAnimatorsEnabled()
            planet.show(state, animate)
            tick.intValue++
            if (!animate) return@repeatOnLifecycle
            var last = System.nanoTime()
            while (true) {
                delay(if (planet.spreading) 1000L / 24 else 1000L / 8)
                val now = System.nanoTime()
                planet.step(min(.2, (now - last) / 1e9))
                last = now
                tick.intValue++
            }
        }
    }
    Spacer(
        modifier.clipToBounds().drawBehind {
            tick.intValue
            val cell = if (planet.hero) HERO_CELL_DP.dp.toPx() else 1.dp.toPx()
            val width = if (planet.hero) ceil(size.width / cell).toInt() else MINI_CELLS
            if (width > 0) {
                frame.resize(width, planet.rows)
                planet.render(frame.pixels, width, light)
                frame.draw(this, cell, 0f)
            }
        },
    )
}
