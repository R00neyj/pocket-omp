package sh.omp.app.acp

/** Commands omp has only for its terminal screen, which the app answers itself. */
enum class AppCommand(vararg val names: String) {
    New("new", "clear"),
    Resume("resume"),
    Settings("settings", "setup"),
    Accounts("login", "logout", "providers"),
    Models("agents"),
    Copy("copy"),
    Join("join"),
    Restart("restart"),
    Collab("collab"),
    Leave("leave"),
}

/** What words typed to omp are. */
internal sealed interface Typed {
    /** Goes to the model as written. */
    data object Message : Typed
    /** omp runs it; [text] is in the form omp reads. */
    data class Command(val text: String) : Typed
    data class App(val command: AppCommand, val args: String) : Typed
    /** Sent to omp it would reach the model as plain words. */
    data class Unsupported(val name: String) : Typed
}

/** A slash, a name, and then a space, a colon or nothing: a path such as /data/x is not a command. */
private val COMMAND = Regex("""/(\p{L}[\p{L}\p{N}_.-]*)(:\S*)?(?:\s+|$)""")

/** Other names omp answers to for commands it lists. */
private val ALIASES = mapOf("models" to "model", "refresh" to "reload", "plugin" to "plugins", "cd" to "move", "worktree" to "wt")

/** Added by the app's extension (assets/omp/mobile.ts). Unlike omp's own, these do not take a colon before the arguments. */
private val EXTENSION = setOf("btw", "review", "green")

internal fun isCommand(text: String) = COMMAND.matchAt(text, 0) != null

/** Words an agent wrote, made sure not to run as a command. omp trims more than spaces before it looks for one. */
internal fun asTask(prompt: String): String {
    val first = prompt.firstOrNull { !it.isWhitespace() && !Character.isSpaceChar(it) && !it.isISOControl() && it.category != CharCategory.FORMAT }
    return if (first == '/') "Task: $prompt" else prompt
}

/** [advertised] are the names omp lists for this conversation. */
internal fun classify(text: String, advertised: Collection<String>): Typed {
    val match = COMMAND.matchAt(text, 0) ?: return Typed.Message
    val name = match.groupValues[1]
    val colon = match.groupValues[2]
    val word = name + colon
    val args = text.substring(match.range.last + 1)
    val base = ALIASES[name] ?: name
    // Skills and file commands may have a colon in their name; omp's own take it as the start of the arguments.
    val listed = word in advertised || (base in advertised && (colon.isEmpty() || base !in EXTENSION))
    // Parts of omp end the name at a space only, not at a new line.
    if (listed) return Typed.Command("/$word $args".trimEnd())
    val app = AppCommand.entries.firstOrNull { name in it.names }
    return if (app != null && colon.isEmpty()) Typed.App(app, args.trim()) else Typed.Unsupported(word)
}
