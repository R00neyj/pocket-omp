package sh.omp.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.omp.app.ui.LaunchRenderer
import sh.omp.app.ui.Planet
import sh.omp.app.ui.PlanetState
import sh.omp.app.ui.hash

class PlanetTest {
    private fun running(hero: Boolean = true) = Planet(hero).apply {
        show(PlanetState.Idle, animate = true)
        show(PlanetState.Run, animate = true)
        step(.5)
    }

    private fun frame(planet: Planet, width: Int, light: Boolean = false) =
        IntArray(width * planet.rows).also { planet.render(it, width, light) }

    @Test
    fun hashMatchesJavaScript() {
        assertEquals(0.0, hash(0, 0, 0), 0.0)
        assertEquals(0.264700623229146, hash(1, 2, 3), 1e-15)
        assertEquals(0.3808012113440782, hash(599, 69, 99), 1e-15)
        assertEquals(0.8566949614323676, hash(-7, 130, 28), 1e-15)
    }

    @Test
    fun sameHistoryRendersSamePixels() {
        assertArrayEquals(frame(running(), 192), frame(running(), 192))
        assertArrayEquals(frame(running(hero = false), 28), frame(running(hero = false), 28))
    }

    @Test
    fun launchEndsOnTheHeroPlanet() {
        for (light in listOf(false, true)) {
            val planet = running()
            val width = 192
            val height = 417
            val top = 17
            val launch = IntArray(width * height)
            LaunchRenderer().render(launch, width, height, planet, top, 1.0, 2600, light)
            assertArrayEquals(frame(planet, width, light), launch.copyOfRange(top * width, (top + planet.rows) * width))
        }
    }

    @Test
    fun extremeSizesRender() {
        for ((width, height) in listOf(1 to 1, 600 to 416)) {
            val planet = running()
            frame(planet, width)
            val renderer = LaunchRenderer()
            val pixels = IntArray(width * height)
            for (progress in listOf(0.0, .45, .7, .9, 1.0)) {
                renderer.render(pixels, width, height, planet, 0, progress, 1200, false)
            }
        }
    }
}
