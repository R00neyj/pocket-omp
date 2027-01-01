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
    private val texts: Lazy<OmpTexts> = lazyOf(OmpTexts.NONE),
    /** Parts of `omp` that were unusable. */
    val ompRejected: Set<String> = emptySet(),
) {
    val omp: OmpTexts get() = texts.value

    val locale: Locale = Locale.forLanguageTag(id)

    fun with(strings: Map<String, String>) = Pack(id, name, version, author, fallback, strings, texts, ompRejected)

    fun with(texts: Lazy<OmpTexts>) = Pack(id, name, version, author, fallback, strings, texts, ompRejected)

    companion object {
        // Also keeps the id safe to use as a file name.
        private val ID = Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*")

        fun parse(json: String): Pack {
            val root = try {
                Json.parseToJsonElement(json) as? JsonObject
            } catch (_: SerializationException) {
                null
            } catch (_: StackOverflowError) {
                // Junk nested deeper than the parser can follow.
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
            val rejected = HashSet<String>()
            val omp = OmpTexts.parse(root["omp"], rejected)
            return Pack(id, name, text("version"), text("author"), text("fallback").ifEmpty { "en" }, sentences, lazyOf(omp), rejected)
        }
    }
}

/**
 * One selectable language with its fallbacks already decided.
 *
 * @property rejected keys whose translation was dropped because it is malformed or does not use
 * the same arguments as English; they show the fallback instead.
 * @property untranslated number of English keys this language has no sentence of its own for.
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
    val untranslated: Int get() = english.strings.keys.count { it !in own.strings }

    /** Number of app sentences and of omp texts this language brings itself. */
    val sentences: Int get() = english.strings.size - untranslated
    val ompTexts: Int get() = own.omp.size

    // What omp says is already English, so nothing past the English pack applies.
    private val ompChain by lazy { chain.takeWhile { it !== english }.map { it.omp } }

    /** The translation of the omp setting [key], or null when omp's own words are to be shown. */
    fun setting(key: String): SettingText? {
        var found: SettingText? = null
        for (texts in ompChain) {
            val next = texts.settings[key] ?: continue
            found = found?.over(next) ?: next
        }
        return found
    }

    /** The translation of a slash command's description: an exact one, then a pattern, else [description]. */
    fun commandText(description: String): String {
        for (texts in ompChain) texts.commands[description]?.let { return it }
        // Bounded, because a pack's pattern may backtrack badly.
        if (description.length <= 1000) {
            for (texts in ompChain) for (pattern in texts.patterns) pattern.apply(description)?.let { return it }
        }
        return description
    }

    /**
     * Whether omp's English belongs beside the translated description of [key]: as with [original],
     * a user pack must not be the only voice about what may run.
     */
    fun showsOriginalSetting(key: String): Boolean =
        !builtIn && (isProtected(key) || key.startsWith("tools.approval") || key == "tools.commands" || key == "bash.patterns")

    fun text(key: String, vararg args: Pair<String, Any>): String {
        for (pack in chain) {
            val pattern = pack.strings[key] ?: continue
            return fill(pattern, pack.locale, args)
        }
        return key
    }

    /** [key] in English, whatever the language. */
    fun englishText(key: String, vararg args: Pair<String, Any>): String =
        english.strings[key]?.let { fill(it, english.locale, args) } ?: key

    /**
     * The English sentence to show in small type under [text], or null when none is needed.
     * A user pack could swap "allow" and "deny", so approval wording is never shown on its own.
     */
    fun original(key: String, vararg args: Pair<String, Any>): String? {
        if (builtIn || !isProtected(key)) return null
        // A pack may fall back to another one the user added.
        if (chain.first { key in it.strings || it === english }.let { it === english || it.id == BUILT_IN }) return null
        val pattern = english.strings[key] ?: return null
        return fill(pattern, english.locale, args)
    }

    private fun fill(pattern: String, locale: Locale, args: Array<out Pair<String, Any>>): String =
        if ('{' !in pattern) pattern else formatter.format(pattern, locale, mapOf(*args))

    private fun isProtected(key: String) = key.startsWith("approval.") || key.startsWith("screen_control.")

    private companion object {
        /** The one besides English that comes with the app; no added pack can take its id. */
        const val BUILT_IN = "ko"
    }
}
