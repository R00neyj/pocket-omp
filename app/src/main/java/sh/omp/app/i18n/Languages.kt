package sh.omp.app.i18n

import java.io.File
import java.io.InputStream
import java.util.Locale
import kotlinx.serialization.json.Json

internal const val MAX_PACK_BYTES = 1024 * 1024

/**
 * The built-in Korean and English plus the packs the user added to [directory].
 *
 * @param asset opens a file of the app's assets, normally `context.assets::open`.
 */
class Languages(
    asset: (String) -> InputStream,
    private val directory: File,
    private val formatter: MessageFormatter = IcuFormatter,
) {
    private fun builtIn(asset: (String) -> InputStream, id: String) =
        Pack.parse(asset("i18n/$id.json").use { it.readBytes().decodeToString() })

    private val english = builtIn(asset, "en")
    // Read on first use: it is large and only the settings and command lists need it.
    private val korean = builtIn(asset, "ko").with(
        lazy {
            val json = asset("i18n/omp-ko.json").use { it.readBytes().decodeToString() }
            OmpTexts.parse(Json.parseToJsonElement(json), HashSet())
        },
    )
    private val added = LinkedHashMap<String, Pair<Pack, Set<String>>>()

    init {
        directory.listFiles { file -> file.extension == "json" }?.sorted()?.forEach { file ->
            if (file.length() > MAX_PACK_BYTES) return@forEach
            try {
                val checked = check(file.readBytes())
                added[checked.first.id] = checked
            } catch (_: PackException) {
                // A file that no longer passes is left out; adding it again reports why.
            }
        }
    }

    /** Korean, English, then the user's packs. */
    val all: List<Language>
        get() = listOf(builtInLanguage(korean), builtInLanguage(english)) + added.values.map(::packLanguage)

    /** The language the user chose, set by [Appearance]; null follows the phone. */
    @Volatile
    var choice: String? = null

    /** [id], or else the [choice]; the phone's language when neither is installed. */
    fun select(id: String?, phone: Locale = Locale.getDefault()): Language {
        @Suppress("NAME_SHADOWING")
        val id = id ?: choice
        added[id]?.let { return packLanguage(it) }
        val builtInId = if (id == korean.id || id == english.id) id else phone.language
        return builtInLanguage(if (builtInId == korean.id) korean else english)
    }

    /** Checks a pack without keeping it, to show its name, author and coverage first. */
    fun read(bytes: ByteArray): Language = packLanguage(check(bytes))

    /** Checks a pack and stores it, replacing an earlier one with the same id. */
    fun add(bytes: ByteArray): Language {
        val checked = check(bytes)
        directory.mkdirs()
        File(directory, "${checked.first.id}.json").writeBytes(bytes)
        added[checked.first.id] = checked
        return packLanguage(checked)
    }

    /** The returned call brings the pack back, in its place in [all]. */
    fun remove(id: String): () -> Unit {
        val at = added.keys.indexOf(id)
        if (at < 0) return {}
        val file = File(directory, "$id.json")
        val bytes = file.readBytes()
        val checked = added.remove(id)!!
        file.delete()
        return {
            // Added again meanwhile: the newer one stays.
            if (id !in added) {
                directory.mkdirs()
                file.writeBytes(bytes)
                val order = added.toList().toMutableList()
                order.add(at.coerceAtMost(order.size), id to checked)
                added.clear()
                added.putAll(order)
            }
        }
    }

    /** The pack with only its usable sentences, and the keys that were dropped. */
    private fun check(bytes: ByteArray): Pair<Pack, Set<String>> {
        if (bytes.size > MAX_PACK_BYTES) throw PackException(PackProblem.TooLarge)
        val pack = Pack.parse(bytes.decodeToString())
        // Taking a built-in id would replace approval wording without the English beside it.
        if (pack.locale.language == korean.id || pack.locale.language == english.id) {
            throw PackException(PackProblem.BuiltInId)
        }
        val good = HashMap<String, String>()
        val rejected = HashSet(pack.ompRejected)
        for ((key, pattern) in pack.strings) {
            val expected = messageArguments(english.strings[key] ?: continue)!!
            if (usable(pattern, pack.locale, expected)) good[key] = pattern else rejected += key
        }
        return pack.with(good) to rejected
    }

    private fun usable(pattern: String, locale: Locale, expected: Map<String, String>): Boolean {
        val used = messageArguments(pattern) ?: return false
        // A plain {name} takes any value; a typed one must match what the app passes.
        if (used.keys != expected.keys || used.any { (name, type) -> type != "" && type != expected[name] }) return false
        return try {
            formatter.format(pattern, locale, emptyMap())
            true
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun builtInLanguage(pack: Pack) =
        Language(listOf(pack, english, korean).distinct(), english, formatter, builtIn = true, rejected = emptySet())

    private fun packLanguage(checked: Pair<Pack, Set<String>>): Language {
        val (pack, rejected) = checked
        val fallback = added[pack.fallback]?.first ?: korean.takeIf { pack.fallback == it.id }
        val chain = listOfNotNull(pack, fallback, english, korean).distinct()
        return Language(chain, english, formatter, builtIn = false, rejected = rejected)
    }
}
