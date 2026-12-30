package sh.omp.app.screen

/** A step left to the user, in the model's words made safe to put over another app. */
class Handover private constructor(val what: String, val facts: List<Pair<String, String>>) {
    companion object {
        private const val WHAT = 120
        private const val LABEL = 24
        private const val VALUE = 80
        private const val FACTS = 5
        /** Far more than any limit keeps, so that the patterns never run over a huge input. */
        private const val INPUT = 2_000

        /** Invisible characters, such as direction overrides, which could reorder an amount or hide an address. */
        private val HIDDEN = Regex("\\p{Cf}")
        private val SPACE = Regex("[\\p{Cc}\\p{Z}]+")
        /** An address after @ is a recipient, not a link, so it stays. */
        private val LINK = Regex(
            "(?:[a-z][a-z0-9+.-]*://|\\bwww\\.|\\b(?:mailto|tel|sms|intent|market):)\\S+" +
                "|(?<![@\\p{L}\\p{N}.-])(?:[\\p{L}\\p{N}-]+\\.)+(?:com|net|org|kr|co|io|me|ly|gg|app|dev|ai|shop|store|site|xyz|info|biz|link|top)(?![\\p{L}\\p{N}-])(?:[/?#:]\\S*)?",
            RegexOption.IGNORE_CASE,
        )

        fun of(what: String, facts: List<Pair<String, String>>): Handover {
            require(facts.size <= FACTS) { "At most $FACTS facts" }
            val line = clean(what, WHAT)
            require(line.isNotEmpty()) { "what is required: one line, without links" }
            return Handover(line, facts.map { clean(it.first, LABEL) to clean(it.second, VALUE) }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() })
        }

        private fun clean(text: String, limit: Int): String {
            val plain = text.take(INPUT).dropLastWhile(Char::isHighSurrogate).replace(HIDDEN, "").replace(SPACE, " ").replace(LINK, "").replace(SPACE, " ").trim()
            // Counted in code points, so that no character is cut in half.
            if (plain.codePointCount(0, plain.length) <= limit) return plain
            return plain.substring(0, plain.offsetByCodePoints(0, limit - 1)).trimEnd() + "…"
        }
    }
}

/** While a step is the user's, the screen is theirs: every screen action is refused until it is released. */
class HandoverGate {
    @Volatile
    var card: Handover? = null
        private set

    fun hold(next: Handover) {
        card = next
    }

    fun release() {
        card = null
    }

    fun requireFree() {
        if (card != null) throw ScreenException(
            "The step was handed to the user with screen_handover; nothing was done. Screen actions stay off until they send a new message " +
                "or go back to omp. End your turn and say in one line what is left for them.",
        )
    }
}
