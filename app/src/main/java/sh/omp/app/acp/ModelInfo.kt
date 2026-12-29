package sh.omp.app.acp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What omp's catalog knows about a model beyond its name. [score] is the catalog's intelligence score. */
data class ModelInfo(
    val id: String, val name: String, val score: Double?, val speed: Double?, val input: Double?, val output: Double?, val window: Int?, val efforts: List<String>,
    /** The version as omp's catalog reads it, such as 5.6.0. */
    val revision: String? = null,
) {
    /** Dollars per million tokens, blended the way omp charts it: three parts input to one part output. */
    val price: Double? get() = if (input != null && output != null) ((3 * input + output) / 4).takeIf { it > 0 } else null

    companion object {
        fun parse(json: JsonObject): ModelInfo? {
            val id = json.string("id") ?: return null
            return ModelInfo(
                id, json.string("name") ?: id, json.double("score"), json.double("speed"), json.double("input"), json.double("output"), json.int("window"),
                json.array("efforts").mapNotNull { (it as? JsonPrimitive)?.content }, json.string("revision"),
            )
        }
    }
}

/** The models no other one beats at the same or a lower price, cheapest first. */
fun frontier(models: Collection<ModelInfo>): List<ModelInfo> {
    var best = Double.NEGATIVE_INFINITY
    return models.filter { it.price != null && it.score != null }
        .sortedWith(compareBy<ModelInfo> { it.price }.thenByDescending { it.score })
        .filter { model -> (model.score!! > best).also { if (it) best = model.score } }
}

private val PROVIDERS = mapOf(
    "anthropic" to "Anthropic", "openai" to "OpenAI", "openai-codex" to "ChatGPT", "google" to "Google Gemini", "google-antigravity" to "Google Antigravity",
    "github-copilot" to "GitHub Copilot", "openrouter" to "OpenRouter", "stencil" to "Stencil", "xai" to "xAI", "zai" to "Z.AI", "deepseek" to "DeepSeek",
)

/** omp's id for a provider, as people write it where that is known. */
fun providerName(id: String): String = PROVIDERS[id] ?: id

private val VERSION = Regex("\\d+(\\.\\d+)*")

/** Major, minor and patch as one comparable number; from the name when the catalog has none, and 0 when neither says. */
internal fun version(name: String, info: ModelInfo?): Long =
    (info?.revision ?: VERSION.find(name)?.value.orEmpty()).split('.').map { it.toLongOrNull()?.coerceAtMost(999) ?: 0 }
        .let { (0..2).fold(0L) { sum, i -> sum * 1000 + (it.getOrNull(i) ?: 0) } }

/**
 * The newest first, the dearer of two equally new ones first. The same model under a dated id appears once,
 * unless that id is the one in use. [current]'s provider leads.
 */
fun newestFirst(choices: List<Choice>, catalog: Map<String, ModelInfo>, current: String?): List<Choice> {
    // agy's ids name no provider, so they are one group.
    fun provider(choice: Choice) = choice.value.substringBefore('/', "")
    val chosen = current?.substringBefore('/')
    return choices.groupBy { provider(it) to it.name }.values
        .map { same -> same.firstOrNull { it.value == current } ?: same.minBy { it.value.length } }
        .groupBy(::provider).entries.sortedBy { it.key != chosen }.flatMap { (_, models) ->
            models.sortedWith(compareByDescending<Choice> { version(it.name, catalog[it.value]) }.thenByDescending { catalog[it.value]?.price ?: 0.0 })
        }
}

/** "Claude Opus 5.6" is "Opus 5.6" to everyone who uses it; names like "GPT-6 Sol" are whole already. */
fun shortModel(name: String): String = name.removePrefix("Claude ")

/** Where automatic compaction runs, and where omp starts to prepare it, in tokens (omp's docs/compaction.md). */
data class Compaction(val at: Int) {
    val prepares: Int get() = at - (at * 0.125).toInt().coerceIn(8_192, 32_000)
}
