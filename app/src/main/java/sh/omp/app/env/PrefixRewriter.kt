package sh.omp.app.env

import sh.omp.app.BuildConfig
import java.io.InputStream
import java.io.OutputStream

/**
 * Relocates Termux files to this app's data directory. Both paths have the same length, so
 * offsets inside ELF files, bytecode and archives stay valid.
 */
object PrefixRewriter {
    const val FROM = "data/data/com.termux"
    const val TO = "data/data/" + BuildConfig.APPLICATION_ID

    private val from = FROM.toByteArray()
    private val to = TO.toByteArray()
    private val skip = IntArray(256) { from.size }.also { table ->
        for (i in 0 until from.size - 1) table[from[i].toInt() and 0xff] = from.size - 1 - i
    }

    init {
        require(from.size == to.size)
    }

    fun text(value: String): String = value.replace(FROM, TO)

    fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(1 shl 18)
        var held = 0
        while (true) {
            val read = input.read(buffer, held, buffer.size - held)
            if (read < 0) break
            val end = held + read
            replace(buffer, end)
            // The tail may hold the start of a match that continues in the next read.
            val keep = minOf(from.size - 1, end)
            output.write(buffer, 0, end - keep)
            System.arraycopy(buffer, end - keep, buffer, 0, keep)
            held = keep
        }
        output.write(buffer, 0, held)
    }

    private fun replace(buffer: ByteArray, end: Int) {
        val last = from.size - 1
        var at = 0
        while (at + last < end) {
            var i = last
            while (i >= 0 && buffer[at + i] == from[i]) i--
            if (i < 0) {
                System.arraycopy(to, 0, buffer, at, to.size)
                at += from.size
            } else {
                at += skip[buffer[at + last].toInt() and 0xff]
            }
        }
    }
}
