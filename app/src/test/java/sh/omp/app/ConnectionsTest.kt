package sh.omp.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.acp.Entry
import sh.omp.app.acp.Transcript
import sh.omp.app.connect.Client
import sh.omp.app.connect.actionKey
import sh.omp.app.connect.productName
import sh.omp.app.connect.Connections
import sh.omp.app.connect.McpClient
import sh.omp.app.connect.RemoteTool
import sh.omp.app.connect.SERVICES
import sh.omp.app.connect.Service
import sh.omp.app.connect.describe
import sh.omp.app.connect.parseQuery
import sh.omp.app.connect.text
import sh.omp.app.mcp.McpServer
import sh.omp.app.mcp.Tool
import sh.omp.app.mcp.ToolResult
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import kotlin.concurrent.thread

class ConnectionsTest {
    private val empty = JsonObject(emptyMap())
    private val file = File.createTempFile("connections", ".json").apply { delete() }
    private val remote = McpServer("remote", listOf(Tool("add", "Adds", empty) { ToolResult("added $it") }, Tool("share", "Shares", empty) { ToolResult("shared") })).apply { start() }

    /** Answers token requests in turn and keeps what was asked. */
    private val asked = ArrayList<Map<String, String>>()
    private val answers = ArrayDeque<Pair<Int, String>>()
    private val tokens = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))

    init {
        thread(isDaemon = true) {
            while (!tokens.isClosed) runCatching {
                tokens.accept().use { client ->
                    val input = client.getInputStream().bufferedReader()
                    var length = 0
                    while (true) {
                        val line = input.readLine()
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length", true)) length = line.substringAfter(':').trim().toInt()
                    }
                    val body = CharArray(length).also { var read = 0; while (read < length) read += input.read(it, read, length - read) }
                    asked += parseQuery(String(body))
                    val (code, text) = answers.removeFirst()
                    client.getOutputStream().write("HTTP/1.1 $code X\r\nContent-Length: ${text.length}\r\nConnection: close\r\n\r\n$text".toByteArray())
                }
            }
        }
    }

    @After fun end() {
        tokens.close()
        file.delete()
    }

    private val tokenUrl = "http://127.0.0.1:${tokens.localPort}/token"
    private val service = Service("s", "S", remote.url, "https://example.com/authorize", tokenUrl, tokenUrl, canWrite = true)
    private val port = ServerSocket(0).use { it.localPort }
    private val scoped = Service(
        "g", "G", remote.url, "https://example.com/authorize", tokenUrl, tokenUrl, scopes = "read", canWrite = true, writeScope = "write", writing = setOf("add"),
        also = listOf(tokenUrl),
    )
    private fun connections() = Connections(file, CoroutineScope(Dispatchers.IO), listOf(service, scoped), port)

    private fun visit(url: String): Int = (URL(url).openConnection() as HttpURLConnection).responseCode

    private fun signIn(connections: Connections, service: Service = this.service, writes: Boolean = false, scope: String? = null) = runBlocking {
        connections.connect(service, Client("me", "hidden"), writes) { address ->
            val sent = parseQuery(address.substringAfter('?'))
            assertEquals(scope, sent["scope"])
            thread {
                assertEquals(404, visit("${connections.redirect}?code=evil&state=guess"))
                assertEquals(200, visit("${connections.redirect}?code=good&state=${sent["state"]}"))
            }
        }
        withTimeout(10_000) { connections.waiting.first { it == null } }
    }

    @Test
    fun signsInRenewsAndCalls() {
        val connections = connections()
        answers += 200 to """{"access_token":"stale","refresh_token":"r1","expires_in":3600}"""
        signIn(connections)
        assertNull(connections.failure.value)
        assertEquals("good", asked[0]["code"])
        assertEquals("hidden", asked[0]["client_secret"])
        // The server refuses "stale", so it is renewed once and the new refresh token is kept.
        answers += 200 to """{"access_token":"${remote.token}","refresh_token":"r2","expires_in":3600}"""
        runBlocking {
            assertEquals(emptyList<String>(), connections.tools(service).tools.map { it.name })
            val refused = assertThrows(IllegalArgumentException::class.java) { runBlocking { connections.call(service, "add", empty) } }
            assertTrue("reading only" in refused.message!!)
            connections.setWrites(service, true)
            assertEquals("added {\"a\":1}", text(connections.call(service, "add", JsonObject(mapOf("a" to JsonPrimitive(1))))))
        }
        assertEquals("r1", asked[1]["refresh_token"])
        assertEquals(2, asked.size)
        // A new start of the app reads the same accounts.
        assertEquals("r2", connections().accounts.value.getValue("s").refresh)
        assertTrue(connections().accounts.value.getValue("s").writes)
    }

    @Test
    fun aSignInTakenBackIsShownAsEnded() {
        val connections = connections()
        answers += 200 to """{"access_token":"stale","refresh_token":"r1","expires_in":3600}"""
        signIn(connections)
        answers += 400 to """{"error":"invalid_grant"}"""
        val failed = assertThrows(IllegalStateException::class.java) { runBlocking { connections.tools(service) } }
        assertTrue("has ended" in failed.message!!)
        assertTrue(connections.accounts.value.getValue("s").ended)
    }

    private fun answer(scope: String) = 200 to """{"access_token":"${remote.token}","refresh_token":"r","expires_in":3600,"scope":"$scope"}"""

    @Test
    fun changingThingsNeedsThePermissionFromTheService() {
        val connections = connections()
        fun account() = connections.accounts.value.getValue("g")
        answers += answer("read")
        signIn(connections, scoped, scope = "read")
        connections.setWrites(scoped, true)
        assertFalse(account().writes)
        // Unticked on the service's page.
        answers += answer("read")
        signIn(connections, scoped, writes = true, scope = "read write")
        assertFalse(account().writes)
        assertEquals("g", connections.failure.value?.first)
        answers += answer("read write")
        signIn(connections, scoped, writes = true, scope = "read write")
        assertTrue(account().writes)
        assertNull(connections.failure.value)
        // Off and on again needs no other sign-in.
        connections.setWrites(scoped, false)
        connections.setWrites(scoped, true)
        assertTrue(account().writes)
        // Its second server is down, which must not take the first one with it.
        repeat(2) { answers += 500 to "" }
        val listing = runBlocking { connections.tools(scoped) }
        assertEquals(listOf("add"), listing.tools.map { it.name })
        assertTrue("500" in listing.missing!!)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { connections.call(scoped, "share", empty) } }
    }

    @Test
    fun disconnectingKeepsAnotherServiceOfTheSameClient() {
        val connections = connections()
        answers += answer("")
        signIn(connections)
        answers += answer("read")
        signIn(connections, scoped, scope = "read")
        answers += 200 to ""
        connections.disconnect(service)
        Thread.sleep(300)
        assertEquals(2, asked.size)
        connections.disconnect(scoped)
        repeat(50) { if (asked.size < 3) Thread.sleep(50) }
        assertEquals("r", asked[2]["token"])
    }

    @Test
    fun aRefusalInTheBrowserConnectsNothing() {
        val connections = connections()
        connections.connect(service, Client("me", null)) { address ->
            thread { visit("${connections.redirect}?error=access_denied&state=${parseQuery(address.substringAfter('?'))["state"]}") }
        }
        runBlocking { withTimeout(10_000) { connections.waiting.first { it == null } } }
        assertEquals("s" to "access_denied", connections.failure.value)
        assertTrue(connections.accounts.value.isEmpty())
    }

    @Test
    fun cancellingFreesThePort() = runBlocking {
        val connections = connections()
        connections.connect(service, Client("me", null)) {}
        connections.cancel()
        withTimeout(10_000) { connections.waiting.first { it == null } }
        assertNull(connections.failure.value)
        ServerSocket(port).close()
    }

    @Test
    fun readsTheReplyAmongServerEvents() {
        val stream = "event: message\ndata: {\"method\":\"notifications/progress\"}\n\ndata: {\"id\":1,\ndata: \"result\":{\"ok\":true}}\n\n"
        assertEquals("""{"ok":true}""", McpClient.readEvents(stream.reader().buffered())["result"].toString())
        assertThrows(java.io.IOException::class.java) { McpClient.readEvents("data: {\"method\":\"x\"}\n\n".reader().buffered()) }
    }

    @Test
    fun aStepSaysWhichServiceDidWhat() {
        val transcript = Transcript()
        transcript.apply(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"sessionUpdate":"tool_call","toolCallId":"1","title":"mcp__phone_service_call","rawInput":{"service":"drive","tool":"update_doc","arguments":{}}}""",
            ) as JsonObject,
        )
        val step = transcript.entries.single() as Entry.Tool
        assertEquals("Google Docs", productName(step.service!!, step.action))
        assertEquals("service.update", actionKey("drive", step.action!!))
        assertEquals("Google Drive", productName("drive", "search_files"))
        assertEquals("service.search", actionKey("notion", "notion-search"))
        assertEquals("service.draft", actionKey("gmail", "create_draft"))
        assertEquals("service.read", actionKey("gmail", "list_drafts"))
        // Looks something up, although "resolve" sounds like a change.
        assertNull(actionKey("context7", "resolve-library-id"))
    }

    @Test
    fun longInstructionsComeOnlyForTheToolsAskedAbout() {
        val tools = listOf(RemoteTool("a", "Finds pages. " + "x".repeat(5000), empty, true), RemoteTool("b", "Reads one", empty, true))
        assertEquals("a: Finds pages\nb: Reads one", describe(tools, emptyList()))
        assertTrue("xxxx" in describe(tools, listOf("a")) && "Reads one" !in describe(tools, listOf("a")))
        assertTrue("There are: a, b" in assertThrows(IllegalArgumentException::class.java) { describe(tools, listOf("c")) }.message!!)
    }

    @Test
    fun aLongAnswerIsCutBetweenCharacters() {
        fun answer(words: String) = text(JsonObject(mapOf("content" to JsonArray(listOf(JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to JsonPrimitive(words))))))))
        val whole = "a".repeat(24_000)
        assertEquals(whole, answer(whole))
        // The pair sits across the limit, so it goes as a whole.
        val cut = answer("a".repeat(23_999) + "\uD83D\uDE00" + "bc")
        assertTrue(cut.startsWith("a".repeat(23_999) + "\n\n[4 more characters were cut."))
    }

    @Test
    fun googleIsAskedForLittle() {
        for (google in SERVICES.filter { it.register == null }) assertTrue(google.scopes!!.endsWith(".readonly"))
        val mail = SERVICES.first { it.id == "gmail" }
        assertEquals("https://www.googleapis.com/auth/gmail.drafts", mail.writeScope)
        assertTrue(mail.writing!!.none { "send" in it || "reply" in it || "forward" in it })
        assertFalse("share_file" in SERVICES.first { it.id == "drive" }.writing!!)
        assertEquals("https://www.googleapis.com/auth/drive.file", SERVICES.first { it.id == "drive" }.writeScope)
    }
}
