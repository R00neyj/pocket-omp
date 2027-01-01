package sh.omp.helper.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import android.util.Log
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import java.io.BufferedReader
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import org.json.JSONObject

/** Something that keeps a request from being done; [code] is what the omp app and the pages here go by. */
class Trouble(val code: String, message: String = code) : Exception(message)

/** The connection to the server that runs as shell. Blocking: not for the main thread. */
class Link(private val context: Context, private val store: Store) {
    private val lock = ReentrantLock()
    private var stream: AdbStream? = null
    private var replies: BufferedReader? = null
    private var requests: OutputStream? = null

    private val resolver get() = context.contentResolver
    private val maySwitch get() = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun debuggingOn() = Settings.Global.getInt(resolver, WIRELESS, 0) == 1
    fun developer() = Settings.Global.getInt(resolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    /** Android offers wireless debugging on Wi-Fi only. */
    fun wifi(): Boolean {
        val networks = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return networks.allNetworks.any { networks.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }

    fun pair(code: String) {
        Adb.get(context).pairHere(context, code)
        store.setPaired(true)
    }

    /** Connects unless it is connected. Wireless debugging is switched on for it when this app may. */
    fun open() = lock.withLock {
        if (stream?.isClosed == false) return@withLock
        drop()
        if (!store.paired.value) throw Trouble("NOT_SET_UP")
        if (!wifi()) throw Trouble("NO_WIFI")
        if (!debuggingOn()) {
            if (!maySwitch) throw Trouble("DEBUGGING_OFF")
            store.switchedOn = true
            Settings.Global.putInt(resolver, WIRELESS, 1)
        }
        val made = try {
            attempt()
        } catch (_: IOException) {
            // Just switched on, it announces its port a moment before it answers there.
            try {
                attempt()
            } catch (e: IOException) {
                Log.w(TAG, "connecting", e)
                throw Trouble(if (debuggingOn()) "NO_CONNECTION" else "DEBUGGING_OFF", e.message ?: e.toString())
            }
        }
        stream = made
        replies = made.openInputStream().bufferedReader()
        requests = made.openOutputStream()
        // Lets it connect again after a restart or on another network without the user's help.
        if (!maySwitch) try {
            exchange(JSONObject().put("do", "grant").put("app", context.packageName).put("permission", Manifest.permission.WRITE_SECURE_SETTINGS))
        } catch (e: Trouble) {
            // Without a server there is nothing to go on with, and the next request would hide why.
            if (e.code == "STARTUP" || e.code == "LOST") {
                drop()
                throw e
            }
            Log.w(TAG, "granting", e)
        }
    }

    private fun attempt(): AdbStream = try {
        Adb.get(context).serve(context)
    } catch (e: AdbPairingRequiredException) {
        Log.w(TAG, "the key is no longer known", e)
        store.setPaired(false)
        throw Trouble("NOT_SET_UP")
    }

    /** One request, one answer. */
    fun send(request: JSONObject): JSONObject = lock.withLock {
        if (stream == null) throw Trouble("NO_CONNECTION")
        exchange(request)
    }

    /** The same, but gives up at once while another request is under way. */
    fun glance(request: JSONObject): JSONObject? {
        if (!lock.tryLock()) return null
        try {
            return if (stream == null) null else exchange(request)
        } finally {
            lock.unlock()
        }
    }

    private fun exchange(request: JSONObject): JSONObject {
        val line = try {
            val out = requests!!
            out.write((request.toString() + "\n").toByteArray())
            out.flush()
            generateSequence { replies!!.readLine() }.firstOrNull { it.startsWith("{") }
        } catch (e: IOException) {
            Log.w(TAG, "the server is gone", e)
            null
        }
        if (line == null) {
            drop()
            throw Trouble("LOST")
        }
        val reply = JSONObject(line)
        reply.optString("first").ifEmpty { null }?.let { Log.w(TAG, "the first look at the phone failed: $it") }
        if (!reply.getBoolean("ok")) throw Trouble(reply.getString("code"), reply.optString("error"))
        return reply
    }

    /** Ends the server, and its screen with it. */
    fun close() = lock.withLock {
        drop()
        if (store.switchedOn) {
            if (maySwitch) Settings.Global.putInt(resolver, WIRELESS, 0)
            store.switchedOn = false
        }
    }

    private fun drop() {
        val old = stream ?: return
        stream = null
        try {
            old.close()
            Adb.get(context).disconnect()
        } catch (e: IOException) {
            Log.w(TAG, "closing", e)
        }
    }

    private companion object {
        const val TAG = "helper"
        const val WIRELESS = "adb_wifi_enabled"
    }
}
