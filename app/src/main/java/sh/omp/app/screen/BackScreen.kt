package sh.omp.app.screen

import android.content.ContentProviderClient
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.DeadObjectException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import sh.omp.app.App
import sh.omp.app.BuildConfig
import sh.omp.app.acp.array
import sh.omp.app.acp.bool
import sh.omp.app.acp.int
import sh.omp.app.acp.string
import sh.omp.app.hideSecrets

/** What the settings page says about the helper app. */
enum class HelperState { Missing, Foreign, Outdated, NotPaired, Off, Ready }

/**
 * The screen tools on the hidden screen of the helper app, where the user does not see them and can go on using the
 * phone. The helper decides what may be seen and pressed; this side only words it for the agent.
 */
class BackScreen(private val app: App) {
    private val saved = app.getSharedPreferences("back_screen", 0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var closing: Job? = null
    /** Held while the hidden screen is in use, which keeps the helper's process running. */
    private var client: ContentProviderClient? = null
    /** Dies with this process, which tells the helper to close what nobody will close any more. */
    private val alive = Binder()
    private var last: View? = null
    private var lastRead: String? = null

    init {
        chosen.value = saved.getBoolean("on", false)
    }

    /** Switches control off, so that the agent never moves to another screen without being allowed again. Main thread only. */
    fun setEnabled(value: Boolean) {
        if (value == on) return
        ScreenService.setControl(false)
        if (!value) close()
        saved.edit().putBoolean("on", value).apply()
        chosen.value = value
    }

    suspend fun state(): HelperState = withContext(Dispatchers.IO) {
        val packages = app.packageManager
        try {
            packages.getPackageInfo(HELPER, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return@withContext HelperState.Missing
        }
        if (!genuine()) return@withContext HelperState.Foreign
        val reply = try {
            ask("state")
        } catch (_: ScreenException) {
            return@withContext HelperState.Outdated
        }
        when {
            reply.int("protocol") != PROTOCOL -> HelperState.Outdated
            reply.bool("paired") != true -> HelperState.NotPaired
            reply.bool("on") != true -> HelperState.Off
            else -> HelperState.Ready
        }
    }

    /** The version of the helper that is installed; null when there is none of ours. */
    fun helperVersion(): String? = try {
        app.packageManager.getPackageInfo(HELPER, 0).versionName.takeIf { genuine() }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    fun helper(): Intent? = app.packageManager.getLaunchIntentForPackage(HELPER)

    suspend fun read(): Seen = try {
        seen(look("see"), brief = false)
    } catch (_: NothingOpen) {
        // Looking before opening anything is no mistake, and a failed step would worry the user.
        Seen("No app is open on the hidden screen. Call app_open with the one you need.")
    }

    private class NothingOpen(message: String) : ScreenException(message)

    suspend fun screenshot(): ByteArray {
        val (_, picture) = look("see") { put("shot", true) }
        return picture ?: throw ScreenException("No picture was taken: a password field is on screen, or the screen was changing. Use screen_read.")
    }

    suspend fun open(name: String): Seen {
        val seen = seen(look("open") { put("app", name) }, brief = false)
        return Seen("This app runs on a hidden screen; the user does not see it and goes on using the phone.\n${seen.text}", seen.jpeg)
    }

    suspend fun tap(id: Int?, x: Int?, y: Int?, long: Boolean): Seen {
        if (id != null) return seen(look("click") { put("id", id); put("long", long) })
        if (x == null || y == null) throw ScreenException("Give an id, or x and y.")
        return seen(look("point") { put("x", x); put("y", y); put("long", long) })
    }

    suspend fun tapAll(ids: List<Int>): Seen {
        val shown = last
        val names = ids.map { id -> shown?.elements?.getOrNull(id)?.label?.ifEmpty { null } ?: "element $id" }
        ids.dropLast(1).forEachIndexed { done, id ->
            try {
                look("click") { put("id", id); put("quick", true) }
            } catch (e: ScreenException) {
                throw ScreenException("Tapped $done of ${ids.size}. ${e.message}")
            }
        }
        val after = tap(ids.last(), null, null, long = false)
        // Naming what was pressed lets the agent notice a wrong id by itself.
        return Seen("Tapped: ${names.joinToString()}\n${after.text}", after.jpeg)
    }

    /** As [ScreenService.send]. */
    suspend fun send(id: Int, to: String, approve: suspend (Draft) -> Unit): Seen {
        val button = last?.elements?.getOrNull(id) ?: throw ScreenException("No element $id. Call screen_read again.")
        suspend fun find(otherwise: String): Pair<View, Int> {
            val view = View.of(look("see").first)
            return view to (view.elements.indices.singleOrNull { view.elements[it].sameAs(button) } ?: throw ScreenException(otherwise))
        }
        val (before, at) = find(SEND_UNCLEAR)
        val asked = before.draft(to, at)
        approve(asked)
        val (after, now) = find(SEND_CHANGED)
        if (after.draft(to, now) != asked) throw ScreenException(SEND_CHANGED)
        return seen(look("click") { put("id", now) })
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): Seen = seen(look("swipe") { put("x1", x1); put("y1", y1); put("x2", x2); put("y2", y2) })

    suspend fun type(id: Int?, text: String, submit: Boolean): Seen = seen(look("set") {
        if (id != null) put("id", id)
        put("text", text)
        put("submit", submit)
    })

    suspend fun key(name: String): Seen {
        if (name != "back") throw ScreenException("The hidden screen has no home or recent apps. Open another app with app_open.")
        return seen(look("back"))
    }

    /** As [ScreenService.scroll]: goes on by itself and returns all it passed. */
    suspend fun scroll(id: Int?, up: Boolean, until: String?, screens: Int): Seen {
        val passed = Passed(up)
        val wanted = until?.trim()?.ifEmpty { null }
        var view = last ?: View.of(look("see").first)
        var list = (if (id != null) view.listOf(id) else view.largestList()) ?: throw ScreenException("Nothing on this screen scrolls.")
        var shown = view.linesIn(list)
        passed.add(shown)
        var count = 0
        var why: String? = null
        var picture: ByteArray? = null
        try {
            while (why == null) {
                if (wanted != null && shown.any { it.contains(wanted, ignoreCase = true) }) why = "Found \"$wanted\"; it is on the screen now."
                else if (count >= screens) why = "Stopped after $count screens; there may be more. Call it again to go on."
                else if (passed.full) why = "Stopped because this is a lot of text; there is more. Call it again to go on."
                else {
                    val (reply, jpeg) = look("scroll") { put("id", list); put("up", up) }
                    picture = jpeg
                    val before = view.elements[list]
                    view = View.of(reply)
                    // The same list has the same place; its number may have changed.
                    list = view.elements.indexOfFirst { "scrollable" in it.flags && it.x == before.x && it.y == before.y && it.area == before.area }
                        .takeIf { it >= 0 } ?: view.largestList() ?: throw ScreenException("The list is gone from the screen.")
                    val next = view.linesIn(list)
                    if (reply.bool("moved") != true || next == shown) why = END else {
                        count++
                        passed.add(next)
                        shown = next
                    }
                }
            }
        } catch (e: ScreenException) {
            // What was read so far is still true.
            if (count == 0) throw e
            return Seen("$passed\n\nStopped after $count screens: ${e.message}")
        }
        last = view
        lastRead = view.describe()
        return Seen("Scrolled $count screens. From top to bottom:\n$passed\n\n$why\nThe screen now, with ids to act on:\n$lastRead", picture)
    }

    /** Leaves the step to the user: the helper tells them, and brings the app to their screen when they press it. */
    suspend fun handOver(card: Handover): String {
        call("hand") { put("what", (listOf(card.what) + card.facts.map { "${it.first}: ${it.second}" }).joinToString("\n")) }
        handed = true
        last = null
        return "The user got a notification that it is their turn. Pressing it brings the app, as you left it, from the hidden screen to theirs. " +
            "Screen actions are refused until they write again. End your turn now with one or two lines saying what is left for them."
    }

    @Volatile
    private var handed = false

    /**
     * The user wrote to the agent, which ends a hand-over and a stop. The helper is told each time: it does not say
     * when the user pressed stop there, and it counts the actions since.
     */
    fun newMessage() {
        if (!on) return
        handed = false
        scope.launch {
            try {
                ask("resume")
            } catch (_: ScreenException) {
                // Not installed any more, which the next step tells.
            }
        }
    }

    /** Nobody is working any more: closes the hidden screen soon, but leaves time to answer "shall I send it?". */
    fun rest() {
        if (client == null || closing?.isActive == true) return
        closing = scope.launch {
            // Only the window the user watches it in goes at once.
            if (!handed && last != null) tell("rest")
            delay(if (handed) HANDED_MS else KEPT_MS)
            finish()
        }
    }

    /** The agent goes on without the screen. What was handed to the user stays for them. */
    fun leave() {
        if (!handed) close()
    }

    /** The user stopped the work. */
    fun close() {
        if (client == null) return
        closing?.cancel()
        scope.launch { finish() }
    }

    private fun finish() {
        tell("close")
        handed = false
        last = null
        lastRead = null
        letGo()
    }

    private fun letGo() = synchronized(this) {
        client?.close()
        client = null
    }

    private fun tell(what: String) {
        try {
            request(what, "{}")
        } catch (_: ScreenException) {
            // Gone already, and its screen with it.
        }
    }

    private fun genuine() = app.packageManager.checkSignatures(app.packageName, HELPER) == PackageManager.SIGNATURE_MATCH

    private fun reach(): ContentProviderClient {
        // Anyone could take the helper's name while it is not installed, and would get to see what the agent types.
        if (!genuine()) throw ScreenException("The helper app for the hidden screen is not installed. Tell the user to open 화면 조작 in the omp app's settings.")
        return app.contentResolver.acquireUnstableContentProviderClient(Uri.parse("content://$HELPER.gate")) ?: throw ScreenException(LOST)
    }

    private fun ContentProviderClient.send(what: String, body: String): Bundle? = call(what, body, Bundle().apply { putBinder("alive", alive) })

    private fun parse(reply: Bundle?) = Json.parseToJsonElement((reply ?: throw ScreenException(LOST)).getString("reply")!!) as JsonObject

    /** For what uses no screen. The helper need not be kept running for it, and one that works is not let go by it. */
    private fun ask(what: String): JsonObject = reach().use { to ->
        try {
            parse(to.send(what, "{}"))
        } catch (_: DeadObjectException) {
            throw ScreenException(LOST)
        }
    }

    private fun request(what: String, body: String, again: Boolean = false): Pair<JsonObject, ByteArray?> {
        val to = synchronized(this) { client ?: reach().also { client = it } }
        val reply = try {
            to.send(what, body)
        } catch (_: DeadObjectException) {
            val fresh = synchronized(this) {
                to.close()
                if (client === to) client = null
                what == "open" && !again
            }
            // The helper was updated or ended since the last use. Opening an app starts anew anyway.
            if (fresh) return request(what, body, again = true)
            throw ScreenException(LOST)
        }
        return parse(reply) to reply?.getByteArray("jpeg")
    }

    private suspend fun call(what: String, arguments: JsonObjectBuilder.() -> Unit = {}): Pair<JsonObject, ByteArray?> = withContext(Dispatchers.IO) {
        // One call of a tool may take many steps, and the user may switch control off between them.
        ScreenService.requireControl()
        closing?.cancel()
        val answer = request(what, buildJsonObject(arguments).toString())
        val code = answer.first.string("code")
        if (code != "OK") {
            // Its ids no longer stand for anything that was looked at.
            last = null
            val said = wording(code.orEmpty(), answer.first.string("app"), answer.first.string("why"))
            throw if (code == "NO_APP") NothingOpen(said) else ScreenException(said)
        }
        answer
    }

    /** A request that returns the screen afterwards. */
    private suspend fun look(what: String, arguments: JsonObjectBuilder.() -> Unit = {}) = call(what, arguments)

    private fun seen(reply: Pair<JsonObject, ByteArray?>, brief: Boolean = true): Seen {
        val view = View.of(reply.first)
        val text = view.describe()
        val same = brief && text == lastRead
        last = view
        lastRead = text
        if (same) return Seen("app: ${view.app}\nScreen unchanged: it lists the same as the last list you were given, and those element ids still work. If you do not have that list, call screen_read.")
        val picture = reply.second ?: return Seen(text)
        return Seen("$text\nPart of this screen has no elements to list, so a screenshot comes with it. Its pixels are the coordinates screen_tap takes.", picture)
    }

    internal class Element(
        val kind: String, val label: String, val depth: Int, val x: Int, val y: Int, val area: Int, val list: Int, val flags: List<String>,
        /** All that is written in an input field. Only for the user's eyes: nothing is cut or hidden from it. */
        val text: String? = null,
    ) {
        fun sameAs(other: Element) = kind == other.kind && label == other.label && x == other.x && y == other.y
    }

    /** One look at the hidden screen. An element's id is its place in [elements]. */
    internal class View(val app: String, val elements: List<Element>) {
        /** The lines screen_read returns, as those of the real screen. */
        fun describe() = buildString {
            append("app: ").append(app).append('\n')
            elements.forEachIndexed { id, e ->
                append("  ".repeat(minOf(e.depth, 10))).append('[').append(id).append("] ").append(e.kind)
                if (e.label.isNotEmpty()) append(" \"").append(e.label).append('"')
                append(" @").append(e.x).append(',').append(e.y)
                e.flags.forEach { append(' ').append(it) }
                append('\n')
            }
        }

        fun draft(to: String, button: Int): Draft {
            if (elements.any { "password" in it.flags }) throw ScreenException("Nothing was sent: a password field is on screen. Use screen_handover.")
            val (fields, others) = elements.partition { "editable" in it.flags }
            val written = fields.map { it.text ?: throw ScreenException("Nothing was sent: the omp helper app is too old for this. Use screen_handover, and tell the user to update the helper.") }
            return Draft.of(app, to, elements[button].label, written, others.flatMap { it.label.split(" | ") })
        }

        fun listOf(id: Int): Int? = elements.getOrNull(id)?.let { if ("scrollable" in it.flags) id else it.list.takeIf { list -> list >= 0 } }

        /** Sideways lists and pages that turn are left alone: scrolling them forward leads somewhere else. Of equal ones the inner scrolls. */
        fun largestList(): Int? = elements.indices.filter { elements[it].run { "scrollable" in flags && "Pager" !in kind && "Horizontal" !in kind } }
            .maxWithOrNull(compareBy({ elements[it].area }, { it }))

        /** The words in the list numbered [id], a line for each element that has any. */
        fun linesIn(id: Int): List<String> {
            fun inside(e: Element): Boolean = generateSequence(e.list) { at -> elements.getOrNull(at)?.list }.takeWhile { it >= 0 }.any { it == id }
            return elements.filter(::inside).mapNotNull { e ->
                val state = if ("checked" in e.flags) " [checked]" else if ("unchecked" in e.flags) " [unchecked]" else ""
                (e.label + state).ifEmpty { null }
            }
        }

        companion object {
            private val CONTROL = Regex("[\\p{Cc}\\p{Cf}]+")

            fun of(reply: JsonObject) = View(
                reply.string("app").orEmpty(),
                reply.array("elements").map { it as JsonObject }.map { e ->
                    Element(
                        // Before the line is flattened and cut, which would hide a key's end from the patterns.
                        e.string("class").orEmpty(), hideSecrets(e.string("label").orEmpty()).replace(CONTROL, " ").take(160),
                        e.int("depth") ?: 0, e.int("x") ?: 0, e.int("y") ?: 0, e.int("area") ?: 0, e.int("in") ?: -1,
                        e.array("flags").map { (it as JsonPrimitive).content }, e.string("text"),
                    )
                },
            )
        }
    }

    companion object {
        val HELPER = if (BuildConfig.APPLICATION_ID == "sh.omp.dev") "sh.omp.helper.dev" else "sh.omp.helper"
        /** Must match the helper's `Screen.PROTOCOL`. */
        private const val PROTOCOL = 1
        private const val KEPT_MS = 60_000L
        /** Long enough to find the notification; the app is lost when the screen closes. */
        private const val HANDED_MS = 30 * 60_000L
        private const val END = "This is the end, unless the app is still loading more."
        private const val LOST = "The hidden screen is gone, and the apps on it with it. It is unknown whether the last step was done. Start again with app_open."

        private val chosen = MutableStateFlow(false)
        /** The user chose the hidden screen over the real one. */
        val enabled: StateFlow<Boolean> = chosen
        val on get() = chosen.value

        /** What the agent is told for a code of the helper's. */
        internal fun wording(code: String, app: String?, why: String? = null): String = when (code) {
            "NOT_SET_UP" -> "The hidden screen is not set up. Ask the user to finish the setup in the omp helper app, then stop."
            "OFF" -> "The user switched the hidden screen off in the omp helper app. Do not retry; tell them."
            "NO_WIFI" -> "The hidden screen needs Wi-Fi, and the phone is not on one. Tell the user, then stop."
            "DEBUGGING_OFF" -> "Wireless debugging is off, which the hidden screen needs. Ask the user to switch it on in Developer options, then stop."
            "NO_CONNECTION" -> "The hidden screen could not be started. Ask the user to press 연결 확인 in the omp helper app, then stop."
            "LOCKED", "SCREEN_OFF" -> "The phone is locked or its screen is off, and Android takes no taps then, not even on the hidden screen. Nothing was done. Tell the user to keep the screen on, then stop."
            "WITH_USER" -> "The step was handed to the user; nothing was done. Screen actions stay off until they send a new message. End your turn and say in one line what is left for them."
            "STOPPED" -> "The user stopped the work on the hidden screen. Do not retry; ask what they want."
            "IN_USE" -> "The user has this app open on their own screen right now, so it was left alone. Do not take it; tell them, then stop."
            "BLOCKED" -> "${app ?: "This app"} is off limits: it handles permissions, payments or secrets. If it had come up on the hidden screen, that was closed. Ask the user to do this step."
            "REFUSED" -> "The user did not allow ${app ?: "this app"}. Do not try another way into it."
            "UNANSWERED" -> "The user has not answered whether you may use ${app ?: "the app"}; nothing was done. Ask them in your reply to open the omp helper's notification."
            "NO_SUCH_APP" -> "No such app. See app_list."
            "ELSEWHERE" -> "The app did not come up on the hidden screen; some apps refuse to. Tell the user."
            "NO_APP", "LOOK_FIRST" -> "There is no app on the hidden screen, or it was not looked at yet. Call app_open, or screen_read if you opened one."
            "CHANGED" -> "Another app came up in between; nothing was done. Call screen_read."
            "STALE", "NO_ELEMENT" -> "That element changed since the last list; nothing was done. Call screen_read again."
            "UNREADABLE" -> "The screen cannot be read: it shows a protected window."
            "NO_FIELD" -> "Not an input field. Give the id of an editable element."
            "PASSWORD" -> "This is a password field. Ask the user to fill it in."
            "NO_TEXT" -> "The field does not accept text."
            "NO_ENTER" -> "Text entered, but the field has no enter action. Tap the button instead."
            "LOST" -> LOST
            else -> "It did not work, and it is unknown whether it was done (${listOfNotNull(code, why).joinToString(": ")}). Call screen_read before going on; if that finds no app, call app_open again."
        }
    }
}
