package sh.omp.helper.server

import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.UiAutomation
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import org.json.JSONArray
import org.json.JSONObject

/** Reads and presses what is on one display through UiAutomation, the way the uiautomator command connects to it. */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
internal class Ui {
    private class Element(val node: AccessibilityNodeInfo, val signature: String)

    private var automation: UiAutomation? = null
    private var elements = emptyList<Element>()
    /** The apps whose changes count; the user's own apps never keep still. */
    @Volatile
    private var watched = emptySet<String>()
    @Volatile
    private var changedAt = 0L

    private fun connect(): UiAutomation = automation ?: run {
        val thread = HandlerThread("automation").apply { start() }
        val connectionClass = Class.forName("android.app.IUiAutomationConnection")
        val constructor = UiAutomation::class.java.getDeclaredConstructor(Looper::class.java, connectionClass).apply { isAccessible = true }
        val connection = Class.forName("android.app.UiAutomationConnection").getConstructor().newInstance()
        val made = constructor.newInstance(thread.looper, connection)
        // Without the flag every accessibility service of the user is switched off while we are connected.
        UiAutomation::class.java.getMethod("connect", Int::class.javaPrimitiveType).invoke(made, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        made.setOnAccessibilityEventListener { if (it.packageName?.toString() in watched) changedAt = SystemClock.uptimeMillis() }
        made.serviceInfo = made.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            eventTypes = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        }
        made.also { automation = it }
    }

    fun disconnect() {
        val old = automation ?: return
        automation = null
        try {
            UiAutomation::class.java.getMethod("disconnect").invoke(old)
        } catch (e: ReflectiveOperationException) {
            System.err.println("disconnect: ${Main.describe(e)}")
        }
    }

    fun forget() {
        elements = emptyList()
        watched = emptySet()
    }

    /**
     * Waits until the app has begun to change and then shown the same for a moment. An app just [opened] shows an empty
     * window or a logo first.
     */
    fun settle(display: Int, opened: Boolean = false) {
        val began = SystemClock.uptimeMillis()
        val end = began + MOST_MS
        SystemClock.sleep(if (opened) LOGO_MS else FIRST_MS)
        while (changedAt < began && SystemClock.uptimeMillis() < began + LATE_MS) SystemClock.sleep(50)
        still(end)
        // A window that slides in tells nobody. Until it is there, everything in it seems to lie off the screen.
        while (SystemClock.uptimeMillis() < end && slides(display)) SystemClock.sleep(50)
        still(end)
    }

    /** Waits while an app just opened shows only its logo, which has nothing to read. */
    fun fill(display: Int) {
        val end = SystemClock.uptimeMillis() + LOGO_MOST_MS
        while (SystemClock.uptimeMillis() < end && see(display).getBoolean("hollow")) SystemClock.sleep(300)
    }

    private fun still(end: Long) {
        while (true) {
            val left = minOf(changedAt + STILL_MS, end) - SystemClock.uptimeMillis()
            if (left <= 0) return
            SystemClock.sleep(left)
        }
    }

    private fun slides(display: Int): Boolean {
        val ua = connect()
        // The old place would be read again from the cache.
        if (Build.VERSION.SDK_INT >= 34) ua.clearCache()
        val window = ua.windowsOnAllDisplays[display].orEmpty().firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION } ?: return false
        val box = Rect().also { bounds -> window.root?.getBoundsInScreen(bounds) }
        return box.left < 0 || box.top < 0 || box.right > Main.WIDTH || box.bottom > Main.HEIGHT
    }

    /** The windows apps have on the display, topmost first, each with what it shows. */
    private fun windows(display: Int): List<AccessibilityNodeInfo> {
        val ua = connect()
        // Android answers from a cache. Read stale, a tap looks lost and is repeated.
        if (Build.VERSION.SDK_INT >= 34) ua.clearCache()
        val end = SystemClock.uptimeMillis() + WINDOWS_MS
        while (true) {
            // The list arrives a moment after connecting, and a new window before what it shows.
            val apps = ua.windowsOnAllDisplays[display].orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            val roots = apps.map { it.root }
            if (apps.isNotEmpty() && null !in roots) return roots.filterNotNull()
            if (SystemClock.uptimeMillis() > end) throw Refused(if (apps.isEmpty()) "NO_APP" else "UNREADABLE")
            SystemClock.sleep(100)
        }
    }

    fun apps(display: Int): Set<String> = windows(display).mapTo(LinkedHashSet()) { it.packageName?.toString().orEmpty() }.also { watched = it }

    /** What the topmost window lists, with ids to act on, and the packages of all windows within reach of a tap. */
    fun see(display: Int): JSONObject {
        val roots = windows(display)
        val root = roots.first()
        val apps = roots.mapTo(LinkedHashSet()) { it.packageName?.toString().orEmpty() }
        watched = apps
        val found = ArrayList<Element>()
        val out = JSONArray()
        val area = Rect().also(root::getBoundsInScreen).let { it.width() * it.height() }
        var labels = 0
        var hollow = false
        val shown = Shown()
        fun visit(node: AccessibilityNodeInfo, depth: Int, list: Int, inPage: Boolean) {
            if (found.size >= MAX_ELEMENTS) return
            val label = label(node)
            if (label.isNotEmpty()) labels++
            val useful = label.isNotEmpty() || node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable || node.isCheckable
            var inside = list
            if (useful) {
                val at = found.size
                out.put(json(node, label, depth, list))
                found += Element(node, signature(node))
                if (node.isScrollable) inside = at
            }
            val listed = found.size
            // Nothing below a password field is read: a custom one could keep the characters in child nodes.
            if (!node.isPassword) shown.below(node, inPage) { child, page -> visit(child, if (useful) depth + 1 else depth, inside, page) }
            if (found.size == listed && isPage(node) && Rect().also(node::getBoundsInScreen).let { it.width() * it.height() } > area / 4) hollow = true
        }
        visit(root, 0, -1, false)
        elements = found
        return JSONObject().put("app", root.packageName?.toString().orEmpty()).put("apps", jsonArray(apps))
            .put("hollow", hollow || labels == 0).put("password", roots.any(::showsPassword)).put("elements", out)
    }

    private fun json(node: AccessibilityNodeInfo, label: String, depth: Int, list: Int): JSONObject {
        val box = Rect().also(node::getBoundsInScreen)
        val flags = ArrayList<String>()
        if (node.isClickable) flags += "clickable"
        if (node.isEditable) flags += "editable"
        if (node.isPassword) flags += "password"
        if (node.isScrollable) flags += "scrollable"
        if (node.isCheckable) flags += if (node.isChecked) "checked" else "unchecked"
        if (node.isSelected) flags += "selected"
        if (node.isFocused) flags += "focused"
        if (!node.isEnabled) flags += "disabled"
        return JSONObject().put("class", node.className?.toString()?.substringAfterLast('.') ?: "View").put("label", label).put("depth", depth)
            .put("x", box.centerX()).put("y", box.centerY()).put("area", box.width() * box.height()).put("in", list).put("flags", jsonArray(flags))
            // Whole, for the user to read before it is sent.
            .apply { if (node.isEditable && !node.isPassword) put("text", if (node.isShowingHintText) "" else node.text?.toString().orEmpty()) }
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

    /** Passwords never leave the phone, not even through descriptions. */
    private fun label(node: AccessibilityNodeInfo): String = if (node.isPassword) "" else
        listOfNotNull(node.text, node.contentDescription, node.hintText).map { it.toString().trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" | ").take(MOST_TEXT)

    private fun signature(node: AccessibilityNodeInfo) = "${node.className}|${node.viewIdResourceName}|${if (node.isEditable) "" else label(node)}"

    private fun element(id: Int): AccessibilityNodeInfo {
        val element = elements.getOrNull(id) ?: throw Refused("NO_ELEMENT")
        // Lists reuse views: the same node may show something else by now.
        if (!element.node.refresh() || signature(element.node) != element.signature) throw Refused("STALE")
        return element.node
    }

    fun click(display: Int, id: Int, long: Boolean) {
        val node = element(id)
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        val target = generateSequence(node) { it.parent }.firstOrNull { if (long) it.isLongClickable else it.isClickable }
        if (target?.performAction(action) == true) return
        val box = Rect().also(node::getBoundsInScreen)
        Input.tap(display, box.exactCenterX(), box.exactCenterY(), if (long) 700 else 50)
    }

    /** [requireSame] throws when another app than the checked ones is there. */
    fun setText(display: Int, id: Int?, text: String, submit: Boolean, requireSame: () -> Unit) {
        val field = if (id != null) element(id) else elements.firstOrNull { it.node.refresh() && it.node.isFocused && it.node.isEditable }?.node
        if (field?.isEditable != true) throw Refused("NO_FIELD")
        if (field.isPassword) throw Refused("PASSWORD")
        // An address bar takes text without being focused, but then does not go anywhere on enter.
        val pressed = !field.isFocused && (field.performAction(AccessibilityNodeInfo.ACTION_CLICK) || field.performAction(AccessibilityNodeInfo.ACTION_FOCUS))
        if (pressed) {
            settle(display)
            // The field may have opened the input page of another app, which would get the text.
            requireSame()
        }
        // Some open another field when they are pressed, and the text goes where the cursor is then.
        val cursor = if (pressed) windows(display).firstNotNullOfOrNull { it.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } else null
        val node = if (cursor?.isEditable == true) cursor else field.takeIf { it.refresh() }
        if (node?.isEditable != true) throw Refused("NO_FIELD")
        if (node.isPassword) throw Refused("PASSWORD")
        val arguments = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) throw Refused("NO_TEXT")
        if (submit && !node.performAction(AccessibilityAction.ACTION_IME_ENTER.id)) throw Refused("NO_ENTER")
    }

    /** Whether there was somewhere to go, as far as the app says. */
    fun scroll(display: Int, id: Int, up: Boolean): Boolean {
        val list = element(id)
        val known = list.actionList
        val action = (if (up) listOf(AccessibilityAction.ACTION_SCROLL_UP, AccessibilityAction.ACTION_SCROLL_BACKWARD)
        else listOf(AccessibilityAction.ACTION_SCROLL_DOWN, AccessibilityAction.ACTION_SCROLL_FORWARD)).firstOrNull { it in known }
        if (action != null) return list.performAction(action.id)
        // At its end a list offers only the way back.
        if (AccessibilityAction.ACTION_SCROLL_FORWARD in known || AccessibilityAction.ACTION_SCROLL_BACKWARD in known) return false
        val box = Rect().also(list::getBoundsInScreen)
        val low = box.top + box.height() * 0.8f
        val high = box.top + box.height() * 0.25f
        Input.swipe(display, box.exactCenterX(), if (up) high else low, box.exactCenterX(), if (up) low else high)
        return true
    }

    private companion object {
        const val MAX_ELEMENTS = 500
        /** The app that asked hides secrets before it cuts, so a key must arrive whole. */
        const val MOST_TEXT = 2_000
        const val WINDOWS_MS = 3_000L
        const val FIRST_MS = 150L
        const val LOGO_MS = 700L
        /** A game or a map never has anything to read, so this is not long. */
        const val LOGO_MOST_MS = 3_000L
        const val STILL_MS = 150L
        const val MOST_MS = 1_500L
        /** How long to wait for a change that has not begun. */
        const val LATE_MS = 700L

        fun isPage(node: AccessibilityNodeInfo) = node.className?.endsWith("WebView") == true
    }
}
