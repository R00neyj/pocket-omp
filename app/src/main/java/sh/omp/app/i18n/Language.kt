package sh.omp.app.i18n

import java.util.Locale
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Fills an ICU MessageFormat pattern. Replaceable because android.icu does not exist on the JVM. */
fun interface MessageFormatter {
    fun format(pattern: String, locale: Locale, args: Map<String, Any>): String
}

val IcuFormatter = MessageFormatter { pattern, locale, args ->
    android.icu.text.MessageFormat(pattern, locale).format(args)
}

/** Why a language file was refused; [key] is the sentence that tells the user. */
enum class PackProblem(val key: String) {
    TooLarge("language.error.too_large"),
    NotJson("language.error.not_json"),
    Format("language.error.format"),
    Id("language.error.id"),
    BuiltInId("language.error.built_in_id"),
    Name("language.error.name"),
    Strings("language.error.strings"),
}

class PackException(val problem: PackProblem) : Exception(problem.name)

internal class Pack(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val fallback: String,
    val strings: Map<String, String>,
) {
    val locale: Locale = Locale.forLanguageTag(id)

    fun with(strings: Map<String, String>) = Pack(id, name, version, author, fallback, strings)

    companion object {
        // Also keeps the id safe to use as a file name.
        private val ID = Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*")

        fun parse(json: String): Pack {
            val root = try {
                Json.parseToJsonElement(json) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: throw PackException(PackProblem.NotJson)
            fun text(field: String) = (root[field] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

            if ((root["format"] as? JsonPrimitive)?.intOrNull != 1) throw PackException(PackProblem.Format)
            val id = text("id")
            if (!ID.matches(id)) throw PackException(PackProblem.Id)
            val name = text("name")
            if (name.isBlank()) throw PackException(PackProblem.Name)
            val strings = root["strings"] as? JsonObject ?: throw PackException(PackProblem.Strings)
            val sentences = HashMap<String, String>(strings.size)
            for ((key, value) in strings) {
                if (value is JsonPrimitive && value.isString) sentences[key] = value.content
            }
            return Pack(id, name, text("version"), text("author"), text("fallback").ifEmpty { "en" }, sentences)
        }
    }
}

/**
 * One selectable language with its fallbacks already decided.
 *
 * @property rejected keys whose translation was dropped because it is malformed or does not use
 * the same arguments as English; they show the fallback instead.
 * @property translated share of the English keys this language has its own sentence for, 0..1.
 */
class Language internal constructor(
    private val chain: List<Pack>,
    private val english: Pack,
    private val formatter: MessageFormatter,
    val builtIn: Boolean,
    val rejected: Set<String>,
) {
    private val own = chain.first()
    val id: String get() = own.id
    val name: String get() = own.name
    val version: String get() = own.version
    val author: String get() = own.author
    val locale: Locale get() = own.locale
    val translated: Float get() = english.strings.keys.count { it in own.strings }.toFloat() / english.strings.size

    fun text(key: String, vararg args: Pair<String, Any>): String {
        for (pack in chain) {
            val pattern = pack.strings[key] ?: continue
            return fill(pattern, pack.locale, args)
        }
        return key
    }

    /**
     * The English sentence to show in small type under [text], or null when none is needed.
     * A user pack could swap "allow" and "deny", so approval wording is never shown on its own.
     */
    fun original(key: String, vararg args: Pair<String, Any>): String? {
        if (builtIn || !isProtected(key) || key !in own.strings) return null
        val pattern = english.strings[key] ?: return null
        return fill(pattern, english.locale, args)
    }

    private fun fill(pattern: String, locale: Locale, args: Array<out Pair<String, Any>>): String =
        if ('{' !in pattern) pattern else formatter.format(pattern, locale, mapOf(*args))

    private fun isProtected(key: String) = key.startsWith("approval.") || key.startsWith("screen_control.")
}
