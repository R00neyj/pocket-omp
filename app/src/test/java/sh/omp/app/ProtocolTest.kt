package sh.omp.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.acp.JsonRpcPeer
import sh.omp.app.acp.RpcException
import sh.omp.app.companion.COMPANION
import sh.omp.app.mcp.McpServer
import sh.omp.app.mcp.Tool
import sh.omp.app.mcp.ToolResult
import sh.omp.app.mcp.instructions
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.HttpURLConnection
import java.net.URL

class ProtocolTest {
    private val empty = JsonObject(emptyMap())

    private class Wire {
        val fromAgent = PipedOutputStream()
        val toAgent = PipedInputStream(1 shl 16)
        val closed = CompletableDeferred<Unit>()
        val peer = JsonRpcPeer(
            PipedInputStream(fromAgent, 1 shl 16), PipedOutputStream(toAgent), CoroutineScope(Dispatchers.IO),
            onNotification = { _, _ -> },
            onRequest = { method, _ -> if (method == "known") JsonPrimitive("yes") else throw RpcException(-32601, "no") },
            onClosed = { closed.complete(Unit) },
        ).apply { start() }
        private val reader = toAgent.bufferedReader()
        fun say(line: String) { fromAgent.write("$line\n".toByteArray()); fromAgent.flush() }
        fun hear(): String = reader.readLine()
    }

    @Test
    fun matchesRepliesByIdAndSkipsStrayOutput() = runBlocking {
        val wire = Wire()
        val first = async(Dispatchers.IO) { wire.peer.request("a", empty) }
        wire.hear()
        val second = async(Dispatchers.IO) { wire.peer.request("b", empty) }
        wire.hear()
        wire.say("warning: not json")
        wire.say("""{"jsonrpc":"2.0","id":2,"result":"two"}""")
        wire.say("""{"jsonrpc":"2.0","id":1,"result":"one"}""")
        assertEquals(JsonPrimitive("one"), first.await())
        assertEquals(JsonPrimitive("two"), second.await())
    }

    @Test
    fun answersRequestsAndReportsUnknownMethods() {
        val wire = Wire()
        wire.say("""{"jsonrpc":"2.0","id":0,"method":"known","params":{}}""")
        assertEquals("""{"jsonrpc":"2.0","id":0,"result":"yes"}""", wire.hear())
        wire.say("""{"jsonrpc":"2.0","id":1,"method":"other"}""")
        assertTrue("-32601" in wire.hear())
    }

    @Test
    fun agentExitFailsPendingRequests() = runBlocking {
        val wire = Wire()
        val reply = async(Dispatchers.IO) { runCatching { wire.peer.request("a", empty) } }
        wire.hear()
        wire.fromAgent.close()
        assertTrue(reply.await().exceptionOrNull() is IOException)
        wire.closed.await()
        assertThrows(IOException::class.java) { runBlocking { wire.peer.request("b", empty) } }
        Unit
    }

    @Test
    fun onlyWorkingSessionsAreToldAboutThePhone() {
        assertNull(instructions(COMPANION, "파이"))
        assertTrue("app_open" in instructions("", "파이")!!)
        assertFalse("app_open" in instructions(McpServer.NO_SCREEN, "파이")!!)
        assertTrue("ask 파이 there" in instructions("", "파이")!!)
    }

    private val server = McpServer("test", listOf(
        Tool("echo", "", empty) { ToolResult(it.toString()) },
        Tool("fail", "", empty) { throw IllegalStateException("broken") },
    )).apply { start() }

    private fun post(body: String, token: String? = server.token): Pair<Int, String> {
        val connection = URL(server.url).openConnection() as HttpURLConnection
        connection.doOutput = true
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        connection.outputStream.use { it.write(body.toByteArray()) }
        val code = connection.responseCode
        return code to if (code == 200) connection.inputStream.bufferedReader().readText() else ""
    }

    @Test
    fun mcpRejectsCallersWithoutTheToken() {
        val list = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""
        assertEquals(401, post(list, null).first)
        assertEquals(401, post(list, "wrong").first)
        assertEquals(200, post(list).first)
    }

    @Test
    fun mcpCallsToolsAndReturnsFailuresToTheModel() {
        fun call(name: String) = post(buildJsonObject {
            put("id", 1)
            put("method", "tools/call")
            put("params", buildJsonObject { put("name", name); put("arguments", buildJsonObject { put("한글", "값") }) })
        }.toString()).second
        assertTrue("한글" in call("echo"))
        assertTrue(call("fail").let { "broken" in it && "\"isError\":true" in it })
        assertTrue("-32602" in call("missing"))
        assertEquals(202, post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").first)
    }
}
