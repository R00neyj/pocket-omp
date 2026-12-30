package sh.omp.app.screen

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import kotlin.math.roundToInt

/** The connection to Agent-VScreen. Loopback only. */
internal interface BackClient {
    /** One command, as arguments. */
    suspend fun run(args: List<String>): JsonObject
    suspend fun shot(name: String): ByteArray
    /** Breaks off the command that is running, so that it stops after its current step. */
    fun abort()
}

/** What the phone's side decides, the same way as for the real screen. */
internal interface BackHost {
    /** Before a step: waits while the user has a question or a step, and counts [acts] toward the limit. */
    suspend fun step(acts: Boolean)
    /** Asks once per app; throws when the user does not allow it. */
    suspend fun permit(app: String)
    /** Why [app] must not be seen or touched, or null. */
    fun refusal(app: String): String?
    fun requireActive()
    fun launchable(app: String): Boolean
    /** Throws when there is no app to hand over, because the omp app is in front. */
    fun requireHandOver()
    suspend fun handOver(card: Handover, app: String): String
    suspend fun jpeg(image: ByteArray, width: Int, height: Int): ByteArray
}

/**
 * The screen tools on Agent-VScreen's background screen. Nothing of a reply reaches the agent unless the app it
 * names passed the checks, and nothing is sent to act unless the last reply did.
 */
class BackScreen internal constructor(private val host: BackHost, private val client: BackClient) {
    /** The screen of the last reply that passed; ids and coordinates are of this one. */
    @Volatile
    private var seen: BackView? = null
    /** Something was asked of Agent-VScreen since the turn there was last ended. */
    @Volatile
    private var open = false
    /** The turn was ended but the screen and its app were left, for a request that follows on. */
    @Volatile
    private var kept = false
    /** An app is with the user, whose way of giving it back is on the small window. */
    @Volatile
    private var handed = false
    /** Raised when the work is ended, so that a reply still on the way is dropped. */
    @Volatile
    private var ended = 0
    private val sending = Mutex()

    suspend fun read(): String {
        host.step(acts = false)
        return look().describe()
    }

    suspend fun screenshot(): ByteArray {
        host.step(acts = false)
        val view = look()
        if (view.hasPassword) throw ScreenException("A password field is on screen, so no screenshot was taken. Use screen_read.")
        val name = view.shot?.takeUnless { view.strip } ?: throw ScreenException("There is no picture of the screen right now. Use screen_read.")
        val started = ended
        val image = sending.withLock { reach { client.shot(name) } }
        requireStill(started)
        val factor = view.factor
        return host.jpeg(image, (view.width * factor).roundToInt(), (view.height * factor).roundToInt())
    }

    suspend fun tap(id: Int?, x: Int?, y: Int?, long: Boolean): String {
        host.step(acts = true)
        val view = checked()
        val where = if (id != null) "#${element(view, id).n}" else {
            if (x == null || y == null) throw ScreenException("Give an id, or x and y.")
            point(view, x, y)
        }
        return act(if (long) "press $where 700ms" else "tap $where").describe()
    }

    /** Each tap is its own command, so that the app is checked in between. */
    suspend fun tapAll(ids: List<Int>): String {
        val first = checked()
        val wanted = ids.map { element(first, it) }
        wanted.forEachIndexed { done, target ->
            try {
                host.step(acts = true)
                // A new reply numbers the elements anew.
                val now = checked().elements.firstOrNull { it.x == target.x && it.y == target.y && it.text == target.text }
                    ?: throw ScreenException("The element at id ${target.n} changed; call screen_read again.")
                act("tap #${now.n}")
            } catch (e: ScreenException) {
                throw ScreenException("Tapped $done of ${ids.size}. ${e.message}")
            }
        }
        return "Tapped: ${wanted.joinToString { it.label.ifEmpty { "element ${it.n}" } }}\n" + checked().describe()
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): String {
        host.step(acts = true)
        val view = checked()
        return act("swipe ${point(view, x1, y1)} ${point(view, x2, y2)}").describe()
    }

    suspend fun type(id: Int?, text: String, submit: Boolean): String {
        // Encoded first, so that a text that cannot be sent leaves the field alone.
        val typing = if (text.isEmpty()) "key ctrl+a; key del" else typeStep(text)
        host.step(acts = true)
        val view = checked()
        val field = if (id != null) element(view, id) else view.elements.firstOrNull { it.focused }
        if (field?.password == true || field == null && view.hasPassword) {
            throw ScreenException("This is a password field. Ask the user to fill it in.")
        }
        val steps = listOfNotNull(if (id != null) "tap #$id" else null, typing, if (submit) "key enter" else null)
        return act(steps.joinToString("; ")).describe()
    }

    suspend fun key(name: String): String {
        if (name != "back") throw ScreenException("The background screen has no home or recent apps. Open another app with app_open.")
        host.step(acts = true)
        checked()
        return act("key back").describe()
    }

    suspend fun open(app: String): String {
        if (!app.matches(PACKAGE)) throw ScreenException("No app $app. See app_list.")
        host.refusal(app)?.let { throw ScreenException(it) }
        if (!host.launchable(app)) throw ScreenException("No app $app. See app_list.")
        host.step(acts = true)
        host.permit(app)
        host.requireActive()
        return send(listOf("launch", app), mustShow = true)!!.describe()
    }

    suspend fun handOver(card: Handover): String {
        host.step(acts = true)
        host.requireHandOver()
        val app = checked().app!!
        val note = (listOf(card.what) + card.facts.map { "${it.first}: ${it.second}" }).joinToString("\n")
        send(listOf("handoff", "out", app, "--note=$note"), mustShow = false)
        seen = null
        handed = true
        return host.handOver(card, app)
    }

    /**
     * Ends the turn in Agent-VScreen; with [release] the screen and its apps are closed at once. The state is
     * dropped now; what is returned sends the word, and is null when there is nothing to end.
     */
    fun end(release: Boolean): (suspend () -> Unit)? {
        if (!open && !(release && kept)) return null
        open = false
        kept = !release && !handed
        seen = null
        ended++
        if (release) client.abort()
        return {
            try {
                sending.withLock { client.run(listOf(if (release) "release" else "done")) }
            } catch (_: IOException) {
                // Agent-VScreen ends a quiet turn by itself.
            } catch (_: ScreenException) {
            }
        }
    }

    /** Closes a screen that was left after its turn and not used since; its small window covers the user's. */
    suspend fun closeKept() = sending.withLock {
        if (open || !kept) return@withLock
        kept = false
        try {
            client.run(listOf("release"))
        } catch (_: IOException) {
        } catch (_: ScreenException) {
        }
    }

    private fun checked() = seen ?: throw ScreenException("Call screen_read or app_open first.")

    private fun element(view: BackView, id: Int) =
        view.elements.firstOrNull { it.n == id } ?: throw ScreenException("No element $id. Call screen_read again.")

    private fun point(view: BackView, x: Int, y: Int): String {
        val width = view.width
        val height = view.height
        val px = (x / view.factor).roundToInt()
        val py = (y / view.factor).roundToInt()
        if (x < 0 || y < 0 || px >= width || py >= height) throw ScreenException("The point is outside the screen.")
        return "$px $py"
    }

    private suspend fun look() = send(listOf("act"), mustShow = true)!!

    private suspend fun act(steps: String): BackView {
        host.requireActive()
        // The steps go first: the options after them are read as switches. --bare skips steps kept for the app.
        return send(listOf("act", steps, "--full", "--bare"), mustShow = true)!!
    }

    private suspend fun <T> reach(call: suspend () -> T): T = try {
        call()
    } catch (_: IOException) {
        seen = null
        throw ScreenException("The connection to Agent-VScreen broke, so it is unknown whether this was done. Call screen_read before doing anything again.")
    }

    private fun requireStill(started: Int) {
        host.requireActive()
        if (ended != started) throw ScreenException("Screen control was stopped; nothing more is returned.")
    }

    /** Sends one command and passes its screen through the checks. */
    private suspend fun send(args: List<String>, mustShow: Boolean): BackView? {
        val started = ended
        open = true
        handed = false
        val json = sending.withLock {
            if (ended != started) throw ScreenException("Screen control was stopped; nothing was done.")
            reach { client.run(args) }
        }
        requireStill(started)
        val reply = BackReply.parse(json)
        val view = reply.view
        if (reply.code == "APP_WITH_USER") handed = true
        if (reply.code in HANDS_OFF) {
            seen = null
            throw ScreenException(backMessage(reply.code))
        }
        // Refused without saying where it is: nothing was done, so there is nothing to back out of.
        if (view?.app == null && !reply.ok) {
            seen = null
            throw ScreenException(backMessage(reply.code))
        }
        if (view == null) {
            if (mustShow) leave("The app on the background screen is unknown, so nothing of it is returned.")
            return null
        }
        val app = view.app ?: leave("The app on the background screen is unknown, so nothing of it is returned.")
        host.refusal(app)?.let { leave(it) }
        try {
            host.permit(app)
        } catch (e: ScreenException) {
            leave(e.message!!)
        }
        requireStill(started)
        seen = view
        if (!reply.ok) throw ScreenException(backMessage(reply.code))
        return view
    }

    /** Backs out of an app the agent may not be in, closes the screen and says why. */
    private suspend fun leave(why: String): Nothing {
        seen = null
        sending.withLock {
            for (args in listOf(listOf("act", "key back"), listOf("release"))) {
                try {
                    client.run(args)
                } catch (_: IOException) {
                } catch (_: ScreenException) {
                }
            }
        }
        open = false
        throw ScreenException(why)
    }
}
