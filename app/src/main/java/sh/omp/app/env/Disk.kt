package sh.omp.app.env

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Folders that building or installing makes again. */
private val CACHE_NAMES = setOf("node_modules", ".gradle", ".next", "__pycache__", ".venv")

/** Names that source folders carry too: one is a cache only beside a file of the tool that writes it. */
private val OUTPUT_NAMES = mapOf(
    "build" to listOf(
        "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts", "package.json", "CMakeLists.txt", "pyproject.toml", "setup.py",
    ),
    "dist" to listOf("package.json", "pyproject.toml", "setup.py"),
    "target" to listOf("Cargo.toml", "pom.xml", "build.sbt"),
)

private fun isCache(folder: File): Boolean =
    folder.name in CACHE_NAMES || OUTPUT_NAMES[folder.name]?.any { File(folder.parentFile, it).isFile } == true

/** `.git`, or a bare repository: a branch in either may be called `build`. */
private fun isRepository(folder: File): Boolean =
    folder.name == ".git" || File(folder, "HEAD").isFile && File(folder, "objects").isDirectory && File(folder, "refs").isDirectory

/** [path] is relative to the project, with `/`. */
data class CacheFolder(val path: String, val size: Long)

data class FolderSize(val size: Long, val caches: List<CacheFolder>)

/**
 * The bytes of the files under [root] and of the cache folders in it, without following a link. A cache inside a cache
 * is part of the outer one; nothing in a repository's own folder counts as a cache.
 */
internal fun measure(root: File, check: () -> Unit = {}): FolderSize {
    val top = root.toPath()
    if (!Files.isDirectory(top, LinkOption.NOFOLLOW_LINKS)) return FolderSize(0, emptyList())
    var total = 0L
    var cache: Path? = null
    var inCache = 0L
    var repository: Path? = null
    val caches = ArrayList<CacheFolder>()
    Files.walkFileTree(top, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
            check()
            if (cache == null && repository == null) {
                val folder = dir.toFile()
                if (isRepository(folder)) repository = dir
                else if (dir != top && isCache(folder)) {
                    cache = dir
                    inCache = 0
                }
            }
            return FileVisitResult.CONTINUE
        }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            if (attrs.isRegularFile) {
                total += attrs.size()
                inCache += attrs.size()
            }
            return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (dir == cache) {
                caches += CacheFolder(top.relativize(dir).joinToString("/"), inCache)
                cache = null
            }
            if (dir == repository) repository = null
            return FileVisitResult.CONTINUE
        }
    })
    return FolderSize(total, caches.sortedByDescending { it.size })
}

/** Deletes [root] and what is in it. A link is removed itself and what it points at is left. False if something stays. */
internal fun deleteTree(root: File): Boolean {
    val top = root.toPath()
    if (!Files.exists(top, LinkOption.NOFOLLOW_LINKS)) return true
    var all = true
    fun remove(path: Path) {
        try {
            Files.delete(path)
        } catch (_: IOException) {
            all = false
        }
    }
    Files.walkFileTree(top, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
            // Some package caches are read-only, which keeps their files from being deleted.
            dir.toFile().setWritable(true)
            return FileVisitResult.CONTINUE
        }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            remove(file)
            return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
            all = false
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            remove(dir)
            return FileVisitResult.CONTINUE
        }
    })
    return all
}

/**
 * Deletes the cache folders at [paths] of [project]. Each is looked at again: it must still be a folder that counts as
 * a cache, reached without a link and outside any repository folder. False if one was left.
 */
internal fun clearCaches(project: File, paths: List<String>): Boolean {
    val top = project.toPath().toRealPath()
    return paths.map { path ->
        val folder = File(project, path)
        val real = try {
            folder.toPath().toRealPath()
        } catch (_: IOException) {
            return@map true
        }
        real == top.resolve(path) && real != top && Files.isDirectory(folder.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            isCache(folder) && generateSequence(folder) { it.parentFile.takeUnless { _ -> it == project } }.none(::isRepository) &&
            deleteTree(folder)
    }.all { it }
}

/** Empties the folders that hold temporary files, keeping them. A folder that is itself a link is left alone. */
internal fun clearContents(folders: List<File>): Boolean = folders.filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
    .flatMap { it.listFiles().orEmpty().asList() }.map(::deleteTree).all { it }

/** The project folders; a link among them is not one. */
internal fun projectFolders(projects: File): List<File> =
    projects.listFiles().orEmpty().filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
