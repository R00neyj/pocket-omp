package sh.omp.app.screen

/**
 * A message about to be sent, as the app itself reads it from the screen: the user is asked about these words, not
 * about what the model says it wrote. Equal drafts mean that the screen still holds what the user agreed to.
 */
data class Draft(val app: String, val to: String, /** What the button to press says; empty when nothing. */ val button: String, /** All that is written in the input fields, but for the recipient. */ val text: List<String>) {
    companion object {
        /** Invisible characters could reorder what the user reads. The joiner only builds emoji. */
        private val HIDDEN = Regex("[\\p{Cf}&&[^\\u200D]]|[\\p{Cc}&&[^\\n]]")
        private val SPACE = Regex("[\\s\\p{Z}]+")
        private val BETWEEN = Regex("[,;\\n]")

        private fun line(text: String) = text.replace(SPACE, " ").replace(HIDDEN, "").trim().trim(',', ';').trim()

        /** [fields] are the texts of the input fields, [words] what else is on screen. Throws when it cannot be shown to the user truthfully. */
        fun of(app: String, to: String, button: String, fields: List<String>, words: List<String>): Draft {
            val name = line(to)
            if (name.isEmpty()) throw ScreenException("Give the recipient, as the screen shows it.")
            val written = fields.filter { line(it).isNotEmpty() }
            val text = written.filter { line(it) != name }.map { it.replace(HIDDEN, "").trim() }
            if (text.isEmpty()) throw ScreenException("Nothing was sent: no input field holds a message. Write it with screen_type first. For photos or files alone, use screen_handover.")
            val named = written.any { line(it) == name } || words.any { word -> line(word) == name || word.split(BETWEEN).any { line(it) == name } }
            if (!named) throw ScreenException("Nothing was sent: \"$name\" is not on the screen. Give the recipient exactly as the screen shows it, such as the chat's title. If it is not shown, use screen_handover.")
            return Draft(app, name, line(button), text)
        }
    }
}

internal const val SEND_CHANGED = "Nothing was sent: the screen no longer shows what the user agreed to. Call screen_read, then screen_send again if it is still right."
internal const val SEND_UNCLEAR = "Nothing was sent: the button cannot be told apart from others. Use screen_handover."
