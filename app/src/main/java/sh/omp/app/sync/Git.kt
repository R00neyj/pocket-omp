package sh.omp.app.sync

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.TimeUnit
import sh.omp.app.env.deleteTree

/**
 * GitHub's published SSH host keys, pinned. Taken from https://api.github.com/meta and compared with
 * docs.github.com "GitHub's SSH key fingerprints" (2026-12-31).
 */
internal val KNOWN_HOSTS = listOf(
    "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl",
    "ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBEmKSENjQEezOmxkZMy7opKgwFB9nkt5YRrYMjNuG5N87uRgg6CLrbo5wAdT/y6v0mKV0U2w0WZ2YB/++Tpockg=",
    "ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABgQCj7ndNxQowgcQnjshcLrqPEiiphnt+VTTvDP6mHBL9j1aNUkY4Ue1gvwnGLVlOhGeYrnZaMgRK6+PKCUXaDbC7qtbW8gIkhL7aGCsOr/C56SJMy/BCZfxd1nWzAOxSDPgVsmerOBYfNqltV9/hWCqBywINIR+5dIg6JTJ72pcEpEjcYgXkE2YEFXV1JHnsKgbLWNlhScqb2UmyRkQyytRLtL+38TGxkxCflmO+5Z8CSSNY7GidjMIZ7Q4zMjA2n1nGrlTDkzwDCsw+wqFPGQA179cnfGWOWRVruj16z6XyvxvjJwbz0wQZ75XK5tKSb7FNyeIEs4TT4jk+S4dhPeAUC5y+bDYirYgM4GC7uEnztnZyaVWQ7B381AK4Qdrwt51ZqExKbQpTUNn+EjqoTwvqNj4kqx5QUCI0ThS/YkOxJCXmPUWZbhjpCg56i+2aB6CmK2JGhn57K5mj0MNdBXA4/WnwH6XoPWJzK5Nyu2zB3nAZp+S5hpQs+p1vN1/wsjk=",
).joinToString("") { "github.com $it\n" }

/** Only the sync key and the pinned hosts: no user config, no agent, no questions. */
internal fun sshCommand(ssh: String, key: File, knownHosts: File): String {
    fun quoted(path: String) = "'" + path.replace("'", "'\\''") + "'"
    return "${quoted(ssh)} -F /dev/null -i ${quoted(key.path)} -o IdentitiesOnly=yes -o IdentityAgent=none" +
        " -o UserKnownHostsFile=${quoted(knownHosts.path)} -o GlobalKnownHostsFile=/dev/null -o StrictHostKeyChecking=yes" +
        " -o UpdateHostKeys=no -o BatchMode=yes -o PasswordAuthentication=no -o KbdInteractiveAuthentication=no" +
        " -o ForwardAgent=no -o ConnectTimeout=15 -o ServerAliveInterval=15 -o ServerAliveCountMax=3"
}

internal class GitException(message: String) : IOException(message)

internal class TreeEntry(val mode: String, val sha: String, val size: Long, val path: String) {
    val regular get() = mode == "100644" || mode == "100755"
}

/**
 * One run of git against a repository in [folder] that is made anew, so that nothing written there before, by
 * omp or anyone, takes part. Nothing is checked out: files are read and written as git objects, so no link is
 * followed and no filter runs.
 */
internal class Git(
    private val binary: String,
    private val folder: File,
    private val url: String,
    private val environment: Map<String, String>,
    private val process: (List<String>, File, Map<String, String>) -> ProcessBuilder,
    private val protocols: String = "ssh",
    private val timeoutSeconds: Long = 90,
) {
    private val repository = File(folder, "repository.git")
    private val scratch = File(folder, "scratch")

    fun start() {
        for (old in listOf(repository, scratch)) {
            // git makes its objects read-only, which Windows, where the tests run, does not delete. Links are not followed.
            if (old.isDirectory) Files.walk(old.toPath()).use { paths -> paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.forEach { it.toFile().setWritable(true) } }
            if (!deleteTree(old)) throw IOException("Cannot clear $old")
        }
        if (!scratch.mkdirs()) throw IOException("Cannot create $scratch")
        run("init", "--bare", "--quiet", "--template=", repository.path)
    }

    /** The commit of `main`, or null when the repository has none yet. */
    fun fetch(): String? {
        if (text("ls-remote", url, "refs/heads/main").isEmpty()) return null
        run("fetch", "--quiet", "--no-tags", "--depth=1", url, "+refs/heads/main:refs/remotes/origin/main")
        return text("rev-parse", "refs/remotes/origin/main")
    }

    fun tree(commit: String): List<TreeEntry> = run("ls-tree", "-r", "-l", "-z", "--full-tree", commit).toString(Charsets.UTF_8)
        .split('\u0000').filter(String::isNotEmpty).map { line ->
            val (mode, _, sha, size) = line.substringBefore('\t').split(Regex(" +"))
            TreeEntry(mode, sha, size.toLongOrNull() ?: 0, line.substringAfter('\t'))
        }

    /** The contents of the blobs, in the order asked. */
    fun read(shas: List<String>): List<ByteArray> {
        if (shas.isEmpty()) return emptyList()
        val input = ByteArrayInputStream(run("cat-file", "--batch", input = shas.joinToString("") { "$it\n" }))
        return shas.map {
            val header = generateSequence { input.read().takeIf { c -> c >= 0 && c != '\n'.code } }.map(Int::toChar).joinToString("")
            val size = header.substringAfterLast(' ').toIntOrNull() ?: throw GitException("git cat-file: $header")
            val content = ByteArray(size)
            if (size > 0 && input.read(content) != size) throw GitException("git cat-file: short read")
            input.read()
            content
        }
    }

    /** A commit on top of [parent] with [changes] applied, a null content removing the path. Null when nothing differs. */
    fun commit(parent: String?, changes: Map<String, String?>): String? {
        val written = changes.entries.filter { it.value != null }
        val files = written.mapIndexed { i, entry -> File(scratch, "blob$i").apply { writeText(entry.value!!) } }
        val shas = if (files.isEmpty()) emptyList()
        else run("hash-object", "-w", "--no-filters", "--stdin-paths", input = files.joinToString("") { "${it.path}\n" }).toString(Charsets.UTF_8).lines().filter(String::isNotEmpty)
        if (parent != null) run("read-tree", parent) else run("read-tree", "--empty")
        val info = written.zip(shas).joinToString("") { (entry, sha) -> "100644 $sha\t${entry.key}\n" } +
            changes.filterValues { it == null }.keys.joinToString("") { "0 ${"0".repeat(40)}\t$it\n" }
        run("update-index", "--index-info", input = info)
        val tree = text("write-tree")
        if (parent != null && tree == text("rev-parse", "$parent^{tree}")) return null
        return text(*(listOf("commit-tree", tree, "-m", "Sync from phone") + if (parent != null) listOf("-p", parent) else emptyList()).toTypedArray())
    }

    /** Fast-forward only. False when the remote moved on meanwhile. */
    fun push(commit: String): Boolean = try {
        run("push", "--porcelain", url, "$commit:refs/heads/main")
        true
    } catch (e: GitException) {
        if (e.message.orEmpty().lineSequence().none { it.startsWith("!") && "[rejected]" in it }) throw e
        false
    }

    private fun text(vararg arguments: String) = run(*arguments).toString(Charsets.UTF_8).trim()

    private fun run(vararg arguments: String, input: String = ""): ByteArray {
        val command = listOf(binary) + listOf("-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "gc.auto=0") +
            (if (arguments[0] == "init") emptyList() else listOf("--git-dir=${repository.path}")) + arguments
        val stdin = File(scratch, "in").apply { writeText(input) }
        val out = File(scratch, "out")
        val errors = File(scratch, "errors")
        val builder = process(command, folder, emptyMap())
        builder.environment().run {
            keys.removeAll { it.startsWith("GIT_") || it.startsWith("SSH_") }
            put("GIT_CONFIG_GLOBAL", "/dev/null")
            put("GIT_CONFIG_NOSYSTEM", "1")
            put("GIT_TERMINAL_PROMPT", "0")
            put("GIT_ALLOW_PROTOCOL", protocols)
            put("GIT_INDEX_FILE", File(scratch, "index").path)
            for (who in listOf("AUTHOR", "COMMITTER")) {
                put("GIT_${who}_NAME", "omp mobile")
                put("GIT_${who}_EMAIL", "sync@omp-mobile.invalid")
            }
            put("LC_ALL", "C")
            putAll(environment)
        }
        val process = builder.redirectInput(stdin).redirectOutput(out).redirectError(errors).start()
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw GitException("git ${arguments[0]}: timed out")
        }
        val result = out.readBytes()
        if (process.exitValue() != 0) {
            // --porcelain reports a refused ref on stdout.
            val report = if (arguments[0] == "push") result.toString(Charsets.UTF_8) else ""
            throw GitException("git ${arguments[0]}: ${errors.readText().trim()}\n$report")
        }
        return result
    }
}
