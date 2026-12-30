package sh.omp.app.screen

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.omp.app.acp.array
import sh.omp.app.acp.bool
import sh.omp.app.acp.int
import sh.omp.app.acp.obj
import sh.omp.app.acp.string
import sh.omp.app.hideSecrets
import java.security.MessageDigest

/*
 * What goes to and comes from Agent-VScreen, the app that runs other apps on a screen nobody sees
 * (https://github.com/kilolonion/agent-vscreen).
 */

/**
 * The step that types [text]. Agent-VScreen reads a whole `act` argument as a list of steps split at `;`, `；`
 * and new lines, except inside quotes. A quote cannot be escaped, so the text goes between a pair whose closing
 * mark it does not contain; then nothing in it can end the step or add a condition.
 */
internal fun typeStep(text: String): String {
    if (text.any { it.isISOControl() && it != '\n' && it != '\t' }) throw ScreenException("The text has control characters; nothing was typed.")
    val (open, close) = QUOTES.firstOrNull { it.second !in text }
        ?: throw ScreenException("This text cannot be typed on the background screen: it has all of \" ' and ” in it. Leave one of them out.")
    return "type $open$text$close"
}

private val QUOTES = listOf('"' to '"', '\'' to '\'', '“' to '”')

internal class BackElement(
    val n: Int,
    /** As the app shows it; [label] is what may be passed on. */
    val text: String,
    val hint: String,
    val x: Int,
    val y: Int,
    val clickable: Boolean,
    val input: Boolean,
    val password: Boolean,
    val scrollable: Boolean,
    val focused: Boolean,
    val checked: Boolean?,
    /** left, top, right, bottom */
    val box: List<Int>?,
) {
    /** Passwords never leave the phone; other secrets are hidden before the line is flattened and cut. */
    val label: String
        get() = if (password) "" else hideSecrets(text.trim().ifEmpty { hint.trim() }).replace(CONTROL, " ").take(160)

    private companion object {
        val CONTROL = Regex("[\\p{Cc}\\p{Cf}]+")
    }
}

internal class BackView(
    val app: String?,
    val width: Int,
    val height: Int,
    /** The name of the screenshot, fetched from the same address the reply came from. */
    val shot: String?,
    /** The image is a strip of several pictures, so its pixels are not the screen's. */
    val strip: Boolean,
    val elements: List<BackElement>,
) {
    /** Agent-facing pixels per screen pixel; the same long side as the real screen's screenshots. */
    val factor: Float get() = if (width <= 0 || height <= 0) 1f else minOf(1f, ScreenService.LONG_SIDE / maxOf(width, height))

    val hasPassword get() = elements.any { it.password }

    /** The lines of screen_read. Text that lies on a password field, such as a character shown while typed, is left out. */
    fun describe(): String {
        val secret = elements.mapNotNull { if (it.password) it.box else null }
        val out = StringBuilder("app: $app\n")
        for (e in elements) {
            if (!e.password && secret.any { e.x >= it[0] && e.x <= it[2] && e.y >= it[1] && e.y <= it[3] }) continue
            out.append('[').append(e.n).append("] ").append(if (e.input) "EditText" else "View")
            val label = e.label
            if (label.isNotEmpty()) out.append(" \"").append(label).append('"')
            out.append(" @").append(Math.round(e.x * factor)).append(',').append(Math.round(e.y * factor))
            if (e.clickable) out.append(" clickable")
            if (e.input) out.append(" editable")
            if (e.password) out.append(" password")
            if (e.scrollable) out.append(" scrollable")
            e.checked?.let { out.append(if (it) " checked" else " unchecked") }
            if (e.focused) out.append(" focused")
            out.append('\n')
        }
        return out.toString()
    }
}

/** A reply of POST /v2/run. Its free text is dropped on purpose: it can quote the screen of any app. */
internal class BackReply(val ok: Boolean, val code: String, val view: BackView?) {
    companion object {
        private val SHOT = Regex("/v2/shot/([A-Za-z0-9_.-]{1,120})$")

        fun parse(json: JsonObject): BackReply = BackReply(
            json.bool("ok") == true,
            json.string("code")?.takeIf { it.matches(Regex("[A-Z_]{1,40}")) } ?: "UNKNOWN",
            json.obj("screen")?.let { screen ->
                BackView(
                    screen.string("app")?.takeIf { it.matches(PACKAGE) },
                    screen.int("width") ?: 0,
                    screen.int("height") ?: 0,
                    screen.string("image")?.let { SHOT.find(it)?.groupValues?.get(1) },
                    screen.bool("image_has_strip") == true,
                    screen.array("elements").mapNotNull { element(it as? JsonObject ?: return@mapNotNull null) },
                )
            },
        )

        private fun element(e: JsonObject): BackElement? {
            val kind = e.string("kind")
            return BackElement(
                e.int("n") ?: return null,
                e.string("text").orEmpty(),
                e.string("hint").orEmpty(),
                e.int("x") ?: return null,
                e.int("y") ?: return null,
                clickable = e.bool("clickable") == true || e.bool("tappable") == true,
                input = e.bool("input") == true || e.bool("editable") == true || kind == "empty_input",
                password = e.bool("password") == true,
                scrollable = e.bool("scrollable") == true,
                focused = e.bool("focused") == true,
                checked = e.bool("checked"),
                box = (e["box"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.toIntOrNull() }?.takeIf { it.size == 4 },
            )
        }
    }
}

internal val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

/** Codes that say the screen is not the agent's to touch now, so nothing is pressed or closed on it either. */
internal val HANDS_OFF = setOf("USER_STOPPED", "USER_TAKEOVER", "CONTROL_CHANGED", "BUSY", "QUEUE_TIMEOUT")

/** What the agent is told for a code of Agent-VScreen. */
internal fun backMessage(code: String): String = when (code) {
    "APP_IN_USE" -> "The user is using that app on their screen right now. Do not take it; ask them first, then stop."
    "APP_WITH_USER" -> "That app is with the user now. Do not take it. If they are done, ask them to press \"Hand back to agent\" in Agent-VScreen's small window, then stop."
    "APP_BLOCKED" -> "The user blocked this app in Agent-VScreen. Do not try another way into it."
    "APP_READ_ONLY" -> "The user set this app to read-only in Agent-VScreen; it can be read and scrolled, not tapped or typed into."
    "USER_STOPPED" -> "The user pressed stop in Agent-VScreen. Stop now and tell them; do not retry. Only they can lift it, in Agent-VScreen."
    "USER_TAKEOVER" -> "The user took over the background screen. Stop, tell them, and wait; do not retry."
    "CONTROL_CHANGED", "REREAD_REQUIRED" -> "The user had the background screen in between; nothing more was done. Call screen_read and go on from what it shows."
    "USER_DENIED" -> "The user said no to this step on the phone. Do not retry; ask what they want."
    "NEEDS_CONFIRM", "CONFIRM_PENDING", "CONFIRM_REQUIRED" ->
        "Agent-VScreen is waiting for the user to confirm this on the phone; it was not done. Ask them to answer there, wait for their word, then call screen_read and repeat the step."
    "SCOPE_DENIED" -> "The permission the user gave this connection in Agent-VScreen does not allow this. Do not retry; tell them."
    "BUSY", "QUEUE_TIMEOUT" -> "The background screen is busy with another task or agent. Nothing was done. Try later or tell the user."
    "NOT_CONNECTED", "CONNECTION_LOST" -> "Agent-VScreen has no Shizuku connection, so there is no background screen. Ask the user to start Shizuku, then stop."
    "NOT_READY", "DISABLED", "CREATE_FAILED", "NOT_SUPPORTED" -> "Agent-VScreen is not ready (service off, frozen, or Shizuku not running). Tell the user to open it, then stop."
    "BAD_TOKEN", "BAD_SIGNATURE" -> "Agent-VScreen no longer accepts the connection. Ask the user to connect it again in the omp app's screen control settings."
    "THERMAL_STOP" -> "The phone is too warm, so Agent-VScreen stopped. Do not retry; tell the user."
    "INPUT_BLOCKED_SCREEN_OFF" -> "The phone's screen is off and Android blocks this input. Ask the user to turn the screen on, then call screen_read."
    "LAUNCHED_ON_MAIN_SCREEN", "MAIN_SCREEN_CHANGED" -> "The app came up on the user's own screen instead. Stop and tell them."
    "STALE_ELEMENT", "STALE_SCREEN" -> "The page changed; that element is no longer there and nothing was tapped. Call screen_read and use the new ids."
    "TYPE_FAILED", "FOCUS_ELSEWHERE" -> "The text did not go into a field. Call screen_read and check the field."
    "NO_SCREEN", "NO_APP" -> "There is no app on the background screen. Open one with app_open."
    "APP_NOT_FOUND", "APP_NOT_SUPPORTED", "PROTECTED_APP", "LAUNCH_FAILED", "LAUNCH_RESOLVER" -> "This app cannot be opened on the background screen."
    "LAUNCH_NOT_ON_TOP" -> "Another app is in front after starting this one. Call screen_read."
    else -> "Agent-VScreen did not do it ($code). Call screen_read before going on."
}

/** `avs_<id>_<secret>`, the long-lived token of one agent. */
private val TOKEN = Regex("avs_([a-z0-9]{4,12})_([A-Za-z0-9]{16,64})(?![A-Za-z0-9])")
private val ONE_TIME = Regex("avc_[A-Za-z0-9_-]{8,128}")
private val ADDRESS = Regex("127\\.0\\.0\\.1:(\\d{4,5})")

/** The ports the service may hold: the first one, and the next nine when another program has it. */
internal val PORTS = 18765..18774

/** What the user pasted: a token or a one-time code, and the port written beside it. */
internal class BackSetup(val token: String?, val code: String?, val port: Int) {
    companion object {
        fun parse(text: String): BackSetup? {
            val token = TOKEN.find(text)?.value
            val code = if (token == null) ONE_TIME.find(text)?.value else null
            if (token == null && code == null) return null
            val port = ADDRESS.findAll(text).map { it.groupValues[1].toInt() }.firstOrNull { it in PORTS }
            return BackSetup(token, code, port ?: PORTS.first)
        }
    }
}

internal fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

/**
 * The id to ask with and the answer only the holder of [token] can give to `/v2/ping?me=<id>&n=[nonce]`, so that
 * the token is not sent to whatever else listens on the port. Null when [token] is not a token.
 */
internal fun pingProof(token: String, nonce: String): Pair<String, String>? {
    val match = TOKEN.matchEntire(token) ?: return null
    val key = sha256(match.groupValues[2])
    return match.groupValues[1] to sha256("$key\n$nonce\nping\n$key")
}
