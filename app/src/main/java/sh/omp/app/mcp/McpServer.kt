package sh.omp.app.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import sh.omp.app.acp.obj
import sh.omp.app.acp.string
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class ToolResult(val text: String, val jpeg: ByteArray? = null, val isError: Boolean = false)

class Tool(
    val name: String,
    val description: String,
    val schema: JsonObject,
    /** The one kind of conversation it is offered to; every kind when null. */
    val only: String? = null,
    val call: suspend (JsonObject) -> ToolResult,
) {
    /** Its result can carry what another app shows. */
    private val showsScreen get() = name.startsWith("screen_") || name == "app_open"
    /** Its result can carry the user's mail and documents. */
    private val showsService get() = name.startsWith("service_")
    internal fun offeredTo(kind: String) = (only == null || only == kind) && !(kind == McpServer.NO_SCREEN && (showsScreen || showsService))
}

internal fun phoneTool(
    name: String, description: String, properties: JsonObjectBuilder.() -> Unit, required: List<String>, only: String? = null, call: suspend (JsonObject) -> ToolResult,
) = Tool(name, description, buildJsonObject {
    put("type", "object")
    putJsonObject("properties", properties)
    putJsonArray("required") { required.forEach { add(it) } }
}, only, call)

/** MCP over Streamable HTTP on loopback. Other apps can reach the port, so every request needs [token]. */
class McpServer(private val name: String, tools: List<Tool>, /** What one kind of conversation is told on connecting. */ private val instructions: (kind: String) -> String? = { null }) {
    /** Takes what the extension in assets/omp/mobile.ts reports. Called on a worker thread. */
    @Volatile
    var onReport: (JsonObject) -> Unit = {}
    /** The address for one kind of conversation, which decides the tools it is offered. */
    fun urlFor(kind: String?) = if (kind == null) url else "$url?as=$kind"
    val reportUrl get() = url.replace("/mcp", REPORT)

    private val tools = tools.associateBy { it.name }
    private val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    private val workers = ThreadPoolExecutor(0, MAX_CLIENTS, 60, TimeUnit.SECONDS, SynchronousQueue(), { Thread(it, "mcp").apply { isDaemon = true } })

    val url = "http://127.0.0.1:${socket.localPort}/mcp"
    val token: String = ByteArray(32).also(SecureRandom()::nextBytes).let(Base64.getUrlEncoder().withoutPadding()::encodeToString)

    fun start() {
        Thread({
            while (true) {
                // Any app can knock here, so too many at once are turned away and must not end the app.
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    Thread.sleep(1_000)
                    continue
                }
                try {
                    workers.execute { serve(client) }
                } catch (_: RejectedExecutionException) {
                    client.close()
                }
            }
        }, "mcp-accept").apply { isDaemon = true }.start()
    }

    private fun serve(client: Socket) {
        try {
            client.use {
                it.soTimeout = 30_000
                val (status, body) = respond(BufferedInputStream(it.getInputStream()))
                val bytes = body.toByteArray()
                val head = "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                it.getOutputStream().run { write(head.toByteArray()); write(bytes); flush() }
            }
        } catch (_: IOException) {
            // The client went away.
        }
    }

    private fun respond(input: InputStream): Pair<String, String> {
        val request = line(input).split(' ')
        val headers = HashMap<String, String>()
        while (true) {
            val header = line(input)
            if (header.isEmpty()) break
            if (headers.size == MAX_HEADERS) return "431 Request Header Fields Too Large" to ""
            headers[header.substringBefore(':').lowercase()] = header.substringAfter(':').trim()
        }
        val authorized = MessageDigest.isEqual(headers["authorization"].orEmpty().toByteArray(), "Bearer $token".toByteArray())
        if (!authorized) return "401 Unauthorized" to ""
        // GET would open a server-to-client stream; this server never sends on its own.
        if (request.first() != "POST") return "405 Method Not Allowed" to ""
        val length = headers["content-length"]?.toIntOrNull() ?: return "411 Length Required" to ""
        if (length !in 0..MAX_BODY) return "413 Content Too Large" to ""
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) return "400 Bad Request" to ""
            read += n
        }
        val message = try {
            Json.parseToJsonElement(String(body)) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return "400 Bad Request" to ""
        if (request.getOrNull(1) == REPORT) {
            onReport(message)
            return "202 Accepted" to ""
        }
        val id = message["id"] ?: return "202 Accepted" to ""
        return "200 OK" to handle(request.getOrNull(1).orEmpty().substringAfter("?as=", ""), id, message.string("method"), message.obj("params") ?: JsonObject(emptyMap())).toString()
    }

    private fun handle(kind: String, id: JsonElement, method: String?, params: JsonObject): JsonObject {
        val result = when (method) {
            "initialize" -> buildJsonObject {
                put("protocolVersion", params.string("protocolVersion") ?: "2025-06-18")
                putJsonObject("capabilities") { putJsonObject("tools") {} }
                putJsonObject("serverInfo") { put("name", name); put("version", "0.1.0") }
                instructions(kind)?.let { put("instructions", it) }
            }
            "ping" -> JsonObject(emptyMap())
            "tools/list" -> buildJsonObject {
                putJsonArray("tools") {
                    tools.values.filter { it.offeredTo(kind) }.forEach { tool ->
                        addJsonObject {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("inputSchema", tool.schema)
                        }
                    }
                }
            }
            "tools/call" -> {
                val tool = tools[params.string("name")]?.takeIf { it.offeredTo(kind) } ?: return error(id, -32602, "Unknown tool: ${params.string("name")}")
                call(tool, params.obj("arguments") ?: JsonObject(emptyMap()))
            }
            else -> return error(id, -32601, "Method not found: $method")
        }
        return buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("result", result) }
    }

    private fun call(tool: Tool, arguments: JsonObject): JsonObject {
        val result = try {
            runBlocking { tool.call(arguments) }
        } catch (e: Exception) {
            // The model reads this and can correct itself.
            ToolResult(e.message ?: e.toString(), isError = true)
        }
        return buildJsonObject {
            putJsonArray("content") {
                addJsonObject { put("type", "text"); put("text", result.text) }
                result.jpeg?.let {
                    addJsonObject {
                        put("type", "image")
                        put("mimeType", "image/jpeg")
                        put("data", Base64.getEncoder().encodeToString(it))
                    }
                }
            }
            put("isError", result.isError)
        }
    }

    private fun error(id: JsonElement, code: Int, message: String) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        putJsonObject("error") { put("code", code); put("message", message) }
    }

    private fun line(input: InputStream): String {
        val out = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) throw IOException("closed")
            if (c == '\n'.code) return out.toString().trimEnd('\r')
            if (out.length >= MAX_LINE) throw IOException("header too long")
            out.append(c.toChar())
        }
    }

    companion object {
        /** Conversations that must not see other apps or connected services. */
        const val NO_SCREEN = "noscreen"
        private const val MAX_BODY = 4 shl 20
        private const val MAX_HEADERS = 64
        private const val MAX_CLIENTS = 32
        private const val MAX_LINE = 16 shl 10
        private const val REPORT = "/report"
    }
}
