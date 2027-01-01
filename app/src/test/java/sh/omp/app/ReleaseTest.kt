package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import sh.omp.app.ui.helperBehind
import sh.omp.app.update.compareVersions
import sh.omp.app.update.Notes
import sh.omp.app.update.parseNotes
import sh.omp.app.update.parseChecksum
import sh.omp.app.update.parseRelease

class ReleaseTest {
    @Test
    fun theHelperIsBehindAnOlderReleaseOrThisApp() {
        assertTrue(helperBehind("0.1.10", "0.1.11", null))
        assertTrue(helperBehind("0.1.10", "0.1.10", "0.1.11"))
        // What was found yesterday may be older than what is installed today.
        assertFalse(helperBehind("0.1.11", "0.1.11", "0.1.10"))
        assertFalse(helperBehind(null, "0.1.11", "0.1.11"))
    }

    private val hash = "a".repeat(64)

    private fun asset(name: String, digest: String? = null) =
        """{"name":"$name","browser_download_url":"https://example.test/$name","size":12${digest?.let { ",\"digest\":\"$it\"" }.orEmpty()}}"""

    private fun release(vararg assets: String, tag: String = "v1.2.0") =
        parseRelease("""{"tag_name":"$tag","assets":[${assets.joinToString(",")}]}""")

    @Test
    fun versionsCompareByNumber() {
        assertTrue(compareVersions("0.10.0", "0.9.9") > 0)
        assertTrue(compareVersions("v1.0.0", "1.0.1") < 0)
        assertEquals(0, compareVersions("v1.0", "1.0.0"))
        assertTrue(compareVersions("19.8.16-1", "19.8.16") > 0)
        assertTrue(compareVersions("1.0.0-rc1", "1.0.0") < 0)
    }

    @Test
    fun releaseWithChecksumFile() {
        val found = release(asset("pocket-omp-1.2.0.apk"), asset("pocket-omp-1.2.0.apk.sha256"))!!
        assertEquals("1.2.0", found.version)
        assertEquals("https://example.test/pocket-omp-1.2.0.apk", found.apkUrl)
        assertEquals("https://example.test/pocket-omp-1.2.0.apk.sha256", found.checksumUrl)
        assertNull(found.sha256)
    }

    @Test
    fun releaseWithDigestOnly() {
        assertEquals(hash, release(asset("pocket-omp-1.2.0.apk", "sha256:$hash"))!!.sha256)
    }

    @Test
    fun releaseThatCannotBeInstalledFrom() {
        assertNull(release())
        assertNull(release(asset("pocket-omp-1.2.0.apk.sha256")))
        assertNull(release(asset("pocket-omp-1.1.0.apk", "sha256:$hash")))
        assertNull(release(asset("pocket-omp-1.2.0.apk")))
        assertNull(release(asset("pocket-omp-nightly.apk", "sha256:$hash"), tag = "nightly"))
        assertNull(parseRelease("""{"message":"Not Found"}"""))
    }

    @Test
    fun notesLeaveOutTheLinkToAllCommits() {
        fun notes(body: String) = parseNotes("""{"tag_name":"v1.2.0","body":$body}""")
        assertEquals(Notes("1.2.0", "## 새 기능\n\n- a"), notes(""""## 새 기능\r\n\r\n- a\r\n\r\n**전체 변경:** https://example.test/compare\r\n""""))
        assertNull(notes(""""**Full Changelog**: https://example.test/compare""""))
        assertNull(notes("null"))
        assertNull(parseNotes("""{"message":"Not Found"}"""))
    }

    @Test
    fun checksumIsTheFirstWordOfTheFile() {
        assertEquals(hash, parseChecksum("${hash.uppercase()}  pocket-omp-1.2.0.apk\n"))
        assertNull(parseChecksum("Not Found"))
    }
}
