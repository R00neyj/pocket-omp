package sh.omp.app.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import sh.omp.app.App
import sh.omp.app.KeepAliveService
import sh.omp.app.MainActivity
import sh.omp.app.R
import sh.omp.app.acp.PermissionPrompt
import sh.omp.app.acp.question
import sh.omp.app.hideSecrets
import sh.omp.app.ui.PlanetState
import sh.omp.app.ui.Tap
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.roundToInt

open class ScreenException(message: String) : Exception(message)

/** What the agent is told of the screen, with a picture where words do not do. */
class Seen(val text: String, val jpeg: ByteArray? = null)

/**
 * Reads and drives the screen for the agent, only while the user has control switched on.
 * All coordinates given to and taken from the agent are in screenshot pixels.
 */
class ScreenService : AccessibilityService() {
    private class Element(val node: AccessibilityNodeInfo, val signature: String)

    @Volatile
    private var elements = emptyList<Element>()
    /**
     * The list the agent got last. Null once that may no longer be what it knows. Which conversation got it cannot be
     * told: all of them share one address, so the short answer built on it always points to screen_read.
     */
    @Volatile
    private var lastRead: String? = null
    /** The app driven last. */
    private var target: String? = null
    private val windowManager get() = getSystemService(WindowManager::class.java)

    private val scale: Float
        get() = windowManager.maximumWindowMetrics.bounds.let { minOf(1f, LONG_SIDE / maxOf(it.width(), it.height())) }

    override fun onServiceConnected() {
        service = this
        _connected.value = true
    }

    override fun onUnbind(intent: Intent?): Boolean {
        setControl(false)
        service = null
        _connected.value = false
        return super.onUnbind(intent)
    }

    /** When an app last changed what it shows. Kept up to date only while the agent acts. */
    @Volatile
    private var changedAt = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName != packageName) changedAt = SystemClock.uptimeMillis()
    }

    /** Every app reports every change to a service that listens for them, so it listens only during an action. */
    private fun listen(closely: Boolean) {
        val info = serviceInfo ?: return
        val types = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or if (closely) CHANGES else 0
        if (info.eventTypes == types) return
        info.eventTypes = types
        info.notificationTimeout = if (closely) 0 else 200
        serviceInfo = info
    }

    /** Waits until the app in front has shown the same for a moment, at most until [end]. */
    private suspend fun settle(end: Long) {
        while (true) {
            val now = SystemClock.uptimeMillis()
            val left = minOf(changedAt + STILL_MS, end) - now
            if (left <= 0) return
            delay(left)
        }
    }

    /**
     * The same for a window that slides in, which tells nobody. Until it is there, the system says it is still where it
     * started, partly or wholly off the screen, and everything in it with it.
     */
    private suspend fun settleWindow(end: Long) {
        settle(end)
        val screen = windowManager.maximumWindowMetrics.bounds
        while (SystemClock.uptimeMillis() < end && !screen.contains(Rect().also(root()::getBoundsInScreen))) delay(50)
        settle(end)
    }

    override fun onInterrupt() = Unit

    private val language get() = (application as App).languages.select(null)
    private val settings get() = (application as App).settings
    private val window by lazy { ControlWindow(this, ::onTouch) }
    private val home by lazy {
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
    }

    private var question: CompletableDeferred<Boolean?>? = null
    /** Apps refused since control was switched on. */
    private val refused = HashSet<String>()
    private var waiting = false
    /** The user changed something since the agent last looked. */
    @Volatile
    private var touched = false
    /** Since the user last looked, touched the phone or gave a task. A loop gone wrong ends here. */
    private var actions = 0
    /** Commands waiting for the user's yes on the card, oldest first. While there is one the agent touches nothing: it could press Allow itself. */
    private val approvals = MutableStateFlow(emptyList<PermissionPrompt>())
    private val main = Handler(Looper.getMainLooper())
    /** What the card says while the user has the phone, and whether the agent goes on by itself once they let go. */
    private var pausedText = "" to ""
    private var goesOn = false
    private val goOnAlone = Runnable {
        val same = target != null && rootInActiveWindow?.packageName?.toString() == target
        // Somewhere else the user is busy with something of their own; the card's button goes on.
        if (paused.value && approvals.value.isEmpty() && same && !locked) {
            goOn()
            window.vibrate(Tap.On)
        }
    }
    /** The screen was given back while its task still works; what is in front since then is the user's own doing. */
    @Volatile
    private var released = false
    /** For an agent that turned to other work without saying so: the card goes, but nobody is pulled out of an app. */
    private val letGoAlone = object : Runnable {
        override fun run() {
            if (!window.shown || gate.card != null) return
            if (question != null || waiting || paused.value || approvals.value.isNotEmpty()) main.postDelayed(this, IDLE_MS) else letGo()
        }
    }

    private fun letGo() {
        // The limit on actions in a row still counts across it.
        val count = actions
        dismiss()
        actions = count
        released = true
        touched = true
        forgetScreen()
    }

    private val locked get() = getSystemService(KeyguardManager::class.java).isKeyguardLocked
    /** Touches before this moment are the agent's own gestures. */
    @Volatile
    private var ownTouchUntil = 0L

    private fun text(key: String, vararg args: Pair<String, Any>) = language.text("screen_control.$key", *args)

    /** The button named by [key]. */
    private fun action(key: String, primary: Boolean = false, allows: Boolean = primary, run: () -> Unit) =
        ControlWindow.Action(language.text(key), primary, allows, language.original(key), run)

    private val stopAction get() = action("screen_control.stop") {
        setControl(false)
        (application as App).agents.forEach { it.cancelAll() }
    }

    /** Paused because a hand-over was let go while the agent was still at work: it may be about to press Pay. */
    private var heldBack = false
    private var folded = false
    /** The conversation whose turn ended on a hand-over. */
    private var handedFrom: String? = null
    private var alerted = false
    private var awaitingUnlock = false
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            stopAwaitingUnlock()
            if (approvals.value.isEmpty()) showHandover()
        }
    }

    private fun stopAwaitingUnlock() {
        if (awaitingUnlock) unregisterReceiver(unlocked)
        awaitingUnlock = false
    }

    /** Puts the step over the app and refuses the screen to the agent from here on. */
    suspend fun handOver(card: Handover): String = withContext(Dispatchers.Main) {
        active()
        // The card would take the place of the question.
        requireNoApproval()
        if ((application as App).agents.any { it.visible }) {
            throw ScreenException("The omp app is in front, so there is no app to hand over. Say it in the chat instead.")
        }
        val locked = locked
        val front = rootInActiveWindow?.packageName?.toString()
        if (!locked && front != null && front != packageName && front != home) target = front
        gate.hold(card)
        main.removeCallbacks(goOnAlone)
        _paused.value = false
        waiting = false
        folded = false
        forgetScreen()
        window.toTop()
        if (locked) {
            // The facts stay off the lock screen.
            registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_PRESENT))
            awaitingUnlock = true
        } else showHandover()
        if (locked || !getSystemService(PowerManager::class.java).isInteractive) {
            val app = target?.let(packageManager::getLaunchIntentForPackage) ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            KeepAliveService.alert(this@ScreenService, text("handover_title"), card.what, app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            alerted = true
        } else window.vibrate(Tap.On)
        "The card is on screen and the step is now the user's. Screen actions are refused until they come back. End your turn now with one or two lines saying what is left for them."
    }

    private fun showHandover() {
        val card = gate.card ?: return
        if (locked) return
        if (folded) return window.pill(text("handover_pill")) {
            folded = false
            window.toTop()
            showHandover()
        }
        val body = SpannableStringBuilder()
        for ((label, value) in card.facts) {
            val from = body.length
            body.append(label)
            body.setSpan(ForegroundColorSpan(getColor(R.color.control_ink2)), from, body.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            body.append("  ").append(value).append('\n')
        }
        if (body.isNotEmpty()) body.append('\n')
        body.append(card.what)
        window.handOver(text("handover_title"), text("handover_note"), body, listOf(
            action("screen_control.handover_back") {
                handedFrom?.let { (application as App).route.value = it }
                // Coming to the front releases the hand-over.
                openApp()
            },
            action("screen_control.handover_ok", primary = true, allows = false) {
                folded = true
                showHandover()
            },
        ))
    }

    private fun onTouch() {
        // After a hand-over the touches are the point.
        if (gate.card != null || question != null || SystemClock.uptimeMillis() < ownTouchUntil || (application as App).agent.visible) return
        when {
            approvals.value.isNotEmpty() -> {
                touched = true
                lastRead = null
            }
            waiting -> Unit
            paused.value -> waitForQuiet()
            else -> {
                pause(text("paused"), text("paused_why"), goesOn = true)
                window.vibrate(Tap.Stop)
            }
        }
    }

    private fun pause(title: String, why: String, goesOn: Boolean) {
        _paused.value = true
        touched = true
        actions = 0
        forgetScreen()
        window.unmark()
        pausedText = title to why
        this.goesOn = goesOn
        showPaused()
    }

    private fun showPaused() {
        window.show(pausedText.first, pausedText.second, PlanetState.Wait, listOf(stopAction, action("screen_control.resume", primary = true, run = ::goOn)))
        waitForQuiet()
    }

    private fun waitForQuiet() {
        main.removeCallbacks(goOnAlone)
        if (goesOn) main.postDelayed(goOnAlone, QUIET_MS)
    }

    private fun goOn() {
        main.removeCallbacks(goOnAlone)
        heldBack = false
        _paused.value = false
        showGoingOn()
    }

    private fun showGoingOn() = window.show(text("resuming"), text("caption"), PlanetState.Run, listOf(stopAction))

    private fun openApp() = startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun showWaiting() =
        window.show(text("waiting"), text("waiting_why"), PlanetState.Wait, listOf(action("screen_control.view", primary = true, run = ::openApp)))

    /** A button of a question the card asks from now on. */
    private fun answer(key: String, primary: Boolean, allows: Boolean = primary, decide: () -> Unit): ControlWindow.Action {
        // A finger, or a gesture of the agent's, aimed at what was there before must not decide.
        val armed = SystemClock.uptimeMillis() + ARM_MS
        return action(key, primary, allows) {
            if (locked) openApp() // The card also shows over the lock screen, where anyone could press it.
            else if (SystemClock.uptimeMillis() >= armed) decide()
        }
    }

    private fun showApproval(prompt: PermissionPrompt) {
        window.unmark()
        fun reply(kind: String) { prompt.reply(prompt.options.firstOrNull { it.kind == kind }?.id) }
        val delete = prompt.kind == PermissionPrompt.Kind.Delete
        val question = prompt.command?.let { language.question(it, prompt.folder) }
        // What does not fit the few lines of the card goes where it must be scrolled through before allowing. The
        // command itself is then left to the app: scrolling past its code would teach nobody anything.
        val long = question?.about?.takeIf { it.length > ABOUT_FITS || it.count { c -> c == '\n' } > 2 }
        val sure = question?.known != false
        val english = question?.english
        val original = if (question != null) listOfNotNull(english?.title, english?.about.takeIf { long == null })
        else listOfNotNull(language.original(prompt.kind.title), if (delete) language.original("approval.delete_warning") else null)
        window.show(
            question?.title ?: language.text(prompt.kind.title),
            if (long != null) "" else question?.about ?: if (delete) language.text("approval.delete_warning") else prompt.why.orEmpty(), PlanetState.Wait,
            listOfNotNull(
                answer("approval.deny", primary = !sure, allows = false) { reply("reject_once") },
                if (prompt.remember == null) null else answer("approval.allow_always", primary = false, allows = true) { prompt.allowAlways() },
                answer("approval.allow_once", primary = sure, allows = true) { reply("allow_once") },
            ),
            long?.let { listOfNotNull(it, english?.about).joinToString("\n\n") } ?: prompt.detail, unfold = question?.takeIf { long == null }?.let { language.text("approval.details") }, reads = long != null || prompt.kind == PermissionPrompt.Kind.Send,
            original = original.filter(String::isNotEmpty).joinToString("\n").ifEmpty { null },
        )
    }

    /** What the card shows once a question is out of the way. */
    private fun restore() {
        val next = approvals.value.firstOrNull()
        when {
            next != null -> showApproval(next)
            waiting -> showWaiting()
            gate.card != null -> {
                // The approval card had a frame and its own place.
                window.toTop()
                showHandover()
            }
            paused.value -> showPaused()
            released -> window.hide()
            else -> showGoingOn()
        }
    }

    /** Clears every open state; what still waits for the user gets no answer. */
    private fun dismiss() {
        main.removeCallbacks(goOnAlone)
        main.removeCallbacks(letGoAlone)
        approvals.value = emptyList()
        actions = 0
        lastRead = null
        _paused.value = false
        heldBack = false
        waiting = false
        question?.complete(null)
        gate.release()
        handedFrom = null
        stopAwaitingUnlock()
        if (alerted) KeepAliveService.clearAlert(this)
        alerted = false
        window.hide()
    }

    /** Unlike after a touch, only the user's button or a new message goes on. */
    private fun holdBack() {
        heldBack = true
        _paused.value = true
        touched = true
        forgetScreen()
        pausedText = text("paused") to text("handover_paused_why")
        goesOn = false
    }

    /** After the user had the phone, neither the ids nor the list the agent holds can be trusted. */
    private fun forgetScreen() {
        elements = emptyList()
        lastRead = null
    }

    /** Before each step: waits while the user has the phone, checks the apps on screen, says what happens next. */
    private suspend fun step(doing: String, looks: Boolean = false): AccessibilityNodeInfo {
        if (approvals.value.isNotEmpty()) {
            withTimeoutOrNull(PAUSE_MS) { approvals.first { it.isEmpty() } } ?: throw ScreenException("The user has not answered a question about a command yet; nothing was done. Stop here and tell them.")
            active()
        }
        if (paused.value) {
            withTimeoutOrNull(PAUSE_MS) { paused.first { !it } } ?: throw ScreenException("The user is using the phone; nothing was done. Stop here and tell them how to go on.")
            active()
        }
        if (looks) touched = false else {
            requireUntouched()
            count()
        }
        val root = root()
        visibleApps(root).forEach { permit(it) }
        announce(doing, root.packageName.toString())
        // The question may have taken a while.
        return root()
    }

    private suspend fun count() {
        if (++actions <= MAX_ACTIONS) return
        withContext(Dispatchers.Main) { pause(text("many", "count" to MAX_ACTIONS), text("many_why"), goesOn = false) }
        throw ScreenException("$MAX_ACTIONS actions in a row; the user was asked whether to go on. Call screen_read, which waits for them.")
    }

    private fun requireUntouched() {
        requireNoApproval()
        if (released) throw ScreenException("The screen was given back to the user, so the ids are out of date; nothing was done. Start again with app_open, or screen_read if the app is still in front.")
        if (touched) throw ScreenException("The user used the phone in between; nothing was done. Call screen_read, which waits until they are done, then go on.")
    }

    private fun requireNoApproval() {
        if (approvals.value.isNotEmpty()) throw ScreenException("The user is being asked about a command; nothing was done. Call screen_read, which waits for their answer.")
    }

    private suspend fun announce(doing: String, app: String) = withContext(Dispatchers.Main) {
        if (!_control.value || paused.value || approvals.value.isNotEmpty()) return@withContext
        waiting = false
        released = false
        window.show(doing, text("in_app", "app" to appName(app)), PlanetState.Run, listOf(stopAction))
    }

    /** Asks once per app. The card is not reachable for the agent: it makes no gesture while a question is open. */
    private suspend fun permit(app: String) {
        if (app == home || app in settings.allowedApps.value) return
        val answer = if (app in refused) false else withContext(Dispatchers.Main) {
            approvals.first { it.isEmpty() }
            val asked = CompletableDeferred<Boolean?>()
            question = asked
            val name = appName(app)
            window.show(text("ask", "app" to name), text("ask_why"), PlanetState.Wait, listOf(
                answer("screen_control.refuse", primary = false) { asked.complete(false) },
                answer("screen_control.allow", primary = true) { asked.complete(true) },
            ), original = listOfNotNull(language.original("screen_control.ask", "app" to name), language.original("screen_control.ask_why")).joinToString("\n").ifEmpty { null })
            try {
                withTimeoutOrNull(QUESTION_MS) { asked.await() }
            } finally {
                question = null
                if (approvals.value.isEmpty()) window.hide() else restore()
            }
        }
        when (answer) {
            true -> settings.setAllowed(app, true)
            false -> {
                refused += app
                throw ScreenException("The user did not allow $app. Do not try another way into it.")
            }
            null -> throw ScreenException("The user has not answered whether you may use $app; nothing was done. Ask them in your reply.")
        }
    }

    private fun appName(app: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(app, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        app
    }

    private suspend fun mark(bounds: Rect, pause: Long) {
        withContext(Dispatchers.Main) { if (_control.value && !paused.value && approvals.value.isEmpty()) window.mark(bounds) }
        delay(pause)
        active()
        requireUntouched()
    }

    private suspend fun unmark() = withContext(Dispatchers.Main) { window.unmark() }

    /** The window the agent may see and touch. Its own app is off limits: that is where the user approves things. */
    private fun root(): AccessibilityNodeInfo {
        active()
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) throw ScreenException("The phone is locked.")
        // Android answers from a cache that only content events clear. Read stale, a tap looks lost and is repeated.
        if (Build.VERSION.SDK_INT >= 33) clearCache()
        val root = rootInActiveWindow?.also { if (Build.VERSION.SDK_INT < 33) it.refresh() } ?: throw ScreenException("The screen cannot be read: it shows a protected window.")
        visibleApps(root).forEach(::requireAllowed)
        target = root.packageName.toString()
        return root
    }

    /** Split screen, pop-up and picture-in-picture put other apps within reach of a tap or a screenshot. */
    private fun visibleApps(root: AccessibilityNodeInfo): Set<String> =
        appWindows().mapNotNullTo(HashSet()) { it.root?.packageName?.toString() } + root.packageName.toString()

    private fun appWindows() = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }

    private fun requireAllowed(app: String) {
        BlockedApps.refusal(app, packageName)?.let { throw ScreenException(it) }
    }

    /**
     * Finds what shows below an element. On a web page a box can have no height of its own while its content runs over,
     * so there it also looks through some that do not show themselves.
     */
    private class Shown(private var hidden: Int = 600) {
        fun below(node: AccessibilityNodeInfo, inPage: Boolean = false, through: Int = 0, act: (AccessibilityNodeInfo, inPage: Boolean) -> Unit) {
            val page = inPage || isPage(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                if (Build.VERSION.SDK_INT < 33) child.refresh()
                if (child.isVisibleToUser) act(child, page) else if (page && through < 4 && hidden-- > 0) below(child, true, through + 1, act)
            }
        }
    }

    private fun showsPassword(root: AccessibilityNodeInfo): Boolean {
        // Giving up early would let a password into a picture.
        val shown = Shown(hidden = 10_000)
        var found = false
        fun visit(node: AccessibilityNodeInfo, inPage: Boolean) {
            if (node.isPassword) found = true
            if (!found) shown.below(node, inPage, act = ::visit)
        }
        visit(root, false)
        return found
    }

    /** A picture holds every window, not only the one in front. */
    private fun requireNoPassword(root: AccessibilityNodeInfo) {
        if (showsPassword(root) || appWindows().any { window -> window.root?.let(::showsPassword) == true }) {
            throw ScreenException("A password field is on screen, so no screenshot was taken. Use screen_read.")
        }
    }

    suspend fun read(): Seen = withPicture(describe(step(text("reading"), looks = true)))

    /** The last list has a large part that says nothing, such as a page still loading, a game or a map. */
    private var hollow = false

    private suspend fun withPicture(list: String): Seen {
        if (!hollow) return Seen(list)
        val picture = try {
            screenshot()
        } catch (_: ScreenException) {
            return Seen(list)
        }
        return Seen("$list\nPart of this screen has no elements to list, so a screenshot comes with it. Its pixels are the coordinates screen_tap takes.", picture)
    }

    private fun describe(root: AccessibilityNodeInfo): String {
        val screen = windowManager.maximumWindowMetrics.bounds.let { it.width() * it.height() }
        var labels = 0
        hollow = false
        val found = ArrayList<Element>()
        val out = StringBuilder("app: ${root.packageName}\n")
        val factor = scale
        val shown = Shown()
        fun visit(node: AccessibilityNodeInfo, depth: Int, inPage: Boolean) {
            if (found.size >= MAX_ELEMENTS) return
            val label = label(node)
            if (label.isNotEmpty()) labels++
            val useful = label.isNotEmpty() || node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable || node.isCheckable
            if (useful) {
                val bounds = Rect().also(node::getBoundsInScreen)
                out.append("  ".repeat(minOf(depth, 10))).append('[').append(found.size).append("] ")
                    .append(node.className?.toString()?.substringAfterLast('.') ?: "View")
                if (label.isNotEmpty()) out.append(" \"").append(label).append('"')
                out.append(" @").append((bounds.centerX() * factor).roundToInt()).append(',').append((bounds.centerY() * factor).roundToInt())
                if (node.isClickable) out.append(" clickable")
                if (node.isEditable) out.append(" editable")
                if (node.isPassword) out.append(" password")
                if (node.isScrollable) out.append(" scrollable")
                if (node.isCheckable) out.append(if (node.isChecked) " checked" else " unchecked")
                if (node.isSelected) out.append(" selected")
                if (node.isFocused) out.append(" focused")
                if (!node.isEnabled) out.append(" disabled")
                out.append('\n')
                found += Element(node, signature(node))
            }
            val listed = found.size
            shown.below(node, inPage) { child, page -> visit(child, if (useful) depth + 1 else depth, page) }
            if (found.size == listed && isPage(node)) {
                val bounds = Rect().also(node::getBoundsInScreen)
                if (bounds.width() * bounds.height() > screen / 4) hollow = true
            }
        }
        visit(root, 0, false)
        if (labels == 0) hollow = true
        elements = found
        return out.toString().also { lastRead = it }
    }

    /** Passwords never leave the phone, not even through descriptions. */
    private fun label(node: AccessibilityNodeInfo): String {
        if (node.isPassword) return ""
        val all = listOfNotNull(node.text, node.contentDescription, node.hintText).map { it.toString().trim() }
            .filter { it.isNotEmpty() }.distinct().joinToString(" | ")
        // Before the line is flattened and cut, which would hide a key's end from the patterns.
        return hideSecrets(all).replace(CONTROL, " ").take(160)
    }

    private fun signature(node: AccessibilityNodeInfo) =
        "${node.className}|${node.viewIdResourceName}|${if (node.isEditable) "" else label(node)}"

    private fun element(id: Int): AccessibilityNodeInfo {
        val element = elements.getOrNull(id) ?: throw ScreenException("No element $id. Call screen_read again.")
        // Lists reuse views: the same node may show something else by now.
        if (!element.node.refresh() || signature(element.node) != element.signature) {
            throw ScreenException("Element $id changed since screen_read; nothing was done. Call screen_read again.")
        }
        requireAllowed(element.node.packageName.toString())
        return element.node
    }

    /** Presses several elements of one screen in order; stops at the first that changed. */
    suspend fun tapAll(ids: List<Int>): Seen {
        val pressed = ArrayList<String>()
        ids.forEachIndexed { done, id ->
            elements.getOrNull(id)?.let { pressed += label(it.node).ifEmpty { "element $id" } }
            try {
                press(id, null, null, long = false, quick = done > 0)
            } catch (e: ScreenException) {
                throw ScreenException("Tapped $done of ${ids.size}. ${e.message}")
            }
        }
        // Naming what was pressed lets the agent notice a wrong id by itself.
        return after().let { Seen("Tapped: ${pressed.joinToString()}\n${it.text}", it.jpeg) }
    }

    suspend fun tap(id: Int?, x: Int?, y: Int?, long: Boolean): Seen {
        press(id, x, y, long)
        return after()
    }

    /**
     * Presses the send button [id] once [approve], which shows the user what is in the input fields, says yes, and only
     * if the screen still holds the same then.
     */
    suspend fun send(id: Int, to: String, approve: suspend (Draft) -> Unit): Seen {
        step(text("checking_send"))
        val button = element(id)
        val same = elements[id].signature
        if (elements.count { it.signature == same } != 1) throw ScreenException(SEND_UNCLEAR)
        val asked = draft(root(), to, button)
        approve(asked)
        // Answered in the omp app, the other one takes a moment to come back.
        withTimeoutOrNull(START_MS) { while (rootInActiveWindow?.packageName != asked.app) delay(50) }
        settleWindow(SystemClock.uptimeMillis() + MOST_MS)
        describe(step(text("checking_send"), looks = true))
        val now = elements.indices.singleOrNull { elements[it].signature == same } ?: throw ScreenException(SEND_CHANGED)
        if (draft(root(), to, elements[now].node) != asked) throw ScreenException(SEND_CHANGED)
        press(now, null, null, long = false)
        return after()
    }

    private fun draft(root: AccessibilityNodeInfo, to: String, button: AccessibilityNodeInfo): Draft {
        val fields = ArrayList<String>()
        val words = ArrayList<String>()
        val shown = Shown()
        fun visit(node: AccessibilityNodeInfo, inPage: Boolean) {
            if (node.isPassword) throw ScreenException("Nothing was sent: a password field is on screen. Use screen_handover.")
            if (node.isEditable) fields += if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
            else listOfNotNull(node.text, node.contentDescription).mapTo(words) { it.toString() }
            shown.below(node, inPage, act = ::visit)
        }
        visit(root, false)
        return Draft.of(root.packageName.toString(), to, label(button), fields, words)
    }

    private suspend fun press(id: Int?, x: Int?, y: Int?, long: Boolean, quick: Boolean = false) {
        val name = id?.let { elements.getOrNull(it) }?.let { label(it.node) }.orEmpty().substringBefore(" | ").take(40)
        step(if (name.isEmpty()) text("tapping") else text("tapping_name", "name" to name))
        if (id != null) {
            val node = element(id)
            mark(Rect().also(node::getBoundsInScreen), if (quick) 120 else MARK_MS)
            // The mark took time: the element must still be the same.
            element(id)
            val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
            val target = generateSequence(node) { it.parent }.firstOrNull { if (long) it.isLongClickable else it.isClickable }
            // Android tells other windows about an accessibility click as if it were a touch outside them.
            ownTouchUntil = Long.MAX_VALUE
            val pressed = target?.performAction(action) == true
            ownTouchUntil = SystemClock.uptimeMillis() + 300
            if (!pressed) {
                val bounds = Rect().also(node::getBoundsInScreen)
                gesture(bounds.exactCenterX(), bounds.exactCenterY(), bounds.exactCenterX(), bounds.exactCenterY(), if (long) 700 else 60)
            }
        } else {
            if (x == null || y == null) throw ScreenException("Give an id, or x and y.")
            mark(around(x / scale, y / scale), MARK_MS)
            gesture(x / scale, y / scale, x / scale, y / scale, if (long) 700 else 60)
        }
        unmark()
    }

    private fun around(x: Float, y: Float): Rect {
        val half = 24 * resources.displayMetrics.density
        return Rect((x - half).toInt(), (y - half).toInt(), (x + half).toInt(), (y + half).toInt())
    }

    /**
     * Scrolls the list or page [id] is in, or the largest one, and returns all it passed: a call for each screen would
     * have the agent think for seconds about every one. Each screen goes through [step] as an action of its own.
     */
    suspend fun scroll(id: Int?, up: Boolean, until: String?, screens: Int): Seen {
        val passed = Passed(up)
        val wanted = until?.trim()?.ifEmpty { null }
        var count = 0
        val ended = try {
            val root = step(text("collecting"), looks = true)
            var list = id?.let { element(it) }?.let { from -> generateSequence(from) { it.parent }.firstOrNull { it.isScrollable } } ?: largestList(root)
                ?: throw ScreenException("Nothing on this screen scrolls.")
            var shown = lines(list)
            passed.add(shown)
            var why: String? = null
            while (why == null) {
                if (wanted != null && shown.any { it.contains(wanted, ignoreCase = true) }) why = "Found \"$wanted\"; it is on the screen now."
                else if (count >= screens) why = "Stopped after $count screens; there may be more. Call it again to go on."
                else if (passed.full) why = "Stopped because this is a lot of text; there is more. Call it again to go on."
                else {
                    step(text("collecting"))
                    val began = SystemClock.uptimeMillis()
                    if (!move(list, up)) why = END
                    else {
                        delay(FIRST_MS)
                        settle(began + MOST_MS)
                        // Not a step: that would forgive a touch of the user meanwhile.
                        requireUntouched()
                        root().let(::visibleApps).forEach { permit(it) }
                        val now = root()
                        // Some apps build the list anew.
                        if (!list.refresh()) list = largestList(now) ?: throw ScreenException("The list is gone from the screen.")
                        val next = lines(list)
                        if (next == shown) why = END else {
                            count++
                            passed.add(next)
                            shown = next
                        }
                    }
                }
            }
            why
        } catch (e: ScreenException) {
            // What was read so far is still true.
            if (count == 0) throw e
            return Seen("$passed\n\nStopped after $count screens: ${e.message}")
        }
        val now = after(brief = false)
        return Seen("Scrolled $count screens. From top to bottom:\n$passed\n\n$ended\nThe screen now, with ids to act on:\n${now.text}", now.jpeg)
    }

    /** Sideways lists and pages that turn are left alone: scrolling them forward leads somewhere else. */
    private fun largestList(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var size = 0
        val shown = Shown()
        fun visit(node: AccessibilityNodeInfo, inPage: Boolean) {
            val name = node.className?.toString().orEmpty()
            if (node.isScrollable && "Pager" !in name && "Horizontal" !in name) {
                val area = Rect().also(node::getBoundsInScreen).let { it.width() * it.height() }
                // Of equal ones the inner scrolls.
                if (area >= size) {
                    best = node
                    size = area
                }
            }
            shown.below(node, inPage, act = ::visit)
        }
        visit(root, false)
        return best
    }

    /** Whether there was somewhere to go, as far as the app says. */
    private suspend fun move(list: AccessibilityNodeInfo, up: Boolean): Boolean {
        val known = list.actionList
        val action = (if (up) listOf(AccessibilityAction.ACTION_SCROLL_UP, AccessibilityAction.ACTION_SCROLL_BACKWARD)
        else listOf(AccessibilityAction.ACTION_SCROLL_DOWN, AccessibilityAction.ACTION_SCROLL_FORWARD)).firstOrNull { it in known }
        if (action != null) return list.performAction(action.id)
        // At its end a list offers only the way back.
        if (known.any { it == AccessibilityAction.ACTION_SCROLL_FORWARD || it == AccessibilityAction.ACTION_SCROLL_BACKWARD }) return false
        val bounds = Rect().also(list::getBoundsInScreen)
        val (from, to) = (bounds.top + bounds.height() * 0.8f to bounds.top + bounds.height() * 0.25f).let { if (up) it.second to it.first else it }
        gesture(bounds.exactCenterX(), from, bounds.exactCenterX(), to, 350)
        return true
    }

    /** The words in [list], a line for each element that has any. */
    private fun lines(list: AccessibilityNodeInfo): List<String> {
        val out = ArrayList<String>()
        val shown = Shown()
        fun visit(node: AccessibilityNodeInfo, above: String, inPage: Boolean) {
            if (out.size >= MAX_ELEMENTS) return
            val label = label(node)
            val state = if (node.isCheckable) if (node.isChecked) " [checked]" else " [unchecked]" else ""
            // A row often says all its parts at once, and then each part again.
            if (label.isNotEmpty() && label !in above || state.isNotEmpty()) out += label + state
            shown.below(node, inPage) { child, page -> visit(child, label.ifEmpty { above }, page) }
        }
        visit(list, "", false)
        return out
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): Seen {
        step(text("scrolling"))
        mark(around(x1 / scale, y1 / scale), MARK_MS)
        unmark()
        gesture(x1 / scale, y1 / scale, x2 / scale, y2 / scale, 350)
        return after()
    }

    /**
     * An address bar takes text without being focused, but then does not go anywhere on enter; some open another field
     * when they are. So the field is focused as a finger would, and the text goes where the cursor is then.
     */
    private suspend fun focused(field: AccessibilityNodeInfo): AccessibilityNodeInfo {
        if (field.isFocused) return field
        val name = field.viewIdResourceName
        val began = SystemClock.uptimeMillis()
        ownTouchUntil = Long.MAX_VALUE
        val pressed = field.performAction(AccessibilityNodeInfo.ACTION_CLICK) || field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        ownTouchUntil = SystemClock.uptimeMillis() + 300
        if (!pressed) return field
        delay(FIRST_MS)
        settle(began + MOST_MS)
        active()
        requireUntouched()
        val now = root().findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val still = field.refresh()
        return if (now?.isEditable == true && (!still || now.viewIdResourceName == name)) now else field
    }

    suspend fun type(id: Int?, text: String, submit: Boolean): Seen {
        val root = step(text("typing"))
        val field = if (id != null) element(id) else root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (field?.isEditable != true) throw ScreenException("Not an input field. Give the id of an editable element.")
        if (field.isPassword) throw ScreenException("This is a password field. Ask the user to fill it in.")
        mark(Rect().also(field::getBoundsInScreen), MARK_MS)
        unmark()
        val node = focused(field)
        if (node.isPassword) throw ScreenException("This is a password field. Ask the user to fill it in.")
        val arguments = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) throw ScreenException("The field does not accept text.")
        if (submit && !node.performAction(AccessibilityAction.ACTION_IME_ENTER.id)) {
            throw ScreenException("Text entered, but the field has no enter action. Tap the button instead.")
        }
        return after()
    }

    suspend fun key(name: String): Seen {
        val action = KEYS[name] ?: throw ScreenException("Unknown key: $name")
        requireUntouched()
        count()
        // Home is the way out of a blocked app; back would act inside it.
        if (action == GLOBAL_ACTION_BACK) root()
        if (!performGlobalAction(action)) throw ScreenException("The system refused the key.")
        return after()
    }

    suspend fun open(packageName: String): Seen {
        requireAllowed(packageName)
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: throw ScreenException("No app $packageName. See app_list.")
        if (paused.value) step(text("reading"), looks = true)
        if (locked) throw ScreenException("The phone is locked.")
        permit(packageName)
        active()
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        withTimeoutOrNull(START_MS) { while (rootInActiveWindow?.packageName != packageName) delay(50) }
        // A start shows an empty window or a logo first, and that keeps still too.
        delay(LOGO_MS)
        // Opening an app is how a conversation starts on the screen, so it may hold no list yet.
        return after(brief = false)
    }

    /** The screen after an action; with [brief], only a note when it lists the same as the agent got last. */
    private suspend fun after(brief: Boolean = true): Seen {
        val began = SystemClock.uptimeMillis()
        delay(FIRST_MS)
        return try {
            settleWindow(began + MOST_MS)
            var root = step(text("reading"), looks = true)
            // Taken after step, which may wait through a pause that forgets it.
            val before = lastRead
            // Listed again either way, so the ids lead to the nodes there are now.
            var now = describe(root)
            // Slow apps have not begun yet, and having the agent look again takes far longer than waiting here.
            if (hollow || now == before) {
                val seen = changedAt
                val end = began + if (hollow) MOST_MS else LATE_MS
                while (changedAt == seen && SystemClock.uptimeMillis() < end) delay(50)
                settleWindow(began + MOST_MS)
                root = step(text("reading"), looks = true)
                now = describe(root)
            }
            if (brief && now == before) {
                Seen("app: ${root.packageName}\nScreen unchanged: it lists the same as the last list you were given, and those element ids still work. If you do not have that list, call screen_read.")
            } else withPicture(now)
        } catch (e: ScreenException) {
            Seen("Done. ${e.message}")
        }
    }

    private suspend fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long) {
        root()
        val path = Path().apply { moveTo(x1, y1); if (x1 != x2 || y1 != y2) lineTo(x2, y2) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
        // The card is shown on this thread too, so no gesture starts once it asks something.
        val done = withContext(Dispatchers.Main) {
            requireNoApproval()
            ownTouchUntil = Long.MAX_VALUE
            suspendCancellableCoroutine { next ->
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(description: GestureDescription?) = next.resume(true)
                    override fun onCancelled(description: GestureDescription?) = next.resume(false)
                }
                if (!dispatchGesture(gesture, callback, null)) next.resume(false)
            }
        }
        ownTouchUntil = SystemClock.uptimeMillis() + 300
        if (!done) throw ScreenException("The system cancelled the gesture.")
    }

    suspend fun screenshot(): ByteArray {
        val before = step(text("reading"), looks = true)
        requireNoPassword(before)
        val apps = visibleApps(before)
        var image: Bitmap? = null
        try {
            try {
                withContext(Dispatchers.Main) { window.setVisible(false) }
                // The system hides them some frames later, and under load many.
                withTimeoutOrNull(HIDDEN_MS) { while (windows.any { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }) delay(16) }
                delay(80)
                image = capture()
                // Hiding the card took a while. What came up meanwhile is in the picture, and was not checked.
                val now = root()
                if (visibleApps(now) != apps) throw ScreenException("Another app came up while the screenshot was taken, so it was thrown away. Call screen_read.")
                requireNoPassword(now)
            } finally {
                withContext(NonCancellable + Dispatchers.Main) { window.setVisible(true) }
            }
            val bitmap = image ?: throw ScreenException("Screenshot refused; the window may be protected, or the last one was under a second ago.")
            return withContext(Dispatchers.Default) {
                val factor = scale
                val scaled = Bitmap.createScaledBitmap(bitmap, (bitmap.width * factor).roundToInt(), (bitmap.height * factor).roundToInt(), true)
                try {
                    ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
                } finally {
                    // At a factor of 1 it is the source itself.
                    if (scaled !== bitmap) scaled.recycle()
                }
            }
        } finally {
            image?.recycle()
        }
    }

    private suspend fun capture(): Bitmap? = suspendCancellableCoroutine { next ->
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val hardware = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                val image = hardware?.copy(Bitmap.Config.ARGB_8888, false)
                hardware?.recycle()
                result.hardwareBuffer.close()
                // Nobody takes it when the call was cancelled meanwhile.
                next.resume(image) { _, unused, _ -> unused?.recycle() }
            }

            override fun onFailure(code: Int) = next.resume(null)
        })
    }

    companion object {
        private const val LONG_SIDE = 1280f
        private const val MAX_ELEMENTS = 500
        private const val MAX_ACTIONS = 100
        private const val ABOUT_FITS = 90
        private const val MARK_MS = 280L
        private const val CHANGES = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_WINDOWS_CHANGED
        /** An app needs this long to begin with what it was told. */
        private const val FIRST_MS = 150L
        /** Nothing changed for this long: it is done. */
        private const val STILL_MS = 150L
        /** Something that never keeps still, such as a video, is read as it is. */
        private const val MOST_MS = 1_500L
        /** How long to wait for a change that has not begun. */
        private const val LATE_MS = 700L
        private const val START_MS = 2_500L
        private const val LOGO_MS = 300L
        private const val HIDDEN_MS = 600L
        private const val END = "This is the end, unless the app is still loading more."

        private fun isPage(node: AccessibilityNodeInfo) = node.className?.endsWith("WebView") == true
        private const val PAUSE_MS = 5 * 60_000L
        private const val QUESTION_MS = 2 * 60_000L
        /** How long the user must leave the screen alone before the agent goes on by itself. */
        private const val QUIET_MS = 5_000L
        private const val IDLE_MS = 60_000L
        /** Longer than the longest gesture, a long press of 700 ms. */
        private const val ARM_MS = 800L
        private val CONTROL = Regex("[\\p{Cc}\\p{Cf}]+")

        val KEYS = mapOf(
            "back" to GLOBAL_ACTION_BACK,
            "home" to GLOBAL_ACTION_HOME,
            "recents" to GLOBAL_ACTION_RECENTS,
        )

        @Volatile
        private var service: ScreenService? = null
        private val gate = HandoverGate()

        /** Throws while a step is the user's. */
        fun requireFree() = gate.requireFree()
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected

        /** Off at every app start. */
        private val _control = MutableStateFlow(false)
        val control: StateFlow<Boolean> = _control

        /** The agent wants to act while control is off; true switches it on. The app shows the question. */
        private val _wanted = MutableStateFlow<CompletableDeferred<Boolean>?>(null)
        val wanted: StateFlow<CompletableDeferred<Boolean>?> = _wanted

        /** The user said no, or nothing; they are not asked again until they write or switch it on. */
        @Volatile
        private var controlRefused = false
        private const val NOT_SWITCHED_ON = "The user did not switch screen control on. Do not try again; go on without the screen or tell them what you need it for."

        /** Asks the user to switch control on if it is off, and waits for the answer. */
        suspend fun ready(app: App) {
            // The hidden screen needs no accessibility service.
            if (service == null && !BackScreen.on || _control.value) return
            if (controlRefused) throw ScreenException(NOT_SWITCHED_ON)
            withContext(Dispatchers.Main) {
                val asked = CompletableDeferred<Boolean>()
                _wanted.value = asked
                val away = !app.agent.visible
                if (away) KeepAliveService.alert(app, app.languages.select(null).text("screen_control.turn_on_title"), app.languages.select(null).text("screen_control.waiting_why"))
                try {
                    if (withTimeoutOrNull(QUESTION_MS) { asked.await() } == true) setControl(true)
                    else {
                        controlRefused = true
                        throw ScreenException(NOT_SWITCHED_ON)
                    }
                } finally {
                    _wanted.value = null
                    if (away) KeepAliveService.clearAlert(app)
                }
            }
        }

        /** The user took the phone back; the agent waits. */
        private val _paused = MutableStateFlow(false)
        val paused: StateFlow<Boolean> = _paused

        /** Main thread only. */
        fun setControl(on: Boolean) {
            if (service == null && !BackScreen.on) return
            _control.value = on
            if (on) {
                controlRefused = false
                service?.refused?.clear()
            } else service?.dismiss()
        }

        /** The user wrote to the agent, which lifts what waited for their word. Main thread only. */
        fun newMessage() {
            controlRefused = false
            // It may start another conversation, which has seen nothing.
            service?.lastRead = null
            val current = service?.takeIf { it.heldBack } ?: return
            current.heldBack = false
            _paused.value = false
        }

        /** Around each screen action. Once there has been none for a while, the card goes. */
        fun acting(now: Boolean) {
            val current = service ?: return
            current.main.removeCallbacks(current.letGoAlone)
            current.listen(closely = now)
            if (!now) current.main.postDelayed(current.letGoAlone, IDLE_MS)
        }

        /** The agent needs the screen no more, though it still works. Whether this app was opened again. Main thread only. */
        fun release(route: String): Boolean {
            val current = service ?: return false
            if (gate.card != null || (!current.window.shown && !_paused.value)) return false
            val back = bringBack(route)
            current.letGo()
            return back
        }

        /** Nobody is being acted for: hides the card until the next action, unless it hands a step over. Main thread only. */
        fun rest() {
            if (gate.card == null) service?.dismiss()
        }

        /** Opening this app to look at the work takes the phone back too. Main thread only. */
        fun onAppOpened() {
            val current = service ?: return
            if (gate.card != null) {
                current.dismiss()
                if ((current.application as App).agents.any { it.workingScreen }) current.holdBack()
                return
            }
            if (current.question != null) return
            current.main.removeCallbacks(current.goOnAlone)
            // The same questions are answered in the app from here on.
            val asking = current.approvals.value.isNotEmpty()
            current.approvals.value = emptyList()
            if (!_paused.value && (!current.window.shown || current.waiting || asking)) return current.dismiss()
            if (!_paused.value) {
                current.pausedText = current.text("paused") to current.text("paused_why")
                current.goesOn = true
            }
            _paused.value = true
            current.touched = true
            current.lastRead = null
            current.window.hide()
        }

        /** Goes on after a pause, back in the app the agent was working in. Main thread only. */
        fun resume() {
            service?.heldBack = false
            _paused.value = false
            returnToTarget()
        }

        /** The agent needs an answer in this app while another one is in front. Main thread only. */
        fun askToReturn() {
            val current = service?.takeIf { _control.value } ?: return
            current.waiting = true
            if (current.question == null && current.approvals.value.isEmpty()) current.showWaiting()
        }

        /** Asks about a command right on the card, over the app the agent works in. Main thread only. */
        fun approve(prompt: PermissionPrompt) {
            val current = service?.takeIf { _control.value } ?: return
            if (current.locked || prompt.options.none { it.kind == "allow_once" }) return askToReturn()
            if (prompt in current.approvals.value) return
            current.approvals.value += prompt
            if (current.question == null && current.approvals.value.size == 1) current.showApproval(prompt)
        }

        /** [prompt] was answered, here or in the app, or is no longer asked. Main thread only. */
        fun settle(prompt: PermissionPrompt) {
            val current = service ?: return
            if (prompt !in current.approvals.value) return
            current.approvals.value -= prompt
            if (current.question == null) current.restore()
        }

        /**
         * The work on the screen is done: opens this app again, where the answer is. Not when the user has the phone
         * or went to an app of their own. Main thread only.
         */
        fun bringBack(route: String): Boolean {
            val current = service?.takeIf { _control.value } ?: return false
            // A handed-over step keeps the user in that app, and needs no other notification.
            if (gate.card != null) {
                current.handedFrom = route
                return true
            }
            if (_paused.value || current.released || current.locked) return false
            val front = current.rootInActiveWindow?.packageName?.toString()
            if (front == null || (front != current.target && front != current.home)) return false
            (current.application as App).route.value = route
            current.openApp()
            return true
        }

        /** Approving brings this app to the front, where the agent can do nothing; this goes back to its work. */
        fun returnToTarget() {
            val current = service?.takeIf { _control.value && !it.released } ?: return
            val intent = current.target?.let(current.packageManager::getLaunchIntentForPackage) ?: return
            current.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        /** Throws while control is off. */
        fun requireControl() {
            if (!_control.value) throw ScreenException("The user has not switched screen control on. Ask them to do it in the omp app's settings, under 권한 > 화면 조작.")
        }

        fun active(): ScreenService {
            val current = service ?: throw ScreenException("Screen access is off. Ask the user to enable it in the omp app's settings, under 권한 > 화면 조작.")
            requireControl()
            return current
        }
    }
}
