package sh.omp.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.companion.ServiceNews
import sh.omp.app.connect.Connections
import sh.omp.app.connect.SERVICES
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Collections

/** The answers follow the output schemas of Google's Gmail and Drive MCP reference. */
class ServiceNewsTest {
    private val since = Instant.parse("2026-12-30T00:00:00Z")
    private val calls = Collections.synchronizedList(ArrayList<Pair<String, JsonObject>>())

    private fun news(on: Set<String>, limit: Duration = Duration.ofSeconds(5), answers: (tool: String, arguments: JsonObject) -> String) = ServiceNews(
        { on },
        { _, tool, arguments -> calls.add(tool to arguments); wrap(answers(tool, arguments)) },
        { ZoneOffset.UTC },
        { Instant.parse("2026-12-30T08:00:00Z") },
        limit,
    )

    private fun wrap(text: String) = buildJsonObject {
        putJsonArray("content") { addJsonObject { put("type", "text"); put("text", text) } }
    }

    private fun thread(id: String, subject: String, snippet: String = "hello", labels: String = """"INBOX","UNREAD"""", date: String = "2026-12-30T07:00:00Z", sender: String = "kim@example.com", names: String = """[{"emailAddress":"kim@example.com","displayName":"Kim"}]""") =
        """{"id":"$id","messageCount":1,"messages":[{"id":"m$id","subject":${q(subject)},"snippet":${q(snippet)},"sender":"$sender","date":"$date","labelIds":[$labels],"addressDisplayNames":$names}]}"""

    private fun q(text: String) = Json.encodeToString(kotlinx.serialization.serializer<String>(), text)
    private fun threads(vararg list: String) = """{"threads":[${list.joinToString(",")}]}"""

    private fun gmail(inbox: String, drafts: String = "{}") = news(setOf("gmail")) { tool, arguments ->
        when {
            tool == "list_drafts" -> drafts
            arguments["query"].toString().contains("in:inbox") -> inbox
            else -> "{}"
        }
    }

    @Test
    fun mailAndDraftsBecomeShortLines() = runBlocking {
        val inbox = threads(
            thread("1", "Lunch", "Are you free?"),
            thread("2", "Replied", labels = """"SENT""""),
            thread("3", "Question", labels = """"INBOX"""", sender = "lee@example.com", names = "[]"),
            thread("4", "Receipt", labels = """"INBOX","CATEGORY_UPDATES""""),
            thread("5", "Old", date = "2026-12-29T23:00:00Z"),
        )
        val drafts = """{"drafts":[{"id":"d","subject":"Report","toRecipients":["boss@example.com"],"date":"2026-12-29T10:00:00Z","snippet":"Draft text","plaintextBody":"BODY"},
            {"id":"e","subject":"Ancient","date":"2026-01-01T00:00:00Z"}]}"""
        val lines = gmail(inbox, drafts).read(since).single().lines
        assertEquals(
            listOf(
                "[unread] 12-30 07:00 · Kim · Lunch · Are you free?",
                "[read, no reply] 12-30 07:00 · lee@example.com · Question · hello",
                "[unsent draft] 12-29 10:00 · to boss@example.com · Report · Draft text",
            ),
            lines,
        )
        assertTrue(calls.all { it.first in setOf("search_threads", "list_drafts") })
        assertTrue(calls.first().second["query"].toString().contains("after:2026/12/29"))
    }

    @Test
    fun codesAndPasswordResetsAreLeftOutAndSecretsHidden() = runBlocking {
        val inbox = threads(
            thread("1", "Your verification code", "123456 is your code"),
            thread("2", "인증번호 안내", "인증번호 [482910]를 입력해 주세요"),
            thread("3", "Reset your password", "Click the link"),
            thread("4", "비밀번호 재설정 안내", "링크를 눌러 주세요"),
            thread("5", "Keys", "token: abc123def456ghi"),
        )
        val lines = gmail(inbox).read(since).single().lines
        assertEquals(listOf("[unread] 12-30 07:00 · Kim · Keys · token: [hidden key]"), lines)
    }

    @Test
    fun controlCharactersAndLengthAndCountAreBounded() = runBlocking {
        val inbox = threads(*(1..50).map { thread("$it", "a\r\nb\u0007\u202Ec\u2028d", "x".repeat(1000)) }.toTypedArray())
        val drafts = """{"drafts":[{"id":"d","subject":"Kept","date":"2026-12-30T01:00:00Z"}]}"""
        val lines = gmail(inbox, drafts).read(since).single().lines
        assertEquals(30, lines.size)
        assertTrue(lines.all { it.length <= 300 })
        assertTrue(lines.first().contains("a b c d"))
        assertTrue(lines.last().startsWith("[unsent draft]"))
    }

    @Test
    fun emptyAndOddAnswersGiveNothing() = runBlocking {
        for (answer in listOf("{}", """{"threads":[]}""", """{"threads":"x","drafts":7,"files":{}}""", """{"threads":[1,{},{"messages":[]}],"files":[null,{}]}""", "not json", "[]")) {
            assertTrue(answer, news(setOf("gmail", "drive")) { _, _ -> answer }.read(since).isEmpty())
        }
    }

    @Test
    fun aFailingServiceDoesNotTakeTheOtherWithIt() = runBlocking {
        val sections = news(setOf("gmail", "drive")) { tool, _ ->
            if (tool == "search_files" || tool == "list_recent_files") throw IOException("HTTP 500")
            if (tool == "list_drafts") """{"drafts":[{"subject":"S"}]}""" else throw IllegalStateException("not connected")
        }.read(since)
        assertEquals(listOf(Pair("Gmail", listOf("[unsent draft] · S"))), sections.map { it.title to it.lines })
        val error = ServiceNews({ setOf("gmail") }, { _, _, _ -> buildJsonObject { put("isError", true) } })
        assertTrue(error.read(since).isEmpty())
    }

    @Test
    fun aSlowServiceIsLeftBehind() = runBlocking {
        val started = System.nanoTime()
        val sections = news(setOf("gmail"), Duration.ofMillis(200)) { _, _ -> Thread.sleep(3_000); "{}" }.read(since)
        assertTrue(sections.isEmpty())
        assertTrue(System.nanoTime() - started < 2_000_000_000L)
    }

    @Test
    fun filesSharedChangedOrCommentedByOthers() = runBlocking {
        val changed = """{"files":[
            {"id":"a","title":"Plan","modifiedTime":"2026-12-30T05:00:00Z","lastModifyingUserName":"Lee","lastModifyingUserEmail":"lee@example.com"},
            {"id":"b","title":"Mine","modifiedTime":"2026-12-30T06:00:00Z","lastModifyingUserName":"Me","lastModifyingUserEmail":"me@example.com"},
            {"id":"c","title":"Talk","modifiedTime":"2026-12-30T04:00:00Z","lastModifyingUserEmail":"me@example.com","lastCommentedTime":"2026-12-30T04:00:00Z"}]}"""
        val recent = """{"files":[{"id":"d","title":"New","owner":"park@example.com","sharedWithMeTime":"2026-12-30T07:00:00.123Z","modifiedTime":"2026-01-01T00:00:00Z"},
            {"id":"e","title":"Unknown editor","modifiedTime":"2026-12-30T07:00:00Z"},
            {"id":"a","title":"Plan"}]}"""
        val sections = news(setOf("drive")) { tool, arguments ->
            when {
                tool == "list_recent_files" -> recent
                arguments["query"].toString().contains("owner") -> """{"files":[{"id":"z","owner":"me@example.com"}]}"""
                else -> changed
            }
        }.read(since)
        assertEquals(
            listOf(
                "[shared with you, owner park@example.com] 12-30 07:00 · New",
                "[changed by Lee] 12-30 05:00 · Plan",
                "[new comment] 12-30 04:00 · Talk",
            ),
            sections.single().lines,
        )
        assertTrue(calls.all { it.first in ServiceNews.ALLOWED.getValue("drive") })
    }

    @Test
    fun switchedOffServicesAreNotAsked() = runBlocking {
        assertTrue(news(emptySet()) { _, _ -> "{}" }.read(since).isEmpty())
        assertTrue(calls.isEmpty())
    }

    /** The switch is off at first, kept with the account and gone with it. No request leaves while it is off. */
    @Test
    fun theSwitchIsKeptWithTheAccount() = runBlocking {
        val file = File.createTempFile("connections", ".json").apply { deleteOnExit() }
        // An address nothing listens on: a request would fail, not answer.
        file.writeText("""{"accounts":{"gmail":{"client":{"id":""},"access":"t","expires":9999999999999,"writes":true}}}""")
        val gmail = SERVICES.first { it.id == "gmail" }
        fun open() = Connections(file, CoroutineScope(Dispatchers.IO))
        val first = open()
        assertFalse(first.accounts.value.getValue("gmail").briefs)
        assertTrue(ServiceNews(first).read(since).isEmpty())
        first.setBriefs(gmail, true)
        assertTrue(open().accounts.value.getValue("gmail").briefs)
        first.setWrites(gmail, false)
        assertTrue(open().accounts.value.getValue("gmail").briefs)
        // Without a way to revoke, so that nothing leaves the test.
        first.disconnect(sh.omp.app.connect.Service("gmail", "Gmail", gmail.url, "", "", ""))
        assertTrue(open().accounts.value.isEmpty())
    }
}
