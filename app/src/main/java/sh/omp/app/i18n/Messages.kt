package sh.omp.app.i18n

/**
 * Argument names of an ICU MessageFormat pattern mapped to their type ("" for a plain `{name}`),
 * or null when the pattern is malformed. Used to compare a translation with the English sentence,
 * which android.icu offers no way to do.
 */
internal fun messageArguments(pattern: String): Map<String, String>? {
    val found = HashMap<String, String>()
    return if (Scanner(pattern, found).message() == pattern.length) found else null
}

private val choosing = setOf("plural", "select", "selectordinal")

private class Scanner(private val text: String, private val found: MutableMap<String, String>) {
    private var at = 0
    private var broken = false

    /** Reads until an unmatched `}` or the end and returns where it stopped, or -1 if malformed. */
    fun message(): Int {
        while (at < text.length && !broken) {
            when (text[at]) {
                '}' -> break
                '{' -> argument()
                '\'' -> quoted()
                else -> at++
            }
        }
        return if (broken) -1 else at
    }

    // ICU: an apostrophe only starts quoting before a syntax character; `''` is a literal one.
    private fun quoted() {
        val next = text.getOrNull(at + 1)
        if (next == '\'') {
            at += 2
        } else if (next == '{' || next == '}' || next == '#' || next == '|') {
            val end = text.indexOf('\'', at + 2)
            at = if (end < 0) text.length else end + 1
        } else {
            at++
        }
    }

    private fun argument() {
        at++
        val name = word()
        if (name.isEmpty()) return fail()
        if (take('}')) return record(name, "")
        if (!take(',')) return fail()
        val type = word()
        if (type.isEmpty()) return fail()
        record(name, type)
        if (take('}')) return
        if (!take(',')) return fail()
        if (type in choosing) branches() else style()
    }

    private fun branches() {
        var other = false
        while (!broken && !take('}')) {
            val selector = word()
            if (selector.startsWith("offset:")) {
                if (selector.length == "offset:".length) word()
                continue
            }
            if (selector.isEmpty() || !take('{')) return fail()
            if (selector == "other") other = true
            message()
            if (!take('}')) return fail()
        }
        if (!other) fail()
    }

    private fun style() {
        var depth = 1
        while (at < text.length) {
            when (text[at++]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return
            }
        }
        fail()
    }

    private fun word(): String {
        skipSpaces()
        val start = at
        while (at < text.length && !text[at].isWhitespace() && text[at] !in "{},") at++
        return text.substring(start, at)
    }

    private fun take(c: Char): Boolean {
        skipSpaces()
        if (text.getOrNull(at) != c) return false
        at++
        return true
    }

    private fun skipSpaces() {
        while (at < text.length && text[at].isWhitespace()) at++
    }

    private fun record(name: String, type: String) {
        if (type.isNotEmpty() || name !in found) found[name] = type
    }

    private fun fail() {
        broken = true
    }
}
