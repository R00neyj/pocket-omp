package sh.omp.app

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.env.parseInput
import sh.omp.app.env.parseSettings

/** Excerpts of `omp config list` of omp 19.8.16, with and without `--json`. */
class OmpConfigTest {
    private val json = """
        {
          "symbolPreset": { "value": "unicode", "type": "enum", "description": "Glyph set" },
          "tui.titlePrefix": { "value": "a (b|c)", "type": "string", "description": "" },
          "display.usage.items": { "value": ["turn.time"], "type": "array", "description": "" },
          "composer.tokenRate": { "value": false, "type": "boolean", "description": "" },
          "compaction.thresholdTokens": { "value": -1, "type": "number", "description": "" },
          "searxng.token": { "redacted": true, "type": "string", "description": "" },
          "auth.broker.token": { "type": "string", "description": "" },
          "live.apiKey": { "value": "plain", "type": "string", "description": "" },
          "secrets.enabled": { "value": "auto", "type": "enum", "description": "" }
        }
    """.trimIndent()

    private val plain = listOf(
        "Settings:",
        "",
        "[appearance]",
        "  symbolPreset = unicode (unicode|nerd|ascii)",
        "  tui.titlePrefix = a (b|c) (string)",
        "  display.usage.items = [\"turn.time\"] (array)",
        "  composer.tokenRate = false (boolean)",
        "",
        "[providers]",
        "  searxng.token = ******** (string)",
        "  secrets.enabled = \u001B[33mauto\u001B[39m \u001B[2m(auto|on|off)\u001B[22m",
    ).joinToString("\r\n")

    private val settings = parseSettings(json, plain).associateBy { it.key }

    @Test
    fun groupsAndChoicesComeFromThePlainList() {
        assertEquals("appearance", settings.getValue("symbolPreset").group)
        assertEquals(listOf("unicode", "nerd", "ascii"), settings.getValue("symbolPreset").choices)
        assertEquals(listOf("auto", "on", "off"), settings.getValue("secrets.enabled").choices)
        // Parentheses in a string value are not choices.
        assertTrue(settings.getValue("tui.titlePrefix").choices.isEmpty())
        // A key the plain list leaves out falls back to its first part.
        assertEquals("compaction", settings.getValue("compaction.thresholdTokens").group)
    }

    @Test
    fun credentialsAreNeverHeld() {
        for (key in listOf("searxng.token", "live.apiKey")) {
            assertTrue(key, settings.getValue(key).hidden)
            assertNull(key, settings.getValue(key).value)
        }
        val unset = settings.getValue("auth.broker.token")
        assertTrue(unset.secret)
        assertFalse(unset.hidden)
        assertFalse(settings.getValue("composer.tokenRate").secret)
        assertFalse(settings.getValue("compaction.thresholdTokens").secret)
        assertFalse(settings.getValue("secrets.enabled").secret)
    }

    @Test
    fun typedTextIsCheckedForItsType() {
        // A number is handed to omp as the text that was typed.
        assertEquals(JsonPrimitive("-1"), parseInput("number", " -1 "))
        for (bad in listOf("", "abc", "NaN", "1f", "1e999")) assertNull(bad, parseInput("number", bad))
        assertEquals("""["a",1,true,null]""", parseInput("array", """["a", 1, true, null]""").toString())
        assertNull(parseInput("array", "[a]"))
        assertNull(parseInput("array", "{}"))
        assertNull(parseInput("record", "[]"))
        assertNull(parseInput("record", """{"a": allow}"""))
        assertEquals("""{"a":"allow"}""", parseInput("record", """{ "a": "allow" }""").toString())
        assertEquals(JsonPrimitive("x y"), parseInput("string", " x y "))
    }
}
