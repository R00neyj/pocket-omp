package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import sh.omp.app.env.AptRelease
import sh.omp.app.env.InstallException
import sh.omp.app.env.OpenPgp
import sh.omp.app.env.OpenPgpKey
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.time.Instant
import java.util.Base64

class OpenPgpTest {
    private val termux = listOf(OpenPgp.publicKey(File("src/main/assets/keys/termux-autobuilds.gpg").readBytes()))

    /** Downloaded from packages.termux.dev on 2026-12-30. */
    private val real = javaClass.getResource("/termux-InRelease")!!.readText()

    private val pair = generate()
    private val own = listOf(OpenPgpKey("test", pair.public))
    private val now = Instant.parse("2026-06-01T00:00:00Z")
    private val content = "Package: bash\n".toByteArray()

    private fun generate(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun release(extra: String = ""): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        return "Codename: stable\nDate: Fri, 1 May 2026 10:00:00 UTC\n${extra}SHA256:\n $hash ${content.size} main/Packages"
    }

    /** A cleartext signed message as gpg writes it: v4, text signature, RSA with SHA-512. */
    private fun sign(text: String): String {
        val hashed = byteArrayOf(4, 1, 1, 10, 0, 0)
        val signature = Signature.getInstance("SHA512withRSA").run {
            initSign(pair.private)
            update(text.split('\n').joinToString("\r\n") { it.trimEnd() }.toByteArray())
            update(hashed)
            update(byteArrayOf(4, -1, 0, 0, 0, 6))
            sign()
        }
        val body = ByteArrayOutputStream().apply {
            write(hashed)
            write(byteArrayOf(0, 0, 0, 0))
            write(signature.size * 8 shr 8)
            write(signature.size * 8)
            write(signature)
        }.toByteArray()
        val packet = byteArrayOf(0x89.toByte(), (body.size shr 8).toByte(), body.size.toByte()) + body
        val escaped = text.split('\n').joinToString("\n") { if (it.startsWith("-")) "- $it" else it }
        return "-----BEGIN PGP SIGNED MESSAGE-----\nHash: SHA512\n\n$escaped\n-----BEGIN PGP SIGNATURE-----\n\n" +
            "${Base64.getMimeEncoder().encodeToString(packet)}\n-----END PGP SIGNATURE-----\n"
    }

    private fun verify(message: String, notBefore: Instant = Instant.MIN) = AptRelease.verify(message, own, "stable", now, notBefore)

    @Test
    fun theBundledKeyIsTheRecordedOne() {
        assertEquals("CC72CF8BA7DBFA0182877D045A897D96E57CF20C", termux.single().fingerprint)
    }

    @Test
    fun aRealTermuxReleaseVerifies() {
        assertNotNull(OpenPgp.verifyCleartext(real, termux))
        assertNotNull(OpenPgp.verifyCleartext(real.replace("\r\n", "\n").replace("\n", "\r\n"), termux))
    }

    @Test
    fun aChangedByteOrAnUnknownKeyFails() {
        assertNull(OpenPgp.verifyCleartext(real.replaceFirst("Suite: stable", "Suite: stablE"), termux))
        assertNull(OpenPgp.verifyCleartext(real, own))
        assertNull(OpenPgp.verifyCleartext(sign(release()), termux))
        assertThrows(InstallException::class.java) { AptRelease.verify(real, own, "stable", now, Instant.MIN) }
    }

    @Test
    fun textAddedOutsideTheSignedBlockIsNotReturned() {
        assertEquals("- dash\nend", OpenPgp.verifyCleartext(sign("- dash\nend") + "Codename: evil\n", own))
    }

    @Test
    fun aListedFileMustMatchItsSizeAndHash() {
        val release = verify(sign(release()))
        release.check("main/Packages", content)
        assertThrows(IOException::class.java) { release.check("main/Packages", "Package: bisn\n".toByteArray()) }
        assertThrows(IOException::class.java) { release.check("main/Packages", content + 0) }
        assertThrows(InstallException::class.java) { release.check("other/Packages", content) }
    }

    @Test
    fun anExpiredOrOlderReleaseIsRefused() {
        verify(sign(release("Valid-Until: Tue, 2 Jun 2026 00:00:00 UTC\n")), Instant.parse("2026-05-01T10:00:00Z"))
        assertThrows(InstallException::class.java) { verify(sign(release("Valid-Until: Sun, 31 May 2026 00:00:00 UTC\n"))) }
        assertThrows(IOException::class.java) { verify(sign(release()), Instant.parse("2026-05-01T10:00:01Z")) }
    }
}
