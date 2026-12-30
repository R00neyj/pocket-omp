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
internal val CACHE_NAMES = setOf("node_modules", "build", ".gradle", "target", "dist", ".next", "__pycache__", ".venv")

/** [path] is relative to the project, with `/`. */
data class CacheFolder(val path: String, val size: Long)

data class FolderSize(val size: Long, val caches: List<CacheFolder>)

/**
 * The bytes of the files under [root] and of the cache folders in it, without following a link. A cache inside a cache
 * is part of the outer one; nothing in `.git` counts as a cache, since a branch may be called `build`.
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
            if (dir != top && cache == null && repository == null) {
                val name = dir.fileName.toString()
                if (name == ".git") repository = dir
                else if (name in CACHE_NAMES) {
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
 * Deletes the cache folders at [paths] of [project]. Each is looked at again: it must still be a folder with a name of
 * the list, reached without a link. False if one was left.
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
        folder.name in CACHE_NAMES && Files.isDirectory(folder.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            real == top.resolve(path) && real != top && deleteTree(folder)
    }.all { it }
}

/** Empties the folders that hold temporary files, keeping them. A folder that is itself a link is left alone. */
internal fun clearContents(folders: List<File>): Boolean = folders.filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
    .flatMap { it.listFiles().orEmpty().asList() }.map(::deleteTree).all { it }

/** The project folders; a link among them is not one. */
internal fun projectFolders(projects: File): List<File> =
    projects.listFiles().orEmpty().filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
