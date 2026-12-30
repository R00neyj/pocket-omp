package sh.omp.app

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import sh.omp.app.env.clearCaches
import sh.omp.app.env.clearContents
import sh.omp.app.env.deleteTree
import sh.omp.app.env.measure
import sh.omp.app.env.projectFolders

class DiskTest {
    private val root = createTempDirectory().toFile()
    private val project = File(root, "projects/p").apply { mkdirs() }
    private val outside = File(root, "outside").apply { mkdirs() }

    @After
    fun remove() {
        root.deleteRecursively()
    }

    private fun file(path: String, size: Int = 10, under: File = project) =
        File(under, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size)) }

    private fun link(at: File, to: File) {
        try {
            at.parentFile!!.mkdirs()
            Files.createSymbolicLink(at.toPath(), to.toPath())
        } catch (e: IOException) {
            assumeTrue("links cannot be made here", false)
        } catch (e: UnsupportedOperationException) {
            assumeTrue("links cannot be made here", false)
        }
    }

    @Test
    fun onlyFoldersOfTheListAreCaches() {
        file("app/build/out", 30)
        file("app/build.gradle.kts", 0)
        file("node_modules/a/dist/x", 20)
        file("builds/x")
        file("src/target", 5) // a file, not a folder
        file(".git/refs/heads/build/x")
        val measured = measure(project)
        assertEquals(listOf("app/build" to 30L, "node_modules" to 20L), measured.caches.map { it.path to it.size })
        assertEquals(75L, measured.size)

        assertFalse(clearCaches(project, listOf("builds", "src/target")))
        assertTrue(clearCaches(project, measured.caches.map { it.path }))
        assertFalse(File(project, "app/build").exists())
        assertTrue(File(project, "builds/x").exists())
        assertTrue(File(project, "src/target").exists())
    }

    @Test
    fun outputNamesWithoutTheirToolAreSource() {
        file("src/main/java/com/acme/build/A.java")
        file("docs/dist/a")
        file("target/a")
        file("web/package.json", 0)
        file("web/target/a")
        assertEquals(emptyList<String>(), measure(project).caches.map { it.path })
        assertFalse(clearCaches(project, listOf("src/main/java/com/acme/build", "target", "web/target")))
        assertTrue(File(project, "src/main/java/com/acme/build/A.java").exists())
    }

    @Test
    fun nothingInABareRepositoryIsACache() {
        file("mirror.git/HEAD")
        File(project, "mirror.git/objects").mkdirs()
        file("mirror.git/refs/heads/build/topic")
        file("mirror.git/refs/heads/package.json")
        file("mirror.git/refs/heads/node_modules/topic")
        val measured = measure(project)
        assertEquals(emptyList<String>(), measured.caches.map { it.path })
        assertEquals(40L, measured.size)
        assertFalse(clearCaches(project, listOf("mirror.git/refs/heads/build", "mirror.git/refs/heads/node_modules")))
        assertTrue(File(project, "mirror.git/refs/heads/build/topic").exists())
    }

    @Test
    fun linksAreNeitherMeasuredNorFollowedWhenDeleting() {
        val kept = file("big", 1000, under = outside)
        file("own", 1)
        file("package.json", 0)
        link(File(project, "node_modules"), outside)
        link(File(project, "dist/away"), outside)
        link(File(project, "file"), kept)
        val measured = measure(project)
        assertEquals(1L, measured.size)
        assertEquals(listOf("dist" to 0L), measured.caches.map { it.path to it.size })

        assertFalse(clearCaches(project, listOf("node_modules")))
        assertTrue(clearCaches(project, listOf("dist")))
        assertTrue(kept.exists())
        assertTrue(deleteTree(project))
        assertFalse(project.exists())
        assertTrue(kept.exists())
    }

    @Test
    fun aCacheReachedThroughALinkIsLeftAlone() {
        val kept = file("build/x", under = outside)
        file("build.gradle", 0, under = outside)
        link(File(project, "sub"), outside)
        assertFalse(clearCaches(project, listOf("sub/build")))
        assertTrue(kept.exists())
    }

    @Test
    fun aLinkedFolderIsNotEmptiedNorListed() {
        val kept = file("x", under = outside)
        val tmp = File(root, "tmp")
        link(tmp, outside)
        assertTrue(clearContents(listOf(tmp)))
        link(File(root, "projects/linked"), outside)
        assertEquals(listOf("p"), projectFolders(File(root, "projects")).map { it.name })
        assertTrue(kept.exists())
    }

    @Test
    fun emptyingKeepsTheFolder() {
        val tmp = File(root, "tmp")
        file("a/b", under = tmp)
        assertTrue(clearContents(listOf(tmp, File(root, "missing"))))
        assertEquals(emptyList<String>(), tmp.list()!!.toList())
    }
}
