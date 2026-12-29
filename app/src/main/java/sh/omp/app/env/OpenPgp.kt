package sh.omp.app.env

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.SignatureException
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** A version 4 RSA primary key from an OpenPGP key file. */
class OpenPgpKey(val fingerprint: String, val key: PublicKey)

/**
 * The part of OpenPGP (RFC 4880) that apt's `InRelease` needs: cleartext signatures by v4 RSA keys
 * with SHA-256 or SHA-512. Anything else does not verify.
 */
object OpenPgp {
    private const val BEGIN_MESSAGE = "-----BEGIN PGP SIGNED MESSAGE-----"
    private const val BEGIN_SIGNATURE = "-----BEGIN PGP SIGNATURE-----"
    private const val END_SIGNATURE = "-----END PGP SIGNATURE-----"
    private const val SIGNATURE_PACKET = 2
    private const val PUBLIC_KEY_PACKET = 6
    private const val TEXT_SIGNATURE = 1
    private const val RSA = 1

    /** The primary key of a binary (not armored) key file. User ids, subkeys and their signatures are ignored. */
    fun publicKey(file: ByteArray): OpenPgpKey {
        val (tag, body) = packets(file).first()
        require(tag == PUBLIC_KEY_PACKET && body[0].toInt() == 4 && body[5].toInt() == RSA) { "Not a v4 RSA public key" }
        val input = DataInputStream(body.inputStream(6, body.size - 6))
        val spec = RSAPublicKeySpec(mpi(input), mpi(input))
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(byteArrayOf(0x99.toByte(), (body.size shr 8).toByte(), body.size.toByte()))
        val fingerprint = sha1.digest(body).joinToString("") { "%02X".format(it) }
        return OpenPgpKey(fingerprint, KeyFactory.getInstance("RSA").generatePublic(spec))
    }

    /**
     * The signed text of a cleartext signed [message], with `\n` line ends, if one of [keys] signed it.
     * Null otherwise, including when the message is malformed. Text outside the signed block is not returned.
     */
    fun verifyCleartext(message: String, keys: List<OpenPgpKey>): String? = try {
        verify(message.split('\n').map { it.removeSuffix("\r") }, keys)
    } catch (_: Exception) {
        null
    }

    private fun verify(lines: List<String>, keys: List<OpenPgpKey>): String? {
        if (lines.first() != BEGIN_MESSAGE) return null
        val start = lines.indexOf("") + 1
        if (start == 0 || lines.subList(1, start - 1).any { !it.startsWith("Hash: ") }) return null
        val end = start + lines.subList(start, lines.size).indexOf(BEGIN_SIGNATURE)
        if (end < start) return null
        // RFC 4880 7.1: dashes are escaped, trailing blanks and the last line end are not signed.
        val text = lines.subList(start, end).map { it.removePrefix("- ").trimEnd(' ', '\t') }
        val signed = text.joinToString("\r\n").toByteArray()

        val armor = lines.subList(end + 1, lines.size)
        val base64 = armor.subList(armor.indexOf("") + 1, armor.indexOf(END_SIGNATURE))
            .takeWhile { !it.startsWith("=") }.joinToString("")
        val good = packets(Base64.getDecoder().decode(base64))
            .any { (tag, body) -> tag == SIGNATURE_PACKET && signs(body, signed, keys) }
        return if (good) text.joinToString("\n") else null
    }

    private fun signs(packet: ByteArray, signed: ByteArray, keys: List<OpenPgpKey>): Boolean {
        val input = DataInputStream(packet.inputStream())
        if (input.readUnsignedByte() != 4 || input.readUnsignedByte() != TEXT_SIGNATURE || input.readUnsignedByte() != RSA) return false
        val algorithm = when (input.readUnsignedByte()) {
            8 -> "SHA256withRSA"
            10 -> "SHA512withRSA"
            else -> return false
        }
        val hashedEnd = 6 + input.readUnsignedShort()
        input.skipBytes(hashedEnd - 6)
        input.skipBytes(input.readUnsignedShort())
        input.skipBytes(2)
        val value = mpi(input)

        val data = ByteArrayOutputStream(signed.size + hashedEnd + 6).apply {
            write(signed)
            write(packet, 0, hashedEnd)
            write(4)
            write(0xff)
            for (shift in 24 downTo 0 step 8) write(hashedEnd shr shift)
        }.toByteArray()

        return keys.any { key ->
            val length = ((key.key as java.security.interfaces.RSAPublicKey).modulus.bitLength() + 7) / 8
            // An MPI drops leading zero bytes; RSA wants them back.
            val bytes = value.toByteArray().let { if (it.size > length) it.copyOfRange(it.size - length, it.size) else ByteArray(length - it.size) + it }
            try {
                Signature.getInstance(algorithm).run {
                    initVerify(key.key)
                    update(data)
                    verify(bytes)
                }
            } catch (_: SignatureException) {
                false
            }
        }
    }

    private fun mpi(input: DataInputStream): BigInteger {
        val bytes = ByteArray((input.readUnsignedShort() + 7) / 8)
        input.readFully(bytes)
        return BigInteger(1, bytes)
    }

    /** Tag and body of each packet. Partial and indeterminate lengths do not occur in keys or signatures. */
    private fun packets(data: ByteArray): Sequence<Pair<Int, ByteArray>> = sequence {
        val input = DataInputStream(data.inputStream())
        while (input.available() > 0) {
            val head = input.readUnsignedByte()
            require(head and 0x80 != 0) { "Not an OpenPGP packet" }
            val tag: Int
            val length: Int
            if (head and 0x40 != 0) {
                tag = head and 0x3f
                val first = input.readUnsignedByte()
                length = when {
                    first < 192 -> first
                    first < 224 -> ((first - 192) shl 8) + input.readUnsignedByte() + 192
                    first == 255 -> input.readInt()
                    else -> error("Partial packet length")
                }
            } else {
                tag = head shr 2 and 0x0f
                length = when (head and 3) {
                    0 -> input.readUnsignedByte()
                    1 -> input.readUnsignedShort()
                    2 -> input.readInt()
                    else -> error("Indeterminate packet length")
                }
            }
            require(length in 0..input.available()) { "Truncated packet" }
            yield(tag to ByteArray(length).also(input::readFully))
        }
    }
}
