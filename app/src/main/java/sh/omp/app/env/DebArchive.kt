package sh.omp.app.env

import sh.omp.app.i18n.say
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/** Where the files of a package go. Paths are relative to the prefix. */
interface DebSink {
    fun directory(path: String)
    fun file(path: String, executable: Boolean, content: InputStream)
    fun symlink(path: String, target: String)
    fun copy(path: String, source: String)
}

object DebArchive {
    private const val ROOT = "${PrefixRewriter.FROM}/files/usr"

    /** Unpacks [deb] into [sink] and returns its relocated postinst script, if it has one. */
    fun unpack(deb: File, sink: DebSink): String? {
        var postinst: String? = null
        var sawData = false
        ArArchiveInputStream(deb.inputStream().buffered(1 shl 16)).use { ar ->
            while (true) {
                val member = ar.nextEntry ?: break
                val name = member.name.trimEnd('/')
                if (name != "control.tar.xz" && name != "data.tar.xz") continue
                val tar = TarArchiveInputStream(XZInputStream(ar))
                if (name == "data.tar.xz") {
                    sawData = true
                    unpackData(tar, sink)
                } else {
                    while (true) {
                        val entry = tar.nextEntry ?: break
                        if (entry.name.removePrefix("./") != "postinst") continue
                        val out = ByteArrayOutputStream()
                        PrefixRewriter.copy(tar, out)
                        postinst = out.toString("UTF-8")
                    }
                }
            }
        }
        if (!sawData) throw InstallException(say("install.format", "name" to deb.name))
        return postinst
    }

    private fun unpackData(tar: TarArchiveInputStream, sink: DebSink) {
        while (true) {
            val entry: TarArchiveEntry = tar.nextEntry ?: break
            val path = relative(entry.name) ?: continue
            when {
                entry.isDirectory -> sink.directory(path)
                entry.isSymbolicLink -> sink.symlink(path, PrefixRewriter.text(entry.linkName))
                // Android denies link(2) to apps.
                entry.isLink -> sink.copy(path, relative(entry.linkName) ?: throw InstallException(say("install.link", "path" to path)))
                entry.isFile -> sink.file(path, entry.mode and 0b001_000_000 != 0, tar)
            }
        }
    }

    /** Path below the prefix; null for the parent directories of the prefix itself. */
    private fun relative(name: String): String? {
        val path = name.removePrefix("./").trimEnd('/')
        if (path.isEmpty() || path == "." || ROOT == path || ROOT.startsWith("$path/")) return null
        val inside = path.removePrefix("$ROOT/")
        if (inside == path || inside.split('/').any { it == ".." }) throw InstallException(say("install.outside", "path" to name))
        return inside
    }
}
