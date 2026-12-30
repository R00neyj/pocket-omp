package sh.omp.app.connect

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import sh.omp.app.acp.obj
import sh.omp.app.acp.string
import sh.omp.app.i18n.say
import java.io.IOException
import java.io.InputStream
import java.io.Reader
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

internal class HttpException(val code: Int, detail: String) : IOException("HTTP $code $detail".trim())

/** The client half of MCP over Streamable HTTP, as far as calling tools needs it. */
internal object McpClient {
    class Session(val id: String?, val version: String)

    private const val VERSION = "2025-06-18"
    private const val MAX_ANSWER = 8 shl 20

    /** What every conversation with a server begins with. */
    internal fun greeting() = message("initialize", buildJsonObject {
        put("protocolVersion", VERSION)
        putJsonObject("capabilities") {}
        putJsonObject("clientInfo") { put("name", "pocket-omp"); put("version", "1") }
    })

    fun open(url: String, token: String): Session {
        val connection = send(url, token, null, greeting())
        val result = answer(connection)
        val session = Session(connection.getHeaderField("Mcp-Session-Id"), result.string("protocolVersion") ?: VERSION)
        send(url, token, session, buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/initialized") }).disconnect()
        return session
    }

    fun request(url: String, token: String, session: Session, method: String, params: JsonObject): JsonObject =
        answer(send(url, token, session, message(method, params)))

    private fun message(method: String, params: JsonObject) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", 1)
        put("method", method)
        put("params", params)
    }

    private fun send(url: String, token: String, session: Session?, body: JsonObject): HttpURLConnection {
        val connection = connection(url, "application/json")
        connection.setRequestProperty("Accept", "application/json, text/event-stream")
        // Some servers are open to everyone.
        if (token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $token")
        if (session != null) {
            connection.setRequestProperty("MCP-Protocol-Version", session.version)
            session.id?.let { connection.setRequestProperty("Mcp-Session-Id", it) }
        }
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = connection.responseCode
        if (code !in 200..299) throw HttpException(code, connection.errorStream?.use(::brief).orEmpty())
        return connection
    }

    private fun answer(connection: HttpURLConnection): JsonObject = connection.inputStream.use { input ->
        val reader = input.bufferedReader()
        val reply = if (connection.contentType.orEmpty().startsWith("text/event-stream")) readEvents(reader) else parse(read(reader))
        reply.obj("error")?.let { throw IOException(it.string("message") ?: it.toString()) }
        reply.obj("result") ?: throw IOException("Empty answer")
    }

    internal fun read(reader: Reader): String {
        val text = StringBuilder()
        val buffer = CharArray(1 shl 14)
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) return text.toString()
            text.append(buffer, 0, count)
            if (text.length > MAX_ANSWER) throw IOException("The answer is too large")
        }
    }

    /** The reply among the server's events. The stream may stay open after it. */
    internal fun readEvents(reader: java.io.BufferedReader): JsonObject {
        val data = StringBuilder()
        var total = 0
        while (true) {
            val line = reader.readLine()
            if (line.isNullOrEmpty()) {
                if (data.isNotEmpty()) parse(data.toString()).takeIf { "result" in it || "error" in it }?.let { return it }
                data.clear()
                if (line == null) throw IOException("The connection closed before the answer")
                continue
            }
            total += line.length
            if (total > MAX_ANSWER) throw IOException("The answer is too large")
            if (line.startsWith("data:")) {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.removePrefix("data:").removePrefix(" "))
            }
        }
    }
}

/** Knocks without a token: the status, and how the server says to sign in. */
internal fun probe(url: String): Pair<Int, String?> {
    val connection = connection(url, "application/json")
    connection.setRequestProperty("Accept", "application/json, text/event-stream")
    connection.outputStream.use { it.write(McpClient.greeting().toString().toByteArray()) }
    return (connection.responseCode to connection.getHeaderField("WWW-Authenticate")).also { connection.disconnect() }
}

internal fun getJson(url: String): JsonObject {
    val connection = connection(url, "application/json")
    connection.requestMethod = "GET"
    connection.doOutput = false
    connection.readTimeout = 20_000
    connection.setRequestProperty("Accept", "application/json")
    if (connection.responseCode != 200) throw HttpException(connection.responseCode, "").also { connection.disconnect() }
    return parse(connection.inputStream.use { McpClient.read(it.bufferedReader()) })
}

internal fun postForm(url: String, fields: Map<String, String>): JsonObject = post(url, "application/x-www-form-urlencoded", form(fields))

internal fun postJson(url: String, body: JsonObject): JsonObject = post(url, "application/json", body.toString())

internal fun form(fields: Map<String, String>) = fields.entries.joinToString("&") { (key, value) -> URLEncoder.encode(key, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8") }

private fun post(url: String, type: String, body: String): JsonObject {
    val connection = connection(url, type)
    connection.setRequestProperty("Accept", "application/json")
    connection.outputStream.use { it.write(body.toByteArray()) }
    val code = connection.responseCode
    if (code !in 200..299) throw HttpException(code, connection.errorStream?.use(::brief).orEmpty())
    val text = connection.inputStream.use { it.bufferedReader().readText() }
    // Taking a token back is answered with nothing.
    return if (text.isBlank()) JsonObject(emptyMap()) else parse(text)
}

private fun connection(url: String, type: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = 15_000
    readTimeout = 120_000
    // A redirect must not carry the token to another place.
    instanceFollowRedirects = false
    requestMethod = "POST"
    doOutput = true
    setRequestProperty("Content-Type", type)
}

private fun parse(text: String): JsonObject = try {
    Json.parseToJsonElement(text) as? JsonObject
} catch (_: SerializationException) {
    null
} ?: throw IOException("The answer is not JSON")

/** What an error page says, in one short line. */
private fun brief(input: InputStream): String {
    val buffer = CharArray(2000)
    val text = String(buffer, 0, input.bufferedReader().read(buffer).coerceAtLeast(0))
    val json = try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: SerializationException) {
        null
    }
    return (json?.string("error_description") ?: (json?.get("error") as? JsonPrimitive)?.content ?: json?.obj("error")?.string("message") ?: json?.string("message") ?: text)
        .replace(Regex("\\s+"), " ").take(300)
}

/** Reads the browser's return from a sign-in and answers with a page that leads back to the app. Null when it is something else. */
internal fun receive(visitor: Socket, state: String): Map<String, String>? {
    visitor.soTimeout = 5_000
    val input = visitor.getInputStream().bufferedReader()
    val request = line(input).split(' ')
    // The rest is read too, or closing the connection could cut the answer off.
    for (i in 0..100) if (line(input).isEmpty()) break
    val target = request.getOrNull(1).orEmpty()
    val query = if (request.first() == "GET" && target.startsWith("/callback?")) parseQuery(target.substringAfter('?')) else emptyMap()
    val mine = query["state"] == state
    val page = if (mine) returnPage() else ""
    val bytes = page.toByteArray()
    visitor.getOutputStream().run {
        write("HTTP/1.1 ${if (mine) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
        write(bytes)
        flush()
    }
    return query.takeIf { mine }
}

internal fun parseQuery(query: String): Map<String, String> = query.split('&').filter { it.isNotEmpty() }.associate {
    URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
}

private fun line(input: Reader): String {
    val out = StringBuilder()
    while (true) {
        val c = input.read()
        if (c < 0) throw IOException("closed")
        if (c == '\n'.code) return out.toString().trimEnd('\r')
        if (out.length >= 16 shl 10) throw IOException("too long")
        out.append(c.toChar())
    }
}

/** Browsers may refuse to leave by themselves, so there is a link too. */
private fun returnPage() = """<!doctype html><meta name="viewport" content="width=device-width"><title>omp</title>
<body style="font:17px sans-serif;display:grid;place-items:center;height:90vh;margin:0"><a href="pocket-omp://connected">${say("connections.return")}</a>
<script>location.href="pocket-omp://connected"</script>"""
