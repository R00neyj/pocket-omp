package sh.omp.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import sh.omp.app.env.InstallException
import sh.omp.app.env.PackageIndex
import sh.omp.app.env.PrefixRewriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

class PackagesTest {
    /** Returns a few bytes per read, so matches straddle reads. */
    private class Trickle(bytes: ByteArray, private val step: Int) : InputStream() {
        private val source = ByteArrayInputStream(bytes)
        override fun read() = source.read()
        override fun read(b: ByteArray, off: Int, len: Int) = source.read(b, off, minOf(len, step))
    }

    @Test
    fun rewritesPathsAcrossReadBoundariesAndKeepsLength() {
        val text = "#!/data/data/com.termux/files/usr/bin/sh\u0000data/data/data/com.termuxdata/data/com.termu"
        val expected = "#!/data/data/sh.omp.app/files/usr/bin/sh\u0000data/data/data/sh.omp.appdata/data/com.termu"
        for (step in 1..50) {
            val out = ByteArrayOutputStream()
            PrefixRewriter.copy(Trickle(text.toByteArray(), step), out)
            assertArrayEquals("step $step", expected.toByteArray(), out.toByteArray())
        }
    }

    private fun index(text: String) = PackageIndex.parse(text.trimIndent().reader().buffered(), "https://host/")

    private fun entry(name: String, extra: String) =
        "Package: $name\nVersion: 1\nFilename: ./$name.deb\nSize: 1\nSHA256: AB\n$extra\n"

    @Test
    fun ordersDependenciesFirstAndResolvesProvidersAndCycles() {
        val index = index(
            entry("app", "Depends: libssl (>= 3) | other, virtual\n") + "\n" + entry("libssl", "Depends: app\n") + "\n" + entry("real", "Provides: virtual (= 2)\n"),
        )
        assertEquals(listOf("libssl", "real", "app"), index.closure(listOf("app")).map { it.name })
        assertEquals("https://host/app.deb", index["app"]!!.url)
    }

    @Test
    fun missingDependencyFailsTheInstall() {
        assertThrows(InstallException::class.java) { index(entry("app", "Depends: gone\n")).closure(listOf("app")) }
    }

    @Test
    fun aSecondRepositoryAddsPackagesButReplacesNone() {
        val own = PackageIndex.parse((entry("bash", "") + "\n" + entry("omp", "Provides: curl\n")).reader().buffered(), "https://other/")
        val merged = index(entry("bash", "") + "\n" + entry("curl", "")) + own
        assertEquals("https://host/bash.deb", merged["bash"]!!.url)
        assertEquals("https://host/curl.deb", merged["curl"]!!.url)
        assertEquals("https://other/omp.deb", merged["omp"]!!.url)
    }
}
