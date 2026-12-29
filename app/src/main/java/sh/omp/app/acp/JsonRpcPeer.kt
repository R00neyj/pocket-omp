package sh.omp.app.acp

import sh.omp.app.i18n.say
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class RpcException(val code: Int, message: String) : Exception(message)

/** Newline-delimited JSON-RPC 2.0 in both directions, as ACP uses over stdio. */
class JsonRpcPeer(
    private val input: InputStream,
    output: OutputStream,
    private val scope: CoroutineScope,
    /** Called on the reader thread, in arrival order. */
    private val onNotification: (method: String, params: JsonObject) -> Unit,
    private val onRequest: suspend (method: String, params: JsonObject) -> JsonElement,
    private val onClosed: () -> Unit,
    private val name: String = "omp",
) {
    private val writer = output.bufferedWriter()
    private val nextId = AtomicLong()
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonElement>>()

    @Volatile
    private var closed = false

    fun start() {
        Thread(::readLoop, "acp-reader").apply { isDaemon = true }.start()
    }

    suspend fun request(method: String, params: JsonObject): JsonElement {
        val id = nextId.incrementAndGet()
        val reply = CompletableDeferred<JsonElement>()
        pending[id] = reply
        if (closed) throw IOException(say("fail.ended", "name" to name))
        try {
            withContext(Dispatchers.IO) {
                send(buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("method", method)
                    put("params", params)
                })
            }
            // Awaited in the caller's context, so it resumes in order with the notifications around the reply.
            return reply.await()
        } finally {
            pending.remove(id)
        }
    }

    fun notify(method: String, params: JsonObject) = send(buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", method)
        put("params", params)
    })

    private fun send(message: JsonObject) = synchronized(writer) {
        writer.write(message.toString())
        writer.write("\n")
        writer.flush()
    }

    private fun readLoop() {
        try {
            input.bufferedReader().forEachLine { line ->
                val message = try {
                    Json.parseToJsonElement(line) as? JsonObject
                } catch (_: SerializationException) {
                    null // Not protocol traffic: a stray print from a tool or plugin.
                }
                if (message != null) dispatch(message)
            }
        } catch (_: IOException) {
            // The process went away; handled as a close below.
        }
        closed = true
        pending.values.forEach { it.completeExceptionally(IOException(say("fail.ended", "name" to name))) }
        onClosed()
    }

    private fun dispatch(message: JsonObject) {
        val method = message.string("method")
        val id = message["id"]
        val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
        when {
            method != null && id != null -> scope.launch(Dispatchers.IO) { answer(id, method, params) }
            method != null -> onNotification(method, params)
            else -> {
                val reply = pending[(id as? JsonPrimitive)?.content?.toLongOrNull() ?: return] ?: return
                val error = message.obj("error")
                if (error == null) reply.complete(message["result"] ?: JsonNull)
                else reply.completeExceptionally(RpcException(error.int("code") ?: 0, describe(error)))
            }
        }
    }

    private suspend fun answer(id: JsonElement, method: String, params: JsonObject) {
        val response = try {
            val result = onRequest(method, params)
            buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("result", result) }
        } catch (e: RpcException) {
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                putJsonObject("error") { put("code", e.code); put("message", e.message) }
            }
        }
        try {
            send(response)
        } catch (_: IOException) {
            // The agent exited while the user was deciding.
        }
    }

    private fun describe(error: JsonObject): String {
        val message = error.string("message") ?: say("fail.unknown")
        val details = error.obj("data")?.string("details") ?: return message
        return "$message: $details"
    }
}
