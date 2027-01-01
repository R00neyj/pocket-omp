package sh.omp.app.acp

import kotlinx.serialization.json.JsonObject

/** A command the user lets run without a question, word for word, in one project. */
data class Standing(val project: String, val command: String)

/** Never allowed for good: they reach other people, and the same words publish something else each time. */
private val OUTWARD = Regex("""\b(push|publish|deploy|gh|collab)\b""")
/** What it stands for is only known when it runs. */
private val EXPANDS = Regex("""[$`\n\r\\]""")
private val ELSEWHERE = Regex("""(^|[\s"'=;&|(])[~/]|\.\.""")
/** The whole project. */
private val EVERYTHING = Regex("""(^|\s)["']?[./*]+["']?($|[\s;&|)])""")
internal val FIELDS = setOf("command", "cwd", "timeout", "i", "_i")

/** The rule that would cover this call, or null when the user must be asked each time. */
internal fun standing(project: String, input: JsonObject?): Standing? {
    val command = input?.string("command")?.trim()?.ifEmpty { null } ?: return null
    // Another field, such as an environment, could change what the same words do.
    if (!FIELDS.containsAll(input.keys)) return null
    val folder = input.string("cwd").orEmpty().trimEnd('/')
    if (folder != "" && folder != "." && folder != project.trimEnd('/')) return null
    val inside = command.replace(project.trimEnd('/') + "/", "./")
    if (listOf(OUTWARD, EXPANDS, ELSEWHERE, EVERYTHING).any { it.containsMatchIn(inside) }) return null
    return Standing(project, command)
}
