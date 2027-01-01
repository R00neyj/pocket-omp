package sh.omp.app

import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlin.io.path.createTempDirectory
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.companion.recentChat

class ChatTest {
    private val now = Instant.parse("2026-12-31T07:00:00Z")
    private val seoul = ZoneId.of("Asia/Seoul")

    private fun line(role: String, text: String, at: String) =
        """{"type":"message","timestamp":"$at","message":{"role":"$role","content":[{"type":"text","text":${JsonPrimitive(text)}}]}}"""

    private fun chat(vararg lines: String): List<String> {
        val root = createTempDirectory().toFile()
        try {
            File(root, "--other--").apply { mkdirs() }.resolve("2026_abd.jsonl").writeText(line("user", "다른 대화", "2026-12-31T06:00:00Z"))
            File(root, "--home--").apply { mkdirs() }.resolve("2026_abc.jsonl").writeText(lines.joinToString("\n"))
            return recentChat(root, "abc", now, seoul)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun bothSidesOfTheRightChatAreKeptWithoutToolsAndAppContext() {
        assertEquals(
            listOf("2026-12-31 14:00 assistant: 민수님께 보낼 초안: 내일 봬요", "2026-12-31 14:05 user: 내가 다듬어서 보냈어"),
            chat(
                line("user", "오래된 말", "2026-12-20T00:00:00Z"),
                line("assistant", "**민수님**께 보낼 초안:\n\n내일 봬요", "2026-12-31T05:00:00Z"),
                line("toolResult", "화면 내용", "2026-12-31T05:01:00Z"),
                line("user", "내가 다듬어서 보냈어\n\n<app-context>\nnow: x\n</app-context>", "2026-12-31T05:05:00Z"),
                "{ broken",
            ),
        )
    }

    @Test
    fun aLongChatIsCutToItsEnd() {
        val lines = chat(*Array(50) { line("user", "$it " + "가".repeat(1000), "2026-12-31T05:00:00Z") })
        assertEquals(30, lines.size)
        assertTrue(lines.last().substringAfter("user: ").startsWith("49 "))
        assertTrue(lines.all { it.length < 450 })
    }

    @Test
    fun noChatIsNoTrouble() = assertEquals(emptyList<String>(), recentChat(File("no such folder"), "abc", now, seoul))
}
