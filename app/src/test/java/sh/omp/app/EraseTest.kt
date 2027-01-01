package sh.omp.app

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sh.omp.app.companion.erase
import sh.omp.app.companion.eraseFiles
import sh.omp.app.companion.saidAround
import sh.omp.app.companion.string

class EraseTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var last: String? = null
    private var count = 0

    private fun entry(id: String, type: String, rest: String): String {
        val line = """{"type":"$type","id":"$id","parentId":${last?.let { "\"$it\"" }},"timestamp":"2026-12-28T00:00:%02d.000Z",$rest}""".format(count++)
        last = id
        return line
    }

    private fun user(id: String, text: String) = entry(id, "message", """"message":{"role":"user","content":[{"type":"text","text":${JsonPrimitive(text)}}]}""")
    private fun answer(id: String, text: String) = entry(id, "message", """"message":{"role":"assistant","content":[{"type":"text","text":${JsonPrimitive(text)}}]}""")
    private fun call(id: String, tool: String, about: String) =
        entry(id, "message", """"message":{"role":"assistant","content":[{"type":"thinking","thinking":"$about"},{"type":"toolCall","id":"c$id","name":"mcp__phone_$tool","arguments":{"q":"$about"}}]}""")
    private fun result(id: String, tool: String, text: String) =
        entry(id, "message", """"message":{"role":"toolResult","toolName":"mcp__phone_$tool","content":[{"type":"text","text":"$text"}],"details":{"raw":"$text"}}""")
    private fun summary(id: String, from: String) =
        entry(id, "compaction", """"summary":"SECRET summed up","shortSummary":"SECRET","firstKeptEntryId":"$from","tokensBefore":9,"method":"remote","details":{"a":"SECRET"},"preserveData":{"b":"SECRET"}""")

    private val chat by lazy {
        listOf(
            """{"type":"title","v":1,"title":"t","pad":"   "}""",
            """{"type":"session","version":3,"id":"s","timestamp":"2026-12-28T00:00:00.000Z","cwd":"/x"}""",
            user("u1", "안녕"), answer("a1", "네"),
            entry("h1", "custom", """"customType":"committed-head","data":{"systemPrompt":["SECRET note"]}"""),
            user("u2", "SECRET 이야기"), call("a2", "read", "SECRET"), result("r2", "read", "SECRET, see local://7.log"),
            entry("m1", "model_change", """"model":"x""""), answer("a3", "SECRET 답"),
            user("u3", "날씨는?"), answer("a4", "맑아요"),
            summary("k1", "u2"),
            user("u4", "찾아줘"), call("a5", "chat_search", "x"), result("r5", "chat_search", "[u2] SECRET"), answer("a6", "찾았어요"),
            summary("k2", "u4"),
            user("u5", "SECRET 지워줘"), call("a7", "chat_erase", "SECRET"), result("r7", "chat_erase", "agreed"), answer("a8", "지울게요"),
        )
    }

    private fun entries(lines: List<String>) = lines.map { Json.parseToJsonElement(it).jsonObject }

    @Test
    fun nothingOfItIsLeftAndTheRestHoldsTogether() {
        val erased = erase(chat, setOf("a3"))!!
        assertFalse(erased.lines.joinToString("\n").contains("SECRET"))
        val left = entries(erased.lines)
        assertEquals(listOf("s", "u1", "a1", "m1", "u3", "a4", "k1", "u4", "a5", "r5", "a6", "k2"), left.mapNotNull { it["id"].string() })
        // One line of entries, none pointing to one that is gone.
        val chain = left.drop(3)
        chain.zipWithNext { a, b -> assertEquals(a["id"], b["parentId"]) }
        val summaries = left.filter { it["type"].string() == "compaction" }
        assertEquals(listOf("m1", "u4"), summaries.map { it["firstKeptEntryId"].string() })
        assertTrue(summaries.none { "preserveData" in it || "method" in it })
        val text = summaries.last()["summary"].string()!!
        assertTrue("user: 날씨는?" in text && "assistant: 맑아요" in text && "찾아줘" !in text)
        assertEquals(setOf("7"), erased.logs)
        // Untouched lines stay as they are: omp writes the title in place.
        assertEquals(chat.take(3), erased.lines.take(3))
    }

    @Test
    fun aSummaryFromBeforeStays() {
        val early = listOf(user("u1", "a"), answer("a1", "b"), entry("k1", "compaction", """"summary":"early","firstKeptEntryId":"a1","method":"remote""""), user("u2", "x"), answer("a2", "y"))
        val erased = erase(early, setOf("u2"))!!
        assertEquals(early.take(3), erased.lines)
        assertNull(erase(early, setOf("zz")))
    }

    @Test
    fun theUserSeesAllThatGoesAndTheFilesAreChanged() {
        val file = File(folder.root, "2026_s.jsonl").apply { writeText(chat.joinToString("\n") + "\nbroken SECRET") }
        val logs = File(folder.root, "2026_s/local").apply { mkdirs() }
        File(logs, "7.log").writeText("SECRET")
        File(logs, "8.log").writeText("else")
        val other = File(folder.root, "2025_o.jsonl").apply { writeText("{}") }
        assertEquals(listOf("SECRET 이야기", "SECRET 답"), saidAround(listOf(other, file), setOf("u2")).map { it.text })
        assertTrue(eraseFiles(listOf(other, file), setOf("u2")).isNotEmpty())
        assertFalse("SECRET" in file.readText())
        assertEquals(listOf("8.log"), logs.list()!!.toList())
        assertEquals("{}", other.readText())
        // Done again after a crash, it changes nothing.
        val once = file.readText()
        assertTrue(eraseFiles(listOf(file), setOf("u2")).isEmpty())
        assertEquals(once, file.readText())
    }
}
