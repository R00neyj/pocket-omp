package sh.omp.app

/*
 * Every pattern starts at a fixed word or prefix that must not continue a longer run, and repeats a single
 * class of characters or looks ahead a bounded distance. Text from other apps can therefore not make matching
 * slower than linear.
 */

private val PRIVATE_KEY = Regex(
    "-----BEGIN [A-Z0-9 ]{0,40}PRIVATE KEY(?: BLOCK)?-----[\\s\\S]*?(?:-----END [A-Z0-9 ]{0,40}PRIVATE KEY(?: BLOCK)?-----|$)",
)

private val PREFIXED_KEY = Regex(
    "(?<![A-Za-z0-9_-])(?:" +
        // OpenAI and Anthropic. A digit is asked for, so that a hyphenated name is not taken for a key.
        "sk-(?=[A-Za-z_-]{0,200}+[0-9])[A-Za-z0-9_-]{20,}+" +
        "|(?:sk|rk)_(?:live|test)_[A-Za-z0-9]{16,}+" +
        "|AIza[A-Za-z0-9_-]{30,}+|ya29\\.[A-Za-z0-9_-]{20,}+|GOCSPX-[A-Za-z0-9_-]{20,}+" +
        "|(?:AKIA|ASIA)[A-Z0-9]{16}(?![A-Za-z0-9])" +
        "|gh[pousr]_[A-Za-z0-9]{30,}+|github_pat_[A-Za-z0-9_]{30,}+|glpat-[A-Za-z0-9_-]{20,}+" +
        "|xox[abposr]-[A-Za-z0-9-]{10,}+|xapp-[A-Za-z0-9-]{10,}+" +
        "|(?:hf|npm|gsk)_[A-Za-z0-9]{30,}+|xai-[A-Za-z0-9]{30,}+" +
        // JSON web tokens.
        "|eyJ[A-Za-z0-9_-]{5,}+\\.[A-Za-z0-9_-]{5,}+\\.[A-Za-z0-9_-]*+" +
        ")",
)

private val BEARER = Regex(
    "(?<![A-Za-z])(bearer\\s++)(?=[A-Za-z._~+/=-]{0,200}+[0-9])[A-Za-z0-9._~+/=-]{16,}+",
    RegexOption.IGNORE_CASE,
)

private const val SEPARATOR = "[\"']?\\s*+(?::=|=>|[:=：])\\s*+"

/** `password: x`. Only ASCII values, so that a Korean sentence after the colon stays. */
private val PASSWORD = Regex(
    "(?<![A-Za-z])((?:password|passwd|passcode|pwd|비밀번호|비번|암호)$SEPARATOR)(?!\\[hidden )" +
        "(?:\"[ !#-~]{1,200}\"|'[ -&(-~]{1,200}'|[!#-&(-~]{3,}+)",
    RegexOption.IGNORE_CASE,
)

/** Words that are also ordinary ones; their value has to look random: letters and digits, eight or more. */
private val NAMED_KEY = Regex(
    "(?<![A-Za-z])((?:api[_-]?key|access[_-]?key|secret(?:[_-]?access)?[_-]?key|secret|token|API ?키|토큰)$SEPARATOR[\"']?)" +
        "(?=[A-Za-z._~+/=-]{0,200}+[0-9])(?=[0-9._~+/=-]{0,200}+[A-Za-z])[A-Za-z0-9._~+/=-]{8,}+",
    RegexOption.IGNORE_CASE,
)

private const val HIDDEN_KEY = "[hidden key]"
private const val HIDDEN_PASSWORD = "[hidden password]"

/**
 * [text] with secrets of well-known shapes replaced. For text of the screen and of notifications before the
 * model sees it or it is stored. It knows shapes, not secrets: others pass, and pictures are not looked at.
 */
fun hideSecrets(text: String): String {
    var out = PRIVATE_KEY.replace(text, HIDDEN_KEY)
    out = PREFIXED_KEY.replace(out, HIDDEN_KEY)
    out = BEARER.replace(out) { it.groupValues[1] + HIDDEN_KEY }
    out = PASSWORD.replace(out) { it.groupValues[1] + HIDDEN_PASSWORD }
    return NAMED_KEY.replace(out) { it.groupValues[1] + HIDDEN_KEY }
}
