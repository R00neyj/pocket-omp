package sh.omp.app

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.io.path.createTempDirectory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import sh.omp.app.acp.SessionUsage
import sh.omp.app.acp.Spent
import sh.omp.app.acp.parseLimits
import sh.omp.app.acp.readUsage
import sh.omp.app.acp.sessionName

class UsageTest {
    private val now = Instant.parse("2026-12-30T00:00:00Z").toEpochMilli()

    private fun reply(id: String, time: String, tokens: Int, cost: Double) =
        """{"type":"message","id":"$id","timestamp":"$time","message":{"role":"assistant","usage":{"totalTokens":$tokens,"cost":{"total":$cost}}}}"""

    @Test
    fun sumsPastBrokenAndUnknownLinesByPeriodWithSubagents() {
        val root = createTempDirectory().toFile()
        try {
            val folder = File(root, "--p--").apply { mkdirs() }
            File(folder, "2026_abc.jsonl").writeText(
                listOf(
                    """{"type":"title","title":"Name","v":1}""",
                    """{"type":"session","id":"abc","cwd":"/work/p","title":"Old name"}""",
                    reply("a", "2026-12-29T00:00:00.000Z", 100, 1.0),
                    reply("b", "2026-12-10T00:00:00.000Z", 10, 0.5),
                    reply("c", "2026-10-01T00:00:00.000Z", 9999, 9.0),
                    """{"usage": broken""",
                    """["usage"]""",
                    """{"type":"something_new","id":"n","timestamp":"2026-12-29T00:00:00Z","usage":{"totalTokens":7}}""",
                    """{"type":"message","id":"u","timestamp":"2026-12-29T00:00:00Z","message":{"role":"user","content":"\"usage\":"}}""",
                    """{"type":"message","id":"x","timestamp":"never","message":{"role":"assistant","usage":{"totalTokens":5}}}""",
                    """{"type":"message","id":"y","timestamp":"2026-12-29T00:00:00Z","message":{"role":"assistant","usage":null}}""",
                ).joinToString("\n"),
            )
            // No totalTokens: the parts are added.
            File(folder, "2026_abc").apply { mkdirs() }.resolve("Sub.jsonl").writeText(
                """{"type":"model_usage","id":"m","timestamp":"2026-12-29T00:00:00Z","usage":{"input":1,"output":2,"cacheRead":3,"cacheWrite":4}}""",
            )
            // A fork repeats its parent's lines, which were spent once.
            File(folder, "2027_def.jsonl").writeText(reply("a", "2026-12-29T00:00:00.000Z", 100, 1.0))

            val only = readUsage(root, now, ZoneOffset.UTC).single()
            assertEquals("abc", only.id)
            assertEquals("/work/p", only.cwd)
            assertEquals("Name", only.title)
            assertEquals(Spent(110, 1.0), only.week)
            assertEquals(Spent(120, 1.5), only.month)
            assertEquals(mapOf(LocalDate.parse("2026-12-29").toEpochDay() to Spent(110, 1.0), LocalDate.parse("2026-12-10").toEpochDay() to Spent(10, 0.5)), only.days)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aPeriodIsWholeDaysWhereTheUserIs() {
        val root = createTempDirectory().toFile()
        try {
            // It is the 30th, 09:00 in Seoul: the week began with the 24th there.
            File(root, "--p--").apply { mkdirs() }.resolve("2026_abc.jsonl")
                .writeText(reply("a", "2026-12-23T14:59:59Z", 1, 1.0) + "\n" + reply("b", "2026-12-23T15:00:00Z", 2, 2.0))
            val only = readUsage(root, now, ZoneId.of("Asia/Seoul")).single()
            assertEquals(Spent(2, 2.0), only.week)
            assertEquals(Spent(3, 3.0), only.month)
            assertEquals(Spent(2, 2.0), only.days[LocalDate.parse("2026-12-24").toEpochDay()])
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun linksInTheSessionsFolderAreNotFollowed() {
        val root = createTempDirectory().toFile()
        try {
            val folder = File(root, "--p--").apply { mkdirs() }
            val children = File(folder, "2026_abc").apply { mkdirs() }
            children.resolve("Sub.jsonl").writeText(reply("a", "2026-12-29T00:00:00Z", 5, 1.0))
            try {
                for (name in listOf("one", "two")) Files.createSymbolicLink(File(children, name).toPath(), children.toPath())
                Files.createSymbolicLink(File(root, "--q--").toPath(), folder.toPath())
            } catch (e: IOException) {
                assumeTrue("links cannot be made here", false)
            }
            assertEquals(Spent(5, 1.0), readUsage(root, now).single().month)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun theAssistantsConversationGoesByItsName() {
        val own = SessionUsage("a", "/home/companion", "first words", 0, Spent(), Spent())
        assertEquals("Pi", sessionName(own, "/home/companion", "Pi", "Untitled task", "Untitled"))
        val other = own.copy(cwd = "/home/p", title = null)
        assertEquals("Listed", sessionName(other, "/home/companion", "Pi", "Listed", "Untitled"))
        assertEquals("Untitled", sessionName(other, "/home/companion", "Pi", " ", "Untitled"))
    }

    @Test
    fun readsLimitsFromWhateverOmpGives() {
        val reply = Json.parseToJsonElement(
            """{"reports":[
              {"provider":"anthropic","metadata":{"email":"a@b.c"},"limits":[
                {"id":"5h","label":"Claude 5 Hour","window":{"label":"5 Hour","resetsAt":123},"amount":{"usedFraction":0.25,"unit":"percent"}},
                {"id":"x","label":"Extra","amount":{"remaining":4.5,"unit":"usd"}},
                {"id":"y","label":"Over","amount":{"used":150,"limit":100,"unit":"requests"}},
                {"amount":{}}]},
              {"provider":"openai-codex","limits":[]},
              {"limits":[]}]}""",
        ).jsonObject
        val (first, second) = parseLimits(reply)
        assertEquals("a@b.c", first.account)
        assertEquals(listOf(0.75, null, 0.0), first.limits.map { it.left })
        assertNull(first.limits[0].window)
        assertEquals(123L, first.limits[0].resetsAt)
        assertEquals(emptyList<Any>(), second.limits)
        assertEquals(emptyList<Any>(), parseLimits(Json.parseToJsonElement("{}").jsonObject))
    }
}
