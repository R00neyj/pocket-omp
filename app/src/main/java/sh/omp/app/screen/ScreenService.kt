package sh.omp.app.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import sh.omp.app.App
import sh.omp.app.R
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.roundToInt

class ScreenException(message: String) : Exception(message)

/**
 * Reads and drives the screen for the agent, only while the user has control switched on.
 * All coordinates given to and taken from the agent are in screenshot pixels.
 */
class ScreenService : AccessibilityService() {
    private class Element(val node: AccessibilityNodeInfo, val signature: String)

    @Volatile
    private var elements = emptyList<Element>()
    private var badge: TextView? = null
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    private fun showBadge(show: Boolean) {
        if (show == (badge != null)) return
        badge?.let(windowManager::removeView)
        badge = null
        if (!show) return
        val density = resources.displayMetrics.density
        val view = TextView(this).apply {
            text = (application as App).languages.select(null).text("screen_control.badge")
            textSize = 13f
            setTextColor(getColor(R.color.badge_text))
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            background = GradientDrawable().apply { setColor(getColor(R.color.badge)); cornerRadius = 16 * density }
            setOnClickListener {
                setControl(false)
                (application as App).agent.cancelAll()
            }
        }
        windowManager.addView(view, WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (36 * density).toInt() })
        badge = view
    }

    /** The window the agent may see and touch. Its own app is off limits: that is where the user approves things. */
    private fun root(): AccessibilityNodeInfo {
        active()
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) throw ScreenException("The phone is locked.")
        // Android answers from a cache that only content events clear. Read stale, a tap looks lost and is repeated.
        if (Build.VERSION.SDK_INT >= 33) clearCache()
        val root = rootInActiveWindow?.also { if (Build.VERSION.SDK_INT < 33) it.refresh() } ?: throw ScreenException("The screen cannot be read: it shows a protected window.")
        // Split screen, pop-up and picture-in-picture put other apps within reach of a tap or a screenshot.
        val visible = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root?.packageName }
        (visible + root.packageName).forEach { requireAllowed(it.toString()) }
        target = root.packageName.toString()
        mainExecutor.execute { if (_control.value) showBadge(true) }
        return root
    }

    private fun requireAllowed(app: String) {
        if (app == this.packageName) {
            throw ScreenException("The omp app itself is on screen and cannot be read or controlled. Open the target app with app_open or press home.")
        }
        if (app in BlockedApps) {
            throw ScreenException("$app is off limits: it handles permissions, payments or secrets. Ask the user to do this step.")
        }
    }

    private fun showsPassword(node: AccessibilityNodeInfo): Boolean =
        node.isVisibleToUser && (node.isPassword || (0 until node.childCount).any { i -> node.getChild(i)?.let(::showsPassword) == true })

    fun read(): String {
        val root = root()
        val found = ArrayList<Element>()
        val out = StringBuilder("app: ${root.packageName}\n")
        val factor = scale
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (found.size >= MAX_ELEMENTS || !node.isVisibleToUser) return
            val label = label(node)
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
            for (i in 0 until node.childCount) node.getChild(i)?.let {
                if (Build.VERSION.SDK_INT < 33) it.refresh()
                visit(it, if (useful) depth + 1 else depth)
            }
        }
        visit(root, 0)
        elements = found
        return out.toString()
    }

    /** Passwords never leave the phone, not even through descriptions. */
    private fun label(node: AccessibilityNodeInfo): String {
        if (node.isPassword) return ""
        return listOfNotNull(node.text, node.contentDescription, node.hintText).map { it.toString().trim() }
            .filter { it.isNotEmpty() }.distinct().joinToString(" | ").replace(CONTROL, " ").take(160)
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
    suspend fun tapAll(ids: List<Int>): String {
        val pressed = ArrayList<String>()
        ids.forEachIndexed { done, id ->
            elements.getOrNull(id)?.let { pressed += label(it.node).ifEmpty { "element $id" } }
            try {
                press(id, null, null, long = false)
            } catch (e: ScreenException) {
                throw ScreenException("Tapped $done of ${ids.size}. ${e.message}")
            }
            delay(120)
        }
        // Naming what was pressed lets the agent notice a wrong id by itself.
        return "Tapped: ${pressed.joinToString()}\n" + after()
    }

    suspend fun tap(id: Int?, x: Int?, y: Int?, long: Boolean): String {
        press(id, x, y, long)
        return after()
    }

    private suspend fun press(id: Int?, x: Int?, y: Int?, long: Boolean) {
        root()
        if (id != null) {
            val node = element(id)
            val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
            val target = generateSequence(node) { it.parent }.firstOrNull { if (long) it.isLongClickable else it.isClickable }
            if (target?.performAction(action) != true) {
                val bounds = Rect().also(node::getBoundsInScreen)
                gesture(bounds.exactCenterX(), bounds.exactCenterY(), bounds.exactCenterX(), bounds.exactCenterY(), if (long) 700 else 60)
            }
        } else {
            if (x == null || y == null) throw ScreenException("Give an id, or x and y.")
            gesture(x / scale, y / scale, x / scale, y / scale, if (long) 700 else 60)
        }
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): String {
        root()
        gesture(x1 / scale, y1 / scale, x2 / scale, y2 / scale, 350)
        return after()
    }

    suspend fun type(id: Int?, text: String, submit: Boolean): String {
        val root = root()
        val node = if (id != null) element(id) else root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (node?.isEditable != true) throw ScreenException("Not an input field. Give the id of an editable element.")
        if (node.isPassword) throw ScreenException("This is a password field. Ask the user to fill it in.")
        val arguments = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) throw ScreenException("The field does not accept text.")
        if (submit && !node.performAction(AccessibilityAction.ACTION_IME_ENTER.id)) {
            throw ScreenException("Text entered, but the field has no enter action. Tap the button instead.")
        }
        return after()
    }

    suspend fun key(name: String): String {
        val action = KEYS[name] ?: throw ScreenException("Unknown key: $name")
        if (!performGlobalAction(action)) throw ScreenException("The system refused the key.")
        return after()
    }

    suspend fun open(packageName: String): String {
        requireAllowed(packageName)
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: throw ScreenException("No app $packageName. See app_list.")
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        delay(1200)
        return after()
    }

    private suspend fun after(): String {
        delay(700)
        return try {
            read()
        } catch (e: ScreenException) {
            "Done. ${e.message}"
        }
    }

    private suspend fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long) {
        root()
        val path = Path().apply { moveTo(x1, y1); if (x1 != x2 || y1 != y2) lineTo(x2, y2) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
        val done = suspendCancellableCoroutine { next ->
            val callback = object : GestureResultCallback() {
                override fun onCompleted(description: GestureDescription?) = next.resume(true)
                override fun onCancelled(description: GestureDescription?) = next.resume(false)
            }
            if (!dispatchGesture(gesture, callback, null)) next.resume(false)
        }
        if (!done) throw ScreenException("The system cancelled the gesture.")
    }

    suspend fun screenshot(): ByteArray {
        if (showsPassword(root())) throw ScreenException("A password field is on screen, so no screenshot was taken. Use screen_read.")
        val bitmap = suspendCancellableCoroutine<Bitmap?> { next ->
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val image = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    result.hardwareBuffer.close()
                    next.resume(image)
                }

                override fun onFailure(code: Int) = next.resume(null)
            })
        } ?: throw ScreenException("Screenshot refused; the window may be protected, or the last one was under a second ago.")
        return withContext(Dispatchers.Default) {
            val factor = scale
            val scaled = Bitmap.createScaledBitmap(bitmap, (bitmap.width * factor).roundToInt(), (bitmap.height * factor).roundToInt(), true)
            ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        }
    }

    companion object {
        private const val LONG_SIDE = 1280f
        private const val MAX_ELEMENTS = 500
        private val CONTROL = Regex("[\\p{Cc}\\p{Cf}]+")

        val KEYS = mapOf(
            "back" to GLOBAL_ACTION_BACK,
            "home" to GLOBAL_ACTION_HOME,
            "recents" to GLOBAL_ACTION_RECENTS,
        )

        @Volatile
        private var service: ScreenService? = null
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected

        /** Off at every app start. */
        private val _control = MutableStateFlow(false)
        val control: StateFlow<Boolean> = _control

        /** Main thread only. */
        fun setControl(on: Boolean) {
            val target = service ?: return
            _control.value = on
            if (!on) target.showBadge(false)
        }

        /** Nobody is being acted for: hides the badge until the next action. Main thread only. */
        fun rest() {
            service?.showBadge(false)
        }

        /** Approving brings this app to the front, where the agent can do nothing; this goes back to its work. */
        fun returnToTarget() {
            val current = service?.takeIf { _control.value } ?: return
            val intent = current.target?.let(current.packageManager::getLaunchIntentForPackage) ?: return
            current.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        fun active(): ScreenService {
            val current = service ?: throw ScreenException("Screen access is off. Ask the user to enable it in the omp app's screen tab (화면).")
            if (!_control.value) throw ScreenException("The user has not switched screen control on. Ask them to do it in the omp app's screen tab (화면).")
            return current
        }
    }
}
