package sh.omp.app.screen

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.LinearLayout
import android.widget.TextView
import sh.omp.app.R
import sh.omp.app.ui.Planet
import sh.omp.app.ui.PlanetState
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The card over other apps while the agent works there: what it does, and the way to stop it.
 * Follows docs/design/screens/screen-control.md. Main thread only.
 */
class ControlWindow(private val service: AccessibilityService, private val onTouchOutside: () -> Unit) {
    class Action(val label: String, val primary: Boolean = false, val run: () -> Unit)

    private val windows = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private val metrics get() = windows.maximumWindowMetrics.bounds
    private var card: Card? = null
    private var ring: Ring? = null
    private var atBottom = false
    /** Where the user dragged the card, from the edge it sits at. */
    private var offset = dp(48)

    val shown get() = card != null

    private val placement get() = LayoutParams(
        minOf(metrics.width() - dp(24), dp(480)), LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = (if (atBottom) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
        y = offset
    }

    fun show(title: String, detail: String, state: PlanetState, actions: List<Action>) {
        val current = card ?: Card().also {
            windows.addView(it, placement)
            card = it
        }
        current.update(title, detail, state, actions)
    }

    fun hide() {
        card?.let(windows::removeView)
        card = null
        unmark()
    }

    /** For screenshots: what the agent sees is the app, not this card. */
    fun setVisible(visible: Boolean) {
        card?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        if (!visible) unmark()
    }

    /** Frames what is about to be pressed, and gives way if the card is on top of it. */
    fun mark(target: Rect) {
        val current = card
        if (current != null && current.height > 0) {
            val at = IntArray(2).also(current::getLocationOnScreen)
            if (Rect.intersects(target, Rect(at[0], at[1], at[0] + current.width, at[1] + current.height))) {
                atBottom = !atBottom
                offset = dp(48)
                windows.updateViewLayout(current, placement)
            }
        }
        unmark()
        val view = Ring()
        val gap = dp(4)
        windows.addView(view, LayoutParams(
            target.width() + 2 * gap, target.height() + 2 * gap, target.left - gap, target.top - gap, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        })
        ring = view
    }

    fun unmark() {
        ring?.let(windows::removeView)
        ring = null
    }

    private fun dp(value: Int) = (value * density).roundToInt()
    private fun color(id: Int) = service.getColor(id)
    private fun rounded(fill: Int, radius: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(radius).toFloat() }

    private fun label(size: Float, tint: Int, weight: Int, lines: Int) = TextView(service).apply {
        textSize = size
        setTextColor(color(tint))
        typeface = service.resources.getFont(R.font.pretendard)
        fontVariationSettings = "'wght' $weight"
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }

    private inner class Ring : View(service) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(3).toFloat()
            color = color(R.color.control_mark)
        }
        private val box = RectF()

        override fun onDraw(canvas: Canvas) {
            val inset = paint.strokeWidth / 2
            box.set(inset, inset, width - inset, height - inset)
            val radius = minOf(dp(12).toFloat(), height / 2f)
            canvas.drawRoundRect(box, radius, radius, paint)
        }
    }

    @SuppressLint("ViewConstructor")
    private inner class Card : LinearLayout(service) {
        private val planet = PlanetView()
        private val title = label(15f, R.color.control_ink, 600, 2)
        private val detail = label(13f, R.color.control_ink2, 400, 2)
        private val buttons = LinearLayout(service).apply { gravity = Gravity.END }
        private var labels = emptyList<String>()
        private var actions = emptyList<Action>()
        private val slop = ViewConfiguration.get(service).scaledTouchSlop
        private var downY = 0f
        private var from = 0
        private var dragging = false

        init {
            orientation = VERTICAL
            background = rounded(color(R.color.control_card), 16)
            elevation = dp(8).toFloat()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            val words = LinearLayout(service).apply {
                orientation = VERTICAL
                addView(title)
                addView(detail, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
            }
            val top = LinearLayout(service).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(planet, LayoutParams(dp(28), dp(28)))
                addView(words, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            }
            addView(top)
            // One button sits beside the text, unless large text needs the whole width; two get their own row.
            addView(buttons, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        }

        private fun place(single: Boolean) {
            val top = getChildAt(0) as LinearLayout
            val beside = single && resources.configuration.fontScale <= 1.3f
            if (beside == (buttons.parent === top)) return
            (buttons.parent as LinearLayout).removeView(buttons)
            if (beside) top.addView(buttons, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
            else addView(buttons, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        }

        fun update(title: String, detail: String, state: PlanetState, actions: List<Action>) {
            if (this.title.text != title) this.title.text = title
            if (this.detail.text != detail) this.detail.text = detail
            planet.show(state)
            this.actions = actions
            if (labels == actions.map { it.label }) return
            // Rebuilt only when they change, so a press under way is not lost.
            labels = actions.map { it.label }
            place(actions.size == 1)
            buttons.removeAllViews()
            actions.forEachIndexed { i, action ->
                val button = label(15f, if (action.primary) R.color.control_card else R.color.control_ink, 600, 2).apply {
                    text = action.label
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                    background = rounded(color(if (action.primary) R.color.control_ink else R.color.control_raise), 12)
                    isClickable = true
                    setOnClickListener { this@Card.actions.getOrNull(i)?.run?.invoke() }
                }
                val width = if (actions.size == 1) LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT) else LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                buttons.addView(button, width.apply { if (i > 0) marginStart = dp(8) })
            }
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) begin(event)
            return event.actionMasked == MotionEvent.ACTION_MOVE && abs(event.rawY - downY) > slop
        }

        private fun begin(event: MotionEvent) {
            downY = event.rawY
            from = offset
            dragging = false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> onTouchOutside()
                MotionEvent.ACTION_DOWN -> begin(event)
                MotionEvent.ACTION_MOVE -> {
                    dragging = dragging || abs(event.rawY - downY) > slop
                    if (dragging) {
                        val moved = (event.rawY - downY).roundToInt()
                        offset = (from + if (atBottom) -moved else moved).coerceIn(dp(24), (metrics.height() - height - dp(24)).coerceAtLeast(dp(24)))
                        windows.updateViewLayout(this, placement)
                    }
                }
            }
            return true
        }
    }

    private inner class PlanetView : View(service) {
        private val planet = Planet(hero = false)
        private val pixels = IntArray(planet.rows * planet.rows)
        private val bitmap = Bitmap.createBitmap(planet.rows, planet.rows, Bitmap.Config.ARGB_8888)
        private val box = Rect()
        private val light = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        private val animate = android.animation.ValueAnimator.areAnimatorsEnabled()
        private val tick = object : Runnable {
            override fun run() {
                planet.step(.125)
                invalidate()
                postDelayed(this, 125)
            }
        }

        fun show(state: PlanetState) {
            planet.show(state, animate)
            invalidate()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animate) post(tick)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(tick)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            planet.render(pixels, planet.rows, light)
            bitmap.setPixels(pixels, 0, planet.rows, 0, 0, planet.rows, planet.rows)
            box.set(0, 0, width, height)
            canvas.drawBitmap(bitmap, null, box, null)
        }
    }
}
