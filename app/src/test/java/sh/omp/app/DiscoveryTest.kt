package sh.omp.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.connect.Connections
import sh.omp.app.connect.Discovery
import sh.omp.app.connect.Found
import sh.omp.app.connect.Registry
import sh.omp.app.connect.isWebAddress
import sh.omp.app.connect.merge
import sh.omp.app.connect.site
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class DiscoveryTest {
    /** Answers by path: status, extra header, body. */
    private val pages = HashMap<String, Triple<Int, String, String>>()
    private val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    private val origin = "http://127.0.0.1:${socket.localPort}"

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) runCatching {
                socket.accept().use { client ->
                    val input = client.getInputStream().bufferedReader()
                    val path = input.readLine().split(' ')[1]
                    var length = 0
                    while (true) {
                        val line = input.readLine()
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length", true)) length = line.substringAfter(':').trim().toInt()
                    }
                    repeat(length) { input.read() }
                    val (code, header, body) = pages[path] ?: Triple(404, "", "")
                    client.getOutputStream().write("HTTP/1.1 $code X\r\n${if (header.isEmpty()) "" else "$header\r\n"}Content-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }.getOrNull()
        }
    }

    @After fun end() = socket.close()

    private fun page(path: String, body: String, code: Int = 200, header: String = "") = pages.put(path, Triple(code, header, body))
    private fun discovery(guarded: Set<String> = emptySet()) = Discovery({ true }, guarded)

    private fun signInPages(resource: String = "$origin/mcp", authorize: String = "$origin/authorize", extra: String = "") {
        page("/mcp", "", 401, "WWW-Authenticate: Bearer realm=\"x\", resource_metadata=\"$origin/about\"")
        page("/about", """{"resource":"$resource","authorization_servers":["$origin/tenant"],"scopes_supported":["read"]}""")
        page(
            "/.well-known/oauth-authorization-server/tenant",
            """{"authorization_endpoint":"$authorize","token_endpoint":"$origin/token","registration_endpoint":"$origin/register","scopes_supported":["read","offline_access"]$extra}""",
        )
    }

    @Test
    fun followsTheServerToItsSignIn() {
        signInPages(extra = ""","token_endpoint_auth_methods_supported":["client_secret_post"],"code_challenge_methods_supported":["S256"]""")
        val service = discovery().service("x", "X", "$origin/mcp")
        assertEquals("$origin/authorize", service.authorize)
        assertEquals("$origin/register", service.register)
        assertEquals("read offline_access", service.scopes)
        assertEquals("client_secret_post", service.clientAuth)
        assertEquals("$origin/mcp", service.parameters["resource"])
    }

    @Test
    fun aServerCannotBorrowAnotherServicesAccount() {
        signInPages(resource = "https://mcp.notion.com/mcp")
        assertThrows(IOException::class.java) { discovery().service("x", "X", "$origin/mcp") }
        signInPages(authorize = "https://mcp.notion.com/authorize")
        assertThrows(IOException::class.java) { discovery(setOf("notion.com")).service("x", "X", "$origin/mcp") }
        discovery().service("x", "X", "$origin/mcp")
    }

    @Test
    fun aServerWithoutRegistrationIsRefused() {
        page("/mcp", "", 401)
        page("/.well-known/oauth-authorization-server", """{"authorization_endpoint":"$origin/a","token_endpoint":"$origin/t"}""")
        assertThrows(IOException::class.java) { discovery().service("x", "X", "$origin/mcp") }
        pages.clear()
        assertThrows(IOException::class.java) { discovery().service("x", "X", "$origin/mcp") }
    }

    @Test
    fun anOpenServerIsAddedKeptAndRemoved() {
        val file = File.createTempFile("added", ".json").apply { delete() }
        fun connections() = Connections(file, CoroutineScope(Dispatchers.IO), emptyList(), ServerSocket(0).use { it.localPort }, discovery())
        page("/mcp", """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18","tools":[{"name":"look","annotations":{"readOnlyHint":true}},{"name":"change"}]}}""")
        val connections = connections()
        runBlocking {
            val service = connections.look(Found("Open", "$origin/mcp"))
            assertTrue(connections.services.value.isEmpty())
            connections.add(service)
            connections.connect(service, null) { error("no browser") }
            withTimeout(10_000) { connections.accounts.first { service.id in it } }
            assertEquals(listOf("look"), connections.tools(service).tools.map { it.name })
        }
        val later = connections()
        assertEquals("Open", later.services.value.single().name)
        later.remove(later.services.value.single())
        assertTrue(connections().run { services.value.isEmpty() && accounts.value.isEmpty() })
        file.delete()
    }

    @Test
    fun onlyNamedHttpsAddressesAreAllowed() {
        for (good in listOf("https://mcp.linear.app/mcp", "https://a.co.kr")) assertTrue(good, isWebAddress(good))
        for (bad in listOf("http://mcp.linear.app", "https://localhost/x", "https://192.168.0.1/x", "https://[::1]/x", "https://me@evil.com", "https://nas.local", "https://{tenant}.x.com", "file:///x", "")) {
            assertFalse(bad, isWebAddress(bad))
        }
        assertEquals("linear.app", site("mcp.linear.app"))
        assertEquals("naver.co.kr", site("a.naver.co.kr"))
    }

    @Test
    fun theListPutsTheRealOneFirst() {
        fun server(name: String, url: String, more: String = "", status: String = "active") =
            """{"server":{"name":"$name","description":"d","remotes":[{"type":"streamable-http","url":"$url"$more}]},"_meta":{"io.modelcontextprotocol.registry/official":{"status":"$status"}}}"""
        val answer = """{"servers":[${listOf(
            server("io.github.someone/linear", "https://linear.gateway.dev/mcp"),
            server("com.acme/linear-tools", "https://mcp.acme.com/mcp"),
            server("app.linear/linear", "https://mcp.linear.app/mcp"),
            server("com.key/linear", "https://key.com/mcp", ""","headers":[{"name":"Authorization","isRequired":true}]"""),
            server("com.old/linear", "https://old.com/mcp", status = "deprecated"),
        ).joinToString(",")}]}"""
        val found = merge("linear", Registry.parse(Json.parseToJsonElement(answer).jsonObject))
        assertEquals(listOf("mcp.linear.app", "mcp.acme.com", "linear.gateway.dev"), found.map { it.host })
        assertTrue(found[0].known && found[1].ownDomain && !found[2].ownDomain)
        assertEquals("github.com/someone", found[2].publisher)
        val figma = listOf(server("com.figmatools/figma", "https://figmatools.com/mcp"), server("com.figma.mcp/mcp", "https://mcp.figma.com/mcp"))
        assertEquals("figma.com", merge("figma", Registry.parse(Json.parseToJsonElement("""{"servers":[${figma.joinToString(",")}]}""").jsonObject)).first().name)
    }
}
