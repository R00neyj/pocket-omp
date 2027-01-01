package sh.omp.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import sh.omp.app.acp.AgentTask
import sh.omp.app.acp.Diff
import sh.omp.app.acp.Entry
import sh.omp.app.acp.Fingerprint
import sh.omp.app.acp.Transcript
import sh.omp.app.acp.compactDiff
import sh.omp.app.ui.changedLines
import sh.omp.app.ui.changesIn
import sh.omp.app.ui.mainStep

class TranscriptTest {
    @Test
    fun aFoldedRunIsNamedByWhatItChangedOrElseByWhatTookLongest() {
        fun tool(id: String, ms: Long, new: String? = null, status: String = "completed") =
            Entry.Tool(id, id, "other", status, diffs = listOfNotNull(new?.let { Diff("a", "", it) }), startedAt = 0, endedAt = ms)
        val look = tool("look", 9_000)
        val small = tool("small", 10, "a")
        val large = tool("large", 10, "a\nb\nc")
        assertEquals("large", mainStep(listOf(look, small, large))?.id)
        assertEquals("look", mainStep(listOf(tool("quick", 10), look))?.id)
        assertEquals("quick", mainStep(listOf(tool("quick", 10), tool("broken", 99, status = "failed")))?.id)
        assertEquals("broken", mainStep(listOf(tool("broken", 99, status = "failed")))?.id)
        assertEquals(null, mainStep(emptyList()))
    }

    private val transcript = Transcript()
    private fun apply(json: String) = transcript.apply(Json.parseToJsonElement(json).jsonObject)
    private fun chunk(kind: String, text: String, id: String) =
        apply("""{"sessionUpdate":"$kind","content":{"type":"text","text":"$text"},"messageId":"$id"}""")

    @Test
    fun joinsChunksOfOneMessageOnly() {
        chunk("agent_message_chunk", "He", "a")
        chunk("agent_message_chunk", "llo", "a")
        chunk("agent_message_chunk", "Next", "b")
        assertEquals(listOf("Hello", "Next"), transcript.entries.map { (it as Entry.Agent).text })
    }

    @Test
    fun toolUpdatesMergeAndDropTheEchoedCommand() {
        apply("""{"sessionUpdate":"tool_call","toolCallId":"t","title":"$ ls","kind":"execute","status":"pending"}""")
        apply("""{"sessionUpdate":"tool_call_update","toolCallId":"t","status":"completed","content":[
            {"type":"content","content":{"type":"text","text":"$ ls"}},
            {"type":"content","content":{"type":"text","text":"done\n"}},
            {"type":"content","content":{"type":"text","text":"done"}}]}""")
        val tool = transcript.entries.single() as Entry.Tool
        assertEquals("done", tool.output)
        assertEquals("\$ ls", tool.title)
        assertFalse(tool.running)
    }

    @Test
    fun sentMessageIsNotDuplicatedByItsEcho() {
        transcript.entries += Entry.User("hi")
        chunk("user_message_chunk", "hi", "u")
        assertEquals(1, transcript.entries.size)
    }

    @Test
    fun aCutDownDiffShowsTheSameLinesAndRemembersTheWholeText() {
        val long = (1..500).joinToString("\n") { "line $it" }
        val cases = listOf(
            null to long,
            long to "",
            long to long.replace("line 250", "changed"),
            long to long.replace("line 250\n", "line 250\n\n"),
            "\n$long" to long,
            "a\nx\nz" to "a\n" + "b\n".repeat(198) + "x\n" + "c\n".repeat(50) + "z",
            "x" to "b\n".repeat(198) + "x\nx\nend",
            // Room for one added line, and it is empty.
            (1..199).joinToString("\n") { "old $it" } to "\nnew\nend",
            "a\n" + (1..199).joinToString("\n") { "old $it" } + "\nz" to "a\n\nnew\nz",
            // An empty line beside an empty one.
            "x\n\nb" to "x\n\n\nb",
            "x\n\n\nb" to "x\n\nb",
            "x\n" to "x\n\n",
            "\nb" to "\n\nb",
            "\n" to "\n\n",
            "x\n\n" to "x\n",
        )
        for ((old, new) in cases) {
            val diff = compactDiff("f", old, new)
            assertEquals(changedLines(old.orEmpty(), new), changesIn(diff))
            assertEquals(Fingerprint.of(new), diff.whole ?: Fingerprint.of(diff.new))
        }
    }

    @Test
    fun aTaskUsesTheScreenUntilItSaysItIsDone() {
        val task = AgentTask("a", "/")
        fun call(title: String) { task.transcript.entries += Entry.Tool("t${task.transcript.entries.size}", title, "other", "completed") }
        fun state() = task.usesScreen to task.leftScreen
        call("bash")
        assertEquals(false to false, state())
        call("mcp__phone_app_open")
        call("bash")
        assertEquals(true to false, state())
        call("mcp__phone_screen_done")
        call("bash")
        assertEquals(false to true, state())
        call("mcp__phone_screen_read")
        assertEquals(true to false, state())
        task.transcript.entries += Entry.User("next")
        assertEquals(false to false, state())
    }

    /** As omp 19.8.16 and 19.9.1 send a call that has an intent. */
    @Test
    fun aToolIsKnownByItsNameWhenTheTitleIsItsIntent() {
        val task = AgentTask("a", "/").apply { running = true }
        fun call(id: String, name: String, input: String = "{}") = task.transcript.apply(Json.parseToJsonElement(
            """{"sessionUpdate":"tool_call","toolCallId":"$id","name":"$name","title":"메시지 보내기","kind":"other","status":"pending","rawInput":$input,"_meta":{"intent":"메시지 보내기"}}""",
        ).jsonObject)
        fun done(id: String) = task.transcript.apply(Json.parseToJsonElement("""{"sessionUpdate":"tool_call_update","toolCallId":"$id","status":"completed"}""").jsonObject)
        call("1", "mcp__phone_app_open")
        assertEquals(true to false, task.needsScreen to task.sending)
        done("1")
        call("2", "mcp__phone_screen_send")
        assertEquals(true, task.sending)
        done("2")
        assertEquals(true to false, task.needsScreen to task.sending)
        call("3", "mcp__phone_screen_done")
        assertEquals(false to true, task.needsScreen to task.leftScreen)
        call("4", "mcp__phone_service_call", """{"service":"notion","tool":"notion-search"}""")
        assertEquals("notion" to "notion-search", (task.transcript.entries.last() as Entry.Tool).run { service to action })
    }

    @Test
    fun turnEndSettlesOpenCalls() {
        apply("""{"sessionUpdate":"tool_call","toolCallId":"t","title":"x","status":"in_progress"}""")
        transcript.finishTurn()
        assertEquals("cancelled", (transcript.entries.single() as Entry.Tool).status)
    }
}
