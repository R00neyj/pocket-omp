package sh.omp.app.acp

import sh.omp.app.i18n.Language
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** What a command would do that the user is asked about, worst first. [key] names its question and its short name. */
internal enum class Deed(val key: String, pattern: String) {
    Repository("repository", """gh\s+repo\s+delete\b"""),
    ForcePush("force_push", """git\b$REST\bpush\b$REST\s(?:-\w*f\w*|--force\S*)"""),
    Publish("publish", """(?:npm|pnpm|yarn|bun|cargo)\s+publish\b"""),
    Release("release", """gh\s+release\s+create\b"""),
    Deploy("deploy", """(?:npx|npm|pnpm|yarn|bun)\b$REST\bdeploy"""),
    Merge("merge", """gh\s+pr\s+merge\b"""),
    GitHubDelete("github_delete", """gh\s+(?:release\s+delete\b|api\b$REST\bDELETE\b)"""),
    RemoteBranch("remote_branch", """git\b$REST\bpush\b$REST\s--delete\b"""),
    Files("files", """(?:rm|rmdir|shred)(?=[\s;&|)]|$)|find\s$REST\s-delete\b"""),
    Commits("commits", """git\b$REST\breset\s+(?:$REST--hard\s+[^\s;&|]|(?!--hard)[^\s;&|]+\s$REST--hard)"""),
    Untracked("untracked", """git\b$REST\bclean\b"""),
    Changes("changes", """git\b$REST\b(?:reset\s+--hard\s*(?:$|[;&|\n])|checkout\b$REST\s--\s|restore\b|stash\s+(?:drop|clear)\b)"""),
    Branch("branch", """git\b$REST\bbranch\b$REST\s-\w*D"""),
    Link("link", """omp\s+collab\b""");

    val regex = Regex("""(?:^|[\s;&|('"`/])(?:$pattern)""")
}

/** The rest of one simple command. */
private const val REST = """[^;&|\n]*"""
/** Reaches another computer. */
private val OUTSIDE = Regex("""\b(?:curl|wget|ssh|scp|sftp|rsync|nc|telnet|gh)\b|git\b$REST\bpush\b|https?://|wss?://""")

/** A question in the user's words: what happens, and what is known about it. Not [known] when the app could not tell what the command does or to what. */
class Question(
    val title: String, val about: String, val known: Boolean,
    /** The same in English, to show beside the words of a language pack. */
    val english: Question? = null,
)

/** Longer lines are not searched: the patterns would take too long. */
private const val LONGEST = 4_000
private const val LONGEST_SCRIPT = 200_000
private const val LONG_NAME = 60
private val ADDRESS = Regex("""(?:https?|wss?)://([^/\s'"`?#<>)]+)""")

/** Made from the command itself, not from what the agent says about it. What cannot be told is said to be unknown. */
internal fun Language.question(command: String, folder: String? = null): Question {
    val question = question(command, folder) { key, args -> text(key, *args) }
    if (builtIn) return question
    var worded = false
    val english = question(command, folder) { key, args -> original(key, *args)?.also { worded = true } ?: englishText(key, *args) }
    return if (worded) Question(question.title, question.about, question.known, english) else question
}

private fun question(command: String, folder: String?, say: (String, Array<out Pair<String, Any>>) -> String): Question {
    fun text(key: String, vararg args: Pair<String, Any>) = say(key, args)
    // No pattern spans lines, so a long script is searched line by line.
    val lines = if (command.length > LONGEST_SCRIPT) emptyList() else command.replace("\\\n", " ").lines()
    if (lines.isEmpty() || lines.any { it.length > LONGEST }) return Question(text("approval.ask.unknown"), text("approval.ask.unknown_why"), known = false)
    val deeds = Deed.entries.filter { deed -> lines.any(deed.regex::containsMatchIn) }
    val outside = lines.any(OUTSIDE::containsMatchIn)
    val hosts = lines.flatMap { line -> ADDRESS.findAll(line).map { it.groupValues[1].substringAfterLast('@') } }.distinct()
    val where = if (hosts.isEmpty()) null else text("approval.ask.hosts", "hosts" to hosts.joinToString(", ") { it.shortened() })
    val first = deeds.firstOrNull()
        ?: return Question(text(if (outside) "approval.ask.outside" else "approval.ask.unknown"), listOfNotNull(text("approval.ask.unknown_why"), where).joinToString("\n"), known = false)
    val names = if (Deed.Files in deeds && command.length <= LONGEST) deleted(command, folder) else null
    val about = buildList {
        if (first in GONE) add(text("approval.delete_warning"))
        if (deeds.size > 1) add(text("approval.ask.also", "what" to deeds.drop(1).joinToString(", ") { text("approval.deed.${it.key}") }))
        // These reach other people anyway; for the rest it is worth saying.
        if (outside && deeds.all { it in LOCAL || it == Deed.Link }) add(text("approval.ask.also_outside"))
        where?.let(::add)
        // Names come last and all of them: a long one must not push a warning out of sight, nor many hide the one that matters.
        if (Deed.Files in deeds) {
            if (names != null) addAll(names.map { it.shortened() })
            // No code here: whoever cannot read it would just allow. The words say what may happen and what to do.
            else add(text("approval.ask.unclear"))
        }
    }
    return Question(text("approval.ask.${first.key}"), about.joinToString("\n"), known = Deed.Files !in deeds || names != null)
}

private fun String.shortened() = if (length <= LONG_NAME) this else take(LONG_NAME / 2) + "…" + takeLast(LONG_NAME / 2)

private val LOCAL = setOf(Deed.Files, Deed.Commits, Deed.Untracked, Deed.Changes, Deed.Branch)
private val GONE = LOCAL + setOf(Deed.Repository, Deed.GitHubDelete, Deed.RemoteBranch, Deed.ForcePush)

/** The names of everything [command], started in [folder], deletes; null if not every one can be told. */
internal fun deleted(command: String, folder: String? = null): List<String>? {
    var at = folder
    val names = simpleCommands(command.withoutQuiet())?.flatMap { words ->
        val name = words.firstOrNull()?.text ?: return@flatMap emptyList()
        if (name == "cd") {
            val to = words.getOrNull(1)?.takeIf { it.plain && words.size == 2 && it.text != "-" } ?: return null
            at = within(at, to.text)
            return@flatMap emptyList()
        }
        if (name == "pushd" || name == "popd") return null
        if (name != "rm" && name != "rmdir") {
            if (Deed.Files.regex.containsMatchIn(words.joinToString(" ") { it.text })) return null
            return@flatMap emptyList()
        }
        targets(words).map { if (it.plain) within(at, it.text) else return null }
    }
    return names?.ifEmpty { null }
}

private fun within(folder: String?, name: String) = if (folder == null || name.startsWith("/") || name.startsWith("~")) name else folder.trimEnd('/') + "/" + name

private fun targets(words: List<Word>): List<Word> {
    val end = words.indexOfFirst { it.text == "--" }
    return words.filterIndexed { i, word -> i > 0 && i != end && ((end in 0..<i) || !word.text.startsWith("-")) }
}

/** [plain] when the shell takes the word as written, but for wildcards. */
internal class Word(val text: String, val plain: Boolean)

private fun String.withoutQuiet() = replace(Regex("""\s\d?>{1,2}\s*/dev/null(?=\s|$|[;&|])|\s2>&1(?=\s|$|[;&|])"""), " ")

/** The simple commands of a shell line, or null where it holds more than is read here: loops, subshells, substitutions, files. */
internal fun simpleCommands(line: String): List<List<Word>>? {
    val commands = ArrayList<List<Word>>()
    var words = ArrayList<Word>()
    val word = StringBuilder()
    var open = false
    var plain = true
    fun endWord() {
        if (open) words += Word(word.toString(), plain)
        word.clear()
        open = false
        plain = true
    }
    fun endCommand() {
        endWord()
        if (words.isNotEmpty()) commands += words
        words = ArrayList()
    }
    var i = 0
    /** A variable, kept as written. False for anything a `$` starts beyond that. */
    fun variable(): Boolean {
        val name = VARIABLE.matchAt(line, i) ?: return false
        word.append(name.value)
        i = name.range.last
        open = true
        plain = false
        return true
    }
    while (i < line.length) {
        when (val c = line[i]) {
            ' ', '\t' -> endWord()
            '\n', ';', '&', '|' -> endCommand()
            '\\' -> {
                val next = line.getOrNull(++i) ?: return null
                if (!open && next == '~') plain = false
                if (next != '\n') { word.append(next); open = true }
            }
            '\'' -> {
                val end = line.indexOf('\'', i + 1)
                if (end < 0) return null
                if (!open && line[i + 1] == '~') plain = false
                word.append(line, i + 1, end)
                open = true
                i = end
            }
            '"' -> {
                if (!open && line.getOrNull(i + 1) == '~') plain = false
                open = true
                i++
                while (true) {
                    when (val inside = line.getOrNull(i) ?: return null) {
                        '"' -> break
                        '`' -> return null
                        '\\' -> {
                            val next = line.getOrNull(++i) ?: return null
                            // Inside double quotes it stays before anything that needs no escape.
                            if (next !in "$`\"\\\n") word.append(inside)
                            if (next != '\n') word.append(next)
                        }
                        '$' -> if (!variable()) return null
                        else -> word.append(inside)
                    }
                    i++
                }
            }
            '$' -> if (!variable()) return null
            '#' -> if (open) word.append(c) else {
                while (i + 1 < line.length && line[i + 1] != '\n') i++
            }
            '`', '(', ')', '{', '}', '<', '>' -> return null
            else -> { word.append(c); open = true }
        }
        i++
    }
    endCommand()
    return commands
}

private val VARIABLE = Regex("""\$(?:\w+|\{\w+\})""")
private val MADE = Regex("""(?<![\w$])([A-Za-z_]\w*)="?\$\(\s*mktemp((?:\s+(?:-[dq]+|--directory))*)(?:\s+"?[\w./$-]*X{3,}[\w.-]*"?)?\s*\)"?""")
private const val MARK = "@made"
/** Beside deleting what nobody would miss, a command with any of these is asked about after all. */
private val MORE = Regex(
    """\b(?:rm|rmdir|shred|unlink|delete|push|reset|clean|checkout|restore|stash|branch|publish|deploy|gh|collab|eval|exec|xargs|ln|mv|rsync|mount|read|source|trap|let|for|while|if|declare|local|export|unset|alias|sudo|su|mktemp)\b|printf\s+-v""",
)
private val MOVES = setOf("cd", "pushd", "popd")
/** The shell sets these itself. */
private val TAKEN = setOf("PWD", "OLDPWD", "IFS", "PATH", "HOME", "REPLY", "_")

/**
 * Whether nobody would miss what [command] deletes: all of it lies in [temporary] folders, or is a file whose content
 * the conversation still has ([kept], given the file's path). A path without a leading slash starts at [folder],
 * where every command does. Anything not understood for certain counts as no. Names must be written out, or be a variable the same command got from `mktemp`:
 * the shell lives on between calls, so any other variable, `$TMPDIR` too, may hold something else by now. The folders
 * lie in [files], and [real] tells where a path really is, past links.
 */
internal fun losesNothing(
    command: String, files: String, temporary: List<String>, real: (String) -> String?, folder: String = "", kept: (String) -> Boolean = { false },
): Boolean {
    if (MARK in command || command.length > LONGEST) return false
    // After && or || the variable might keep an older value.
    if (MADE.findAll(command).any { made -> made.groupValues[1] in TAKEN || command.substring(0, made.range.first).any { it == '&' || it == '|' } }) return false
    val home = real(files) ?: return false
    val commands = simpleCommands(command.withoutQuiet().replace(MADE) { "${it.groupValues[1]}=$MARK" }) ?: return false
    val made = HashSet<String>()
    var moved = false

    fun known(word: Word): Boolean {
        if (!word.plain || word.text.any { it in "*?[~" } || word.text.endsWith("/") || (moved && !word.text.startsWith("/"))) return false
        return kept(if (word.text.startsWith("/")) word.text else "$folder/${word.text}")
    }

    fun inside(word: Word): Boolean {
        if (!word.plain && made.any { word.text == "$$it" || word.text == "\${$it}" }) return true
        val path = word.text
        if (!word.plain || path.split('/').any { it == ".." || it == "." }) return false
        val folder = path.trimEnd('/').substringBeforeLast('/')
        if (folder.any { it in "*?[" }) return false
        return temporary.any { root ->
            val first = path.removePrefix("$root/").substringBefore('/')
            val at = real(folder)
            // The folder itself may have become a link to somewhere else.
            val top = real(root)?.takeIf { it == home + root.removePrefix(files) }
            // The folder is shared: "*" would take the files of other tasks too.
            path.startsWith("$root/") && first.takeWhile { it !in "*?[" }.length >= 3 && at != null && top != null && (at == top || at.startsWith("$top/")) &&
                // With a slash at its end, a link is followed. What a wildcard stands for could be one.
                (!path.endsWith("/") || path.none { it in "*?[" } && real(path) == at + "/" + path.trimEnd('/').substringAfterLast('/'))
        }
    }

    var deletions = 0
    for (words in commands) {
        val name = words[0].text
        if (words.size == 1 && name.endsWith("=$MARK")) made += name.removeSuffix("=$MARK")
        else if (name == "rm" && words[0].plain) {
            if (!targets(words).all { inside(it) || known(it) }) return false
            deletions++
        } else {
            val whole = words.joinToString(" ") { it.text }
            if (name in MOVES) moved = true
            if (name == "." || MORE.containsMatchIn(whole) || MARK in whole || made.any { Regex("""\b$it(?:\[[^]]*])?\+?=""").containsMatchIn(whole) }) return false
        }
    }
    return deletions > 0
}

/** What the file tools last wrote in this conversation, by real path. */
internal fun written(entries: List<Entry>): Map<String, Fingerprint> = buildMap {
    fun wrote(path: String, text: Fingerprint) {
        if (File(path).isAbsolute) realPath(path)?.let { put(it, text) }
    }
    for (entry in entries) if (entry is Entry.Tool && entry.status == "completed") {
        if (entry.path != null && entry.wrote != null) wrote(entry.path, entry.wrote)
        for (diff in entry.diffs) wrote(diff.path, diff.whole ?: Fingerprint.of(diff.new))
    }
}

/** Whether the file at [path] still is exactly what [written] says. A link is not: what it leads to is not deleted with it. */
internal fun unchanged(path: String, written: Map<String, Fingerprint>): Boolean {
    val file = File(path)
    val real = realPath(path) ?: return false
    val text = written[real] ?: return false
    if (Files.isSymbolicLink(file.toPath()) || !file.isFile) return false
    return try {
        file.length() == text.bytes && Fingerprint.of(file.readBytes()) == text
    } catch (_: IOException) {
        false
    }
}

internal fun realPath(path: String): String? = try {
    File(path).canonicalPath
} catch (_: IOException) {
    null
}
