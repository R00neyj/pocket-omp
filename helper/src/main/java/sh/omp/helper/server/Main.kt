package sh.omp.helper.server

import android.os.Looper
import android.util.Base64
import android.view.KeyEvent
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream
import java.lang.reflect.InvocationTargetException
import kotlin.system.exitProcess
import org.json.JSONArray
import org.json.JSONObject

/** A refusal the app tells apart by [code]. */
internal class Refused(val code: String, message: String = code) : RuntimeException(message)

/**
 * `CLASSPATH=<apk> app_process / sh.omp.helper.server.Main`, run as shell by the helper app over adb. One JSON object
 * per line in, one out. It decides nothing about what may be done: the app does, and nobody else holds this stream.
 */
object Main {
    private val screen = VirtualScreen()
    private val ui = Ui()

    @JvmStatic
    fun main(args: Array<String>) {
        // Only replies go to stdout; whatever the framework prints goes to stderr.
        val out = PrintStream(FileOutputStream(FileDescriptor.out), true, "UTF-8")
        System.setOut(System.err)
        try {
            @Suppress("DEPRECATION")
            Looper.prepareMainLooper()
            Workarounds.apply()
        } catch (e: Throwable) {
            out.println(JSONObject().put("ok", false).put("code", "STARTUP").put("error", describe(e)))
            exitProcess(1)
        }
        while (true) {
            val line = readLine() ?: break
            if (line.isNotBlank()) out.println(answer(line))
        }
        // The app is gone, and the hidden screen goes with it.
        try {
            screen.close()
        } catch (e: Throwable) {
            System.err.println("close: ${describe(e)}")
        }
        ui.disconnect()
        // Framework threads would keep the process alive.
        exitProcess(0)
    }

    private fun answer(line: String): JSONObject = try {
        run(JSONObject(line)).put("ok", true)
    } catch (e: Throwable) {
        JSONObject().put("ok", false).put("code", (e as? Refused)?.code ?: "FAILED").put("error", describe(e))
    }

    private fun run(request: JSONObject): JSONObject = when (val name = request.getString("do")) {
        "state" -> state()
        "watch" -> JSONObject().also { screen.watchOnPhone(request.getString("app"), request.getString("activity")) }
        "grant" -> grant(request.getString("app"), request.getString("permission"))
        "ask" -> JSONObject().also { screen.startOnPhone(request.getString("app"), request.getString("activity")) }
        "open" -> {
            screen.open(request.getString("app"), WIDTH, HEIGHT, DPI)
            ui.settle(screen.id(), opened = true)
            ui.fill(screen.id())
            JSONObject().put("borrowed", screen.borrowed())
        }
        "see" -> {
            // Before the look, so that what the picture shows lies between two looks.
            val picture = if (request.optBoolean("shot")) JSONObject().also(::addShot) else null
            ui.see(screen.id()).also { if (picture != null) it.put("jpeg", picture.getString("jpeg")) }
        }
        "shot" -> JSONObject().also(::addShot)
        "click" -> acting(request) { ui.click(screen.id(), request.getInt("id"), request.optBoolean("long")) }
        "point" -> acting(request) { Input.tap(screen.id(), request.getInt("x").toFloat(), request.getInt("y").toFloat(), if (request.optBoolean("long")) 700 else 50) }
        "swipe" -> acting(request) {
            Input.swipe(screen.id(), request.getInt("x1").toFloat(), request.getInt("y1").toFloat(), request.getInt("x2").toFloat(), request.getInt("y2").toFloat())
        }
        "set" -> acting(request) {
            ui.setText(screen.id(), if (request.has("id")) request.getInt("id") else null, request.getString("text"), request.optBoolean("submit")) { requireSame(request) }
        }
        "scroll" -> {
            var moved = false
            acting(request) { moved = ui.scroll(screen.id(), request.getInt("id"), request.optBoolean("up")) }.put("moved", moved)
        }
        "back" -> JSONObject().also {
            Input.key(screen.id(), KeyEvent.KEYCODE_BACK)
            ui.settle(screen.id())
        }
        "hand" -> JSONObject().put("app", screen.hand())
        "close" -> JSONObject().also {
            ui.forget()
            screen.close()
        }
        else -> throw IllegalArgumentException("unknown request $name")
    }

    /**
     * On Android 17 the first look of a new server failed where the next one worked (#46). Looking changes nothing, so
     * it is done again; what went wrong is told along.
     */
    private fun state(): JSONObject = try {
        screen.state()
    } catch (e: Exception) {
        Thread.sleep(AGAIN_MS)
        screen.state().put("first", describe(e))
    }

    /** Acts only while the screen still shows nothing but the apps the caller checked. */
    private fun acting(request: JSONObject, act: () -> Unit): JSONObject {
        requireSame(request)
        act()
        ui.settle(screen.id())
        return JSONObject()
    }

    private fun requireSame(request: JSONObject) {
        val checked = request.getJSONArray("expect").let { all -> List(all.length()) { all.getString(it) } }
        if (!checked.containsAll(ui.apps(screen.id()))) throw Refused("CHANGED")
    }

    private fun addShot(to: JSONObject) {
        to.put("jpeg", Base64.encodeToString(screen.jpeg(), Base64.NO_WRAP))
    }

    private fun grant(app: String, permission: String): JSONObject {
        val process = ProcessBuilder("pm", "grant", app, permission).redirectErrorStream(true).start()
        val said = process.inputStream.bufferedReader().readText().trim()
        if (process.waitFor() != 0) throw IllegalStateException("pm grant: $said")
        return JSONObject()
    }

    @JvmStatic
    fun describe(error: Throwable): String {
        val first = generateSequence(error) { (it as? InvocationTargetException)?.cause }.last()
        return generateSequence(first) { cause -> cause.cause.takeIf { it !== cause } }.take(8).joinToString("; caused by ")
    }

    /** As wide as a phone, and small enough that a picture's pixels are the screen's. */
    internal const val WIDTH = 720
    internal const val HEIGHT = 1280
    private const val DPI = 280
    private const val AGAIN_MS = 300L
}

internal fun jsonArray(all: Iterable<Any>) = JSONArray().apply { all.forEach { put(it) } }
