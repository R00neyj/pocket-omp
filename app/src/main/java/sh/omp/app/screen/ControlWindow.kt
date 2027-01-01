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
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import sh.omp.app.R
import sh.omp.app.ui.Planet
import sh.omp.app.ui.PlanetState
import sh.omp.app.ui.Tap
import sh.omp.app.ui.feel
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The card over other apps while the agent works there: what it does, and the way to stop it.
 * A frame around the whole screen shows with it.
 * Follows docs/design/screens/screen-control.md. Main thread only.
 */
class ControlWindow(private val service: AccessibilityService, private val onTouchOutside: () -> Unit) {
    /**
     * [allows] marks the actions that say yes to a command, which must have been read to its end. [original] is the
     * English beside a word from a language pack.
     */
    class Action(val label: String, val primary: Boolean = false, val allows: Boolean = primary, val original: String? = null, val run: () -> Unit)

    private val windows = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private val metrics get() = windows.maximumWindowMetrics.bounds
    private var card: Card? = null
    private var ring: Ring? = null
    private var frame: Frame? = null
    private var atBottom = false
    /** The card is folded into a pill, only as wide as its words. */
    private var folded = false
    /** Where the user dragged the card, from the edge it sits at. */
    private var offset = dp(48)

    val shown get() = card != null

    private val placement get() = LayoutParams(
        if (folded) LayoutParams.WRAP_CONTENT else minOf(metrics.width() - dp(24), dp(480)), LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = (if (atBottom) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
        y = offset
    }

    /**
     * With a [command] in view, an action that allows it first scrolls to its end. With [unfold], [title] and [detail]
     * already say what it does, and it is shown when that word is pressed. [original] is the English of a question whose
     * words come from a language pack.
     */
    fun show(title: String, detail: String, state: PlanetState, actions: List<Action>, command: String? = null, unfold: String? = null, reads: Boolean = false, original: String? = null) {
        // The frame is added first, so that it lies under the card.
        if (frame == null) removeCard()
        val around = frame ?: Frame().also {
            windows.addView(it, LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            })
            frame = it
        }
        around.tint(if (state == PlanetState.Run) R.color.control_run else R.color.control_mark)
        card(folded = false).update(title, detail, state, actions, command, unfold, reads, original)
    }

    /** A step left to the user. No frame: the screen is theirs. [body] is read, not run. */
    fun handOver(title: String, note: String, body: CharSequence, actions: List<Action>) {
        removeFrame()
        card(folded = false).update(title, note, PlanetState.Wait, actions, body, unfold = null, reads = true)
    }

    /** The same folded away; [open] brings it back. */
    fun pill(label: String, open: () -> Unit) {
        removeFrame()
        card(folded = true).run {
            update(label, "", PlanetState.Wait, emptyList(), command = null, unfold = null)
            setOnClickListener { open() }
        }
    }

    /** The next card shows at the top, so that a button at the bottom of the app stays free. */
    fun toTop() {
        hide()
        atBottom = false
        offset = dp(48)
    }

    fun hide() {
        removeCard()
        removeFrame()
        unmark()
    }

    private fun card(folded: Boolean): Card {
        val changed = this.folded != folded
        this.folded = folded
        val current = card ?: return Card().also {
            windows.addView(it, placement)
            card = it
        }
        if (changed) windows.updateViewLayout(current, placement)
        current.setOnClickListener(null)
        return current
    }

    private fun removeCard() {
        card?.let(windows::removeView)
        card = null
    }

    private fun removeFrame() {
        frame?.let(windows::removeView)
        frame = null
    }

    /** While another app is in front, the card is the only view to vibrate through. */
    fun vibrate(tap: Tap) { card?.feel(tap) }

    /** For screenshots: what the agent sees is the app, not this card. */
    fun setVisible(visible: Boolean) {
        card?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        frame?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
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

    /** Along the edge of the screen, following its round corners. It stands still: moving, it would redraw the whole screen. */
    private inner class Frame : View(service) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val box = RectF()

        fun tint(id: Int) {
            val next = color(id)
            if (paint.color == next) return
            paint.color = next
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val corner = if (Build.VERSION.SDK_INT < 31) 0 else rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
            val solid = dp(4)
            val glow = dp(12)
            ring(canvas, corner, 0, solid)
            // A pixel at a time, so that no steps show as it fades inwards.
            for (step in 0 until glow) {
                val left = 1f - step.toFloat() / glow
                paint.alpha = (110 * left * left).roundToInt()
                ring(canvas, corner, solid + step, 1)
            }
            paint.alpha = 255
        }

        private fun ring(canvas: Canvas, corner: Int, from: Int, thick: Int) {
            val inset = from + thick / 2f
            box.set(inset, inset, width - inset, height - inset)
            val radius = (corner - inset).coerceAtLeast(0f)
            paint.strokeWidth = thick.toFloat()
            canvas.drawRoundRect(box, radius, radius, paint)
        }
    }

    @SuppressLint("ViewConstructor")
    private inner class Card : LinearLayout(service) {
        private val planet = PlanetView()
        private val title = label(15f, R.color.control_ink, 600, 2)
        private val detail = label(13f, R.color.control_ink2, 400, 4)
        private val original = label(12f, R.color.control_ink2, 400, 8)
        private val unfold = label(13f, R.color.control_ink2, 600, 1).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            visibility = GONE
            isClickable = true
            setOnClickListener {
                feel(Tap.Press)
                visibility = GONE
                scroller.visibility = VISIBLE
            }
        }
        private val command = TextView(service).apply {
            textSize = 13f
            setTextColor(color(R.color.control_ink))
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        /** What is shown is words to read, such as a hand-over, not a command. */
        private var reads = false
        private val scroller = object : ScrollView(service) {
            override fun onMeasure(width: Int, height: Int) =
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(if (reads) metrics.height() / 3 else dp(200), MeasureSpec.AT_MOST))
        }.apply {
            background = rounded(color(R.color.control_raise), 8)
            isVerticalFadingEdgeEnabled = true
            visibility = GONE
            addView(command)
        }
        /** The finger is on the command, so moving it scrolls there instead of dragging the card. */
        private var scrolling = false
        private val buttons = LinearLayout(service).apply { gravity = Gravity.END }
        /** What the buttons drawn now look like. */
        private var drawn = emptyList<Triple<String, String?, Boolean>>()
        private var actions = emptyList<Action>()
        private val slop = ViewConfiguration.get(service).scaledTouchSlop
        private var downY = 0f
        private var from = 0
        private var dragging = false
        private val words = LinearLayout(service).apply { orientation = VERTICAL }

        init {
            orientation = VERTICAL
            background = rounded(color(R.color.control_card), 16)
            elevation = dp(8).toFloat()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            words.apply {
                addView(title)
                addView(detail, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
                addView(original, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
                addView(unfold, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            }
            val top = LinearLayout(service).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(planet, LayoutParams(dp(28), dp(28)))
                addView(words, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            }
            addView(top)
            addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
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

        private fun press(action: Action) {
            if (action.allows && scroller.visibility == VISIBLE && scroller.canScrollVertically(1)) {
                feel(Tap.Press)
                scroller.smoothScrollBy(0, scroller.height * 3 / 4)
            } else {
                feel(if (action.allows) Tap.Allow else Tap.Stop)
                action.run.invoke()
            }
        }

        fun update(title: String, detail: String, state: PlanetState, actions: List<Action>, command: CharSequence?, unfold: String?, reads: Boolean = false, original: String? = null) {
            this.reads = reads
            this.command.typeface = if (reads) this.title.typeface else Typeface.MONOSPACE
            words.layoutParams = (words.layoutParams as LayoutParams).apply {
                width = if (folded) LayoutParams.WRAP_CONTENT else 0
                weight = if (folded) 0f else 1f
            }
            if (this.title.text != title) this.title.text = title
            if (this.detail.text != detail) this.detail.text = detail
            this.detail.visibility = if (detail.isEmpty()) GONE else VISIBLE
            this.original.text = original.orEmpty()
            this.original.visibility = if (original == null) GONE else VISIBLE
            // One already unfolded stays so while the same command is shown again.
            val same = this.command.text.toString() == command?.toString().orEmpty()
            if (command == null || unfold == null || !same) {
                scroller.visibility = if (command == null || unfold != null) GONE else VISIBLE
                this.unfold.text = unfold.orEmpty()
                this.unfold.visibility = if (command == null || unfold == null) GONE else VISIBLE
            }
            if (!same) {
                this.command.text = command ?: ""
                scroller.scrollTo(0, 0)
            }
            planet.show(state)
            buttons.visibility = if (actions.isEmpty()) GONE else VISIBLE
            this.actions = actions
            val looks = actions.map { Triple(it.label, it.original, it.primary) }
            if (drawn == looks) return
            // Rebuilt only when they change, so a press under way is not lost.
            drawn = looks
            place(actions.size == 1)
            buttons.removeAllViews()
            actions.forEachIndexed { i, action ->
                val ink = if (action.primary) R.color.control_card else R.color.control_ink
                val button = LinearLayout(service).apply {
                    orientation = VERTICAL
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    addView(label(15f, ink, 600, 2).apply { text = action.label; gravity = Gravity.CENTER })
                    // Apart, so that no long word can push the English out of sight.
                    action.original?.let { addView(label(12f, ink, 400, 2).apply { text = it; gravity = Gravity.CENTER }) }
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                    background = rounded(color(if (action.primary) R.color.control_ink else R.color.control_raise), 12)
                    isClickable = true
                    setOnClickListener { this@Card.actions.getOrNull(i)?.let(::press) }
                }
                val width = if (actions.size == 1) LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT) else LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                buttons.addView(button, width.apply { if (i > 0) marginStart = dp(8) })
            }
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) begin(event)
            return event.actionMasked == MotionEvent.ACTION_MOVE && !scrolling && abs(event.rawY - downY) > slop
        }

        private fun begin(event: MotionEvent) {
            downY = event.rawY
            from = offset
            dragging = false
            scrolling = scroller.visibility == VISIBLE && event.y >= scroller.top && event.y < scroller.bottom
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> onTouchOutside()
                MotionEvent.ACTION_DOWN -> begin(event)
                MotionEvent.ACTION_UP -> if (!dragging && hasOnClickListeners()) performClick()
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
