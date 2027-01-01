package sh.omp.helper.app

import android.content.pm.PackageManager
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import sh.omp.app.screen.BlockedApps

/** A question only the user can answer, in this app. */
class Question(val kind: Kind, val app: String) {
    enum class Kind {
        /** The first use of an app. */
        First,
        /** Going on after the user pressed stop. */
        Again,
        /** Going on after many actions in a row. */
        Many,
    }

    internal val answer = CompletableFuture<Boolean?>()
    fun reply(yes: Boolean) {
        answer.complete(yes)
    }
}

/** What goes on behind the phone's screen. */
sealed interface Now {
    data object Idle : Now
    data class Working(val app: String) : Now
    /** A step is the user's; [what] is the model's wording. */
    data class Handed(val app: String, val what: String) : Now
}

/**
 * The hidden screen and everything that limits what omp does on it. The omp app passes omp's wishes on and could be
 * fooled, so each is judged here: the blocked apps, the apps the user allowed, stop, and the limit on actions in a row.
 */
class Screen(private val helper: Helper, private val store: Store, private val link: Link) {
    private val _now = MutableStateFlow<Now>(Now.Idle)
    val now: StateFlow<Now> = _now
    private val _question = MutableStateFlow<Question?>(null)
    val question: StateFlow<Question?> = _question

    /** The apps on the hidden screen at the last look that passed; null when there is none to act on. */
    private var seen: List<String>? = null
    private val _watched = MutableStateFlow(false)
    /** The small window was opened for this work and goes when it ends. Closed by the user, it does not come back until the next. */
    val watched: StateFlow<Boolean> = _watched
    /** The app in use was running for the user, who does not find it until it is given back. */
    private var borrowed = false
    /** Since the user last wrote to omp or allowed it to go on. Closing the screen does not start it over: omp can do that itself. */
    private var actions = 0
    private var refused = HashSet<String>()
    /** Why nothing goes on before the user says so. */
    @Volatile
    private var held: Question.Kind? = null
    /** The user wrote to omp since the stop. Until then it is refused without asking: they have just said no. */
    @Volatile
    private var mayAsk = false
    /** Lives as long as the omp app that asked last. */
    @Volatile
    private var caller: IBinder? = null

    /** The omp app closes the hidden screen some time after its work. If it ends before that, it is closed here. */
    fun closeAfter(alive: IBinder) {
        if (alive == caller) return
        caller = alive
        try {
            alive.linkToDeath({ thread { orphaned(alive) } }, 0)
        } catch (_: RemoteException) {
            thread { orphaned(alive) }
        }
    }

    private fun orphaned(by: IBinder) {
        if (caller != by) return
        // Nobody waits for the answer, and the question would hold up the end.
        _question.value?.answer?.complete(null)
        // What was left to the user stays for them as long as the omp app would have kept it.
        if (_now.value is Now.Handed) Thread.sleep(HANDED_MS)
        if (caller == by && _now.value != Now.Idle) end()
    }

    /** Answers the omp app. Blocking; one request at a time. */
    fun answer(request: JSONObject): JSONObject {
        // The work was cancelled: a question still open for it would hold up the end, and its yes would count for good.
        if (request.getString("do") == "close") _question.value?.answer?.complete(null)
        return answerNext(request)
    }

    @Synchronized
    private fun answerNext(request: JSONObject): JSONObject = try {
        handle(request).put("code", "OK")
    } catch (e: Trouble) {
        if (e.code !in KNOWN) Log.w("helper", "request failed", e)
        // What the framework said may quote a screen, so it stays here.
        JSONObject().put("code", e.code).put("app", if (e.code in ABOUT_APP) e.message else null).put("why", if (e.code in ABOUT_APP || e.code in KNOWN) null else e.kinds())
    }

    /** Only the kinds of exception, such as "IllegalStateException < RemoteException". */
    private fun Trouble.kinds() = message.orEmpty().split("; caused by ").map { it.substringBefore(':').substringAfterLast('.').trim() }
        .filter { it.isNotEmpty() && it.all(Char::isLetterOrDigit) }.joinToString(" < ").ifEmpty { null }

    private fun handle(request: JSONObject): JSONObject {
        when (request.getString("do")) {
            "state" -> return JSONObject().put("protocol", PROTOCOL).put("paired", store.paired.value).put("on", store.on.value)
            "close" -> return JSONObject().also { end() }
            // The turn ended. The apps stay a while for what the user may still want done, but there is nothing to watch.
            "rest" -> return JSONObject().also { _watched.value = false }
            // The user wrote to omp again, which ends a hand-over.
            "resume" -> return JSONObject().also {
                (_now.value as? Now.Handed)?.let { handed -> _now.value = Now.Working(handed.app) }
                refused.clear()
                mayAsk = true
                actions = 0
            }
        }
        if (!store.on.value) throw Trouble(if (store.paired.value) "OFF" else "NOT_SET_UP")
        if (_now.value is Now.Handed) throw Trouble("WITH_USER")
        link.open()
        val phone = link.send(ask("state"))
        if (phone.getBoolean("locked")) throw Trouble("LOCKED")
        if (!phone.getBoolean("interactive")) throw Trouble("SCREEN_OFF")
        val target = if (request.getString("do") == "open") request.getString("app") else seen?.first().orEmpty()
        held?.let { kind ->
            if (!mayAsk) throw Trouble("STOPPED")
            goOn(kind, target)
        }
        return when (val name = request.getString("do")) {
            "open" -> {
                refusal(target)?.let { throw Trouble("BLOCKED", target) }
                permit(target)
                count()
                _now.value = Now.Working(target)
                try {
                    borrowed = link.send(ask("open").put("app", target)).optBoolean("borrowed")
                } catch (e: Trouble) {
                    if (seen == null) _now.value = Now.Idle
                    throw e
                }
                look(request)
            }
            "see" -> look(request)
            "click", "point", "swipe", "set", "scroll", "back" -> {
                val expect = seen ?: throw Trouble("LOOK_FIRST")
                count()
                val moved = link.send(JSONObject(request.toString()).put("expect", JSONArray(expect)))
                // Several elements of one screen are pressed in a row, each checked by the server against what was seen.
                if (request.optBoolean("quick")) JSONObject() else look(request).put("moved", moved.optBoolean("moved"))
            }
            "hand" -> {
                val app = (seen ?: throw Trouble("LOOK_FIRST")).first()
                seen = null
                _watched.value = false
                _now.value = Now.Handed(app, request.getString("what"))
                helper.notices.handed(app, request.getString("what"))
                JSONObject().put("app", app)
            }
            else -> throw Trouble("UNKNOWN", name)
        }
    }

    private fun ask(what: String) = JSONObject().put("do", what)

    private fun refusal(app: String) = BlockedApps.refusal(app, helper.packageName)

    private fun count() {
        if (++actions > MAX_ACTIONS) goOn(Question.Kind.Many, seen?.first().orEmpty())
    }

    private fun goOn(why: Question.Kind, app: String) {
        held = why
        mayAsk = false
        if (!asked(Question(why, app))) throw Trouble("STOPPED")
        held = null
        actions = 0
    }

    /** Looks at the screen and returns it only if every app within reach may be seen. */
    private fun look(request: JSONObject): JSONObject {
        seen = null
        val view = link.send(ask("see"))
        val apps = view.getJSONArray("apps").let { all -> List(all.length()) { all.getString(it) } }
        try {
            for (app in apps) {
                if (app.isEmpty()) throw Trouble("UNREADABLE")
                if (refusal(app) != null) throw Trouble("BLOCKED", app)
                permit(app)
            }
        } catch (e: Trouble) {
            leave()
            throw e
        }
        if (held != null || !store.on.value) throw Trouble("STOPPED")
        seen = apps
        _now.value = Now.Working(apps.first())
        helper.notices.working(apps.first(), borrowed)
        watch()
        // A picture of a screen that changed meanwhile may show what was not checked, so it is taken between two looks.
        if ((request.optBoolean("shot") || view.getBoolean("hollow")) && !view.getBoolean("password")) {
            val picture = link.send(ask("see").put("shot", true))
            if (picture.getJSONArray("apps").toString() == view.getJSONArray("apps").toString() && !picture.getBoolean("password")) return picture
        }
        return view
    }

    private fun watch() {
        if (_watched.value || !store.pip.value) return
        _watched.value = true
        try {
            link.send(ask("watch").put("app", helper.packageName).put("activity", PipActivity::class.java.name))
        } catch (e: Trouble) {
            Log.w("helper", "small window", e)
        }
    }

    /** Backs out of an app omp may not be in. */
    private fun leave() {
        try {
            link.send(ask("close"))
        } catch (e: Trouble) {
            Log.w("helper", "leaving", e)
        }
        idle()
    }

    private fun idle() {
        seen = null
        _watched.value = false
        _now.value = Now.Idle
        helper.notices.quiet()
    }

    /** Asks once per app. omp cannot press the answer: this app is blocked to it on both screens. */
    private fun permit(app: String) {
        if (app in store.allowed.value) return
        if (app in refused) throw Trouble("REFUSED", app)
        if (asked(Question(Question.Kind.First, app))) return store.setAllowed(app, true)
        refused += app
        throw Trouble("REFUSED", app)
    }

    private fun asked(question: Question): Boolean {
        _question.value = question
        try {
            // Right away where the user is looking at this or the omp app. Elsewhere, or when they leave it open, a notification.
            var shown = showAtOnce()
            if (!shown) helper.notices.ask(question)
            for (waited in LOOK_S..QUESTION_S step LOOK_S) {
                try {
                    return question.answer.get(LOOK_S, TimeUnit.SECONDS) ?: throw Trouble("STOPPED")
                } catch (_: TimeoutException) {
                    // The notification is easily missed, so it comes up as soon as they return to one of the two apps.
                    if (!shown) shown = showAtOnce()
                    if (!shown && waited == REMIND_S) helper.notices.ask(question)
                }
            }
            throw Trouble("UNANSWERED", question.app)
        } finally {
            _question.value = null
            helper.notices.answered()
        }
    }

    private fun showAtOnce(): Boolean = try {
        val front = link.send(ask("state")).getJSONArray("phone").let { all -> List(all.length()) { all.getString(it) } }
        val near = front.any { it in Gate.CALLERS || it == helper.packageName }
        if (near) link.send(ask("ask").put("app", helper.packageName).put("activity", AskActivity::class.java.name))
        near
    } catch (e: Trouble) {
        Log.w("helper", "asking", e)
        false
    }

    /** The user's stop: takes the screen away at once and keeps it away until they allow it again. */
    fun stop() {
        held = Question.Kind.Again
        mayAsk = false
        _question.value?.answer?.complete(null)
        thread { end() }
    }

    fun setOn(on: Boolean) {
        store.setOn(on)
        if (on) held = null else stop()
    }

    /** Brings the app on the hidden screen to the user as it is. */
    @Synchronized
    fun hand() {
        try {
            link.send(ask("hand"))
            helper.notices.quiet()
            seen = null
            _watched.value = false
            _now.value = Now.Idle
            held = null
            link.close()
        } catch (e: Trouble) {
            Log.w("helper", "handing over", e)
        }
    }

    @Synchronized
    private fun end() {
        try {
            link.send(ask("close"))
        } catch (_: Trouble) {
        }
        link.close()
        idle()
    }

    /** Tries the connection and leaves everything as it was; null when it works. */
    @Synchronized
    fun check(): Trouble? = try {
        link.open()
        link.send(ask("state"))
        null
    } catch (e: Trouble) {
        Log.w("helper", "checking", e)
        e
    } finally {
        if (_now.value == Now.Idle) link.close()
    }

    /** What the hidden screen shows now, for the user; null while there is nothing or omp is busy on it. */
    fun glance(): String? = if (_now.value == Now.Idle) null else try {
        link.glance(ask("shot"))?.getString("jpeg")
    } catch (_: Trouble) {
        null
    }

    fun label(app: String): String = try {
        helper.packageManager.getApplicationLabel(helper.packageManager.getApplicationInfo(app, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        app
    }

    companion object {
        /** Raised when the requests change so that an older omp app or helper no longer fits. */
        const val PROTOCOL = 1
        private const val MAX_ACTIONS = 100
        private const val HANDED_MS = 30 * 60_000L
        private const val QUESTION_S = 120L
        /** How often to look whether the user came back while a question waits. */
        private const val LOOK_S = 2L
        /** When an unanswered notification pops up once more. */
        private const val REMIND_S = 30L
        private val ABOUT_APP = setOf("BLOCKED", "REFUSED", "UNANSWERED")
        private val KNOWN = ABOUT_APP + setOf("OFF", "NOT_SET_UP", "WITH_USER", "LOCKED", "SCREEN_OFF", "STOPPED", "LOOK_FIRST")
    }
}
