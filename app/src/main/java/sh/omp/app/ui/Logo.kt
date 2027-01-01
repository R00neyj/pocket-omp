package sh.omp.app.ui

import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

internal val LOGO = arrayOf("████████████", "   ██  ██   ", "   ██  ██   ", "   ▒▒  ██   ", "       ██   ")

private val DarkStops = intArrayOf(0xF84FCC, 0x9362F4, 0x00DBE4)
private val LightStops = intArrayOf(0xCD1AA5, 0x5B45E0, 0x006D76)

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
