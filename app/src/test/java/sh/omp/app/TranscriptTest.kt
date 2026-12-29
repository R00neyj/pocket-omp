package sh.omp.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import sh.omp.app.acp.Entry
import sh.omp.app.acp.Transcript

class TranscriptTest {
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
    fun turnEndSettlesOpenCalls() {
        apply("""{"sessionUpdate":"tool_call","toolCallId":"t","title":"x","status":"in_progress"}""")
        transcript.finishTurn()
        assertEquals("cancelled", (transcript.entries.single() as Entry.Tool).status)
    }
}
