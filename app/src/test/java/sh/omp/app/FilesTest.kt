package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sh.omp.app.ui.Content
import sh.omp.app.ui.FileEntry
import sh.omp.app.ui.readContent
import sh.omp.app.ui.sortEntries
import sh.omp.app.ui.splitLines
import sh.omp.app.ui.widestLines
import java.util.Locale

class FilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun read(name: String, bytes: ByteArray) = readContent(folder.newFile(name).apply { writeBytes(bytes) })

    @Test
    fun hiddenOnesComeLastAndFoldersFirst() {
        val entries = listOf(".env" to false, "나.txt" to false, ".git" to true, "src" to true, "가.txt" to false)
            .map { FileEntry(it.first, it.second, 0) }
        assertEquals(listOf("src", "가.txt", "나.txt", ".git", ".env"), sortEntries(entries, Locale.KOREAN).map { it.name })
    }

    @Test
    fun longLinesAreCutWithoutBreakingAPair() {
        assertEquals(listOf("ab", "😀c", "", "d"), splitLines("ab😀c\r\n\nd\n", 3))
        assertEquals(emptyList<String>(), splitLines("").filter { it.isNotEmpty() })
    }

    @Test
    fun theWidestLinesAreKeptWidestFirst() {
        // Two as wide as each other stay in the order of the file.
        assertEquals(listOf("abc", "가가"), widestLines(listOf("a", "abc", "", "가가", "ab"), 2))
        assertEquals(listOf("ab", "c"), widestLines(listOf("c", "ab")))
        assertEquals(emptyList<String>(), widestLines(emptyList()))
    }

    @Test
    fun textThatIsNotUtf8IsReadAsKorean() {
        val content = read("old.txt", "한글".toByteArray(charset("x-windows-949"))) as Content.Lines
        assertTrue(content.cp949)
        assertEquals(listOf("한글"), content.lines)
    }

    @Test
    fun bytesWithZerosAndHugeFilesAreNotShown() {
        assertEquals(Content.Binary, read("a.bin", byteArrayOf(1, 0, 2)))
        assertEquals(Content.TooLarge, read("big.log", ByteArray((2 shl 20) + 1) { 'a'.code.toByte() }))
        assertEquals(Content.Unreadable, readContent(folder.root.resolve("gone")))
    }
}
