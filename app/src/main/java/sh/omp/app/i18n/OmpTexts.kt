package sh.omp.app.i18n

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class OptionText(val label: String?, val description: String?)

/** The translation of one omp setting; a null part keeps omp's English. */
class SettingText(val label: String?, val description: String?, val options: Map<String, OptionText>) {
    /** This text, with the parts it lacks taken from [fallback]. */
    internal fun over(fallback: SettingText) =
        SettingText(label ?: fallback.label, description ?: fallback.description, fallback.options + options)
}

/** A whole-string pattern for a command description that embeds live text; `$1`..`$9` are its groups. */
internal class CommandPattern(private val regex: Regex, private val replacement: String) {
    fun apply(text: String): String? {
        val match = regex.matchEntire(text) ?: return null
        // By hand: a reference to a group that does not exist must not throw.
        return GROUP.replace(replacement) { match.groupValues.getOrElse(it.value[1] - '0') { "" } }
    }

    private companion object {
        val GROUP = Regex("""\$[1-9]""")
    }
}

private const val MAX_TEXT = 2000
private const val MAX_PATTERN = 500
private const val MAX_PATTERNS = 100

/** Texts for what omp itself says, which the app only has in English: settings and slash commands. */
internal class OmpTexts(
    val settings: Map<String, SettingText>,
    val commands: Map<String, String>,
    val patterns: List<CommandPattern>,
) {
    val size: Int get() = settings.size + commands.size + patterns.size

    companion object {
        val NONE = OmpTexts(emptyMap(), emptyMap(), emptyList())

        /** Keeps what is usable and names the rest in [rejected]. Packs are written by anyone, so no type is assumed. */
        fun parse(element: JsonElement?, rejected: MutableSet<String>): OmpTexts {
            if (element == null) return NONE

            fun objectAt(value: JsonElement?, name: String): JsonObject? {
                if (value != null && value !is JsonObject) rejected += name
                return value as? JsonObject
            }

            fun text(value: JsonElement?, name: String): String? {
                if (value == null) return null
                val content = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (content.isNullOrBlank() || content.length > MAX_TEXT) {
                    rejected += name
                    return null
                }
                return content
            }

            val root = objectAt(element, "omp") ?: return NONE
            val settings = HashMap<String, SettingText>()
            objectAt(root["settings"], "omp.settings")?.forEach { (key, value) ->
                val name = "omp.settings.$key"
                val entry = objectAt(value, name) ?: return@forEach
                val options = HashMap<String, OptionText>()
                objectAt(entry["options"], "$name.options")?.forEach { (choice, option) ->
                    val at = "$name.options.$choice"
                    val read = if (option is JsonObject) {
                        OptionText(text(option["label"], at), text(option["description"], at))
                    } else OptionText(text(option, at), null)
                    if (read.label != null || read.description != null) options[choice] = read
                }
                val read = SettingText(text(entry["label"], name), text(entry["description"], name), options)
                if (read.label != null || read.description != null || options.isNotEmpty()) settings[key] = read
            }

            val commands = objectAt(root["commands"], "omp.commands")
            val exact = HashMap<String, String>()
            objectAt(commands?.get("exact"), "omp.commands.exact")?.forEach { (original, value) ->
                text(value, "omp.commands.$original")?.let { exact[original] = it }
            }
            val patterns = ArrayList<CommandPattern>()
            val listed = commands?.get("patterns")
            if (listed != null && listed !is JsonArray) rejected += "omp.commands.patterns"
            (listed as? JsonArray)?.forEachIndexed { i, value ->
                val name = "omp.commands.patterns.$i"
                val entry = objectAt(value, name) ?: return@forEachIndexed
                val source = text(entry["pattern"], name)
                val replacement = text(entry["replacement"], name)
                val regex = source?.takeIf { it.length <= MAX_PATTERN && patterns.size < MAX_PATTERNS }
                    ?.let { runCatching { Regex(it) }.getOrNull() }
                if (regex != null && replacement != null) patterns += CommandPattern(regex, replacement)
                else rejected += name
            }
            return OmpTexts(settings, exact, patterns)
        }
    }
}
