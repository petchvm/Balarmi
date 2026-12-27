package com.balarmi.ui

import android.animation.ArgbEvaluator
import android.animation.TimeAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityNodeInfo.RangeInfo
import com.balarmi.R
import com.balarmi.Words
import com.balarmi.core.Engine
import com.balarmi.core.Phase
import com.balarmi.core.State
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A battery showing the level. Its right wall is also a slider: a handle rides along it, and a line
 * from the handle marks the target inside. The charge is green while the phone is plugged in, and
 * makes waves while the level is going up.
 */
class BatteryView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** Called for every percent the handle passes. */
    var onDrag: () -> Unit = {}

    /** Called once, when the handle is let go. */
    var onTarget: (Int) -> Unit = {}

    var target = Engine.DEFAULT_TARGET
        private set

    private val words = Words(context)
    private var level = 0
    private var dragging = false

    /** Where on the handle the finger landed, so that the handle doesn't jump to it. */
    private var grip = 0f

    // Whole pixels keep the straight edges sharp.
    private val thick = 2f * dp(2).roundToInt()
    private val gap = dp(4).roundToInt().toFloat()

    private val page = paint(R.color.page)
    private val shell = paint(R.color.outline)
    private val wall = paint(R.color.outline).apply {
        style = Paint.Style.STROKE
        strokeWidth = thick
    }
    private val fill = paint(R.color.outline)
    private val shine = paint(R.color.shine)

    /** Covers the corners of the charge, so that they are as round as the wall. */
    private val rim = paint(R.color.page).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * gap
    }
    private val mark = paint(R.color.accent)
    private val label = paint(R.color.accent).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val arrows = paint(R.color.page).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(5) / 2
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val tip = RectF()
    private val body = RectF()
    private val inside = RectF()
    private val ring = RectF()
    private val box = RectF()
    private val spot = RectF()
    private val arrow = Path()

    /** The surface of the charge, and a streak of light in it. */
    private var crest: Bitmap? = null
    private var streak: Bitmap? = null

    /** How high the waves are, and how long. */
    private val swell = dp(4)
    private var length = 0

    // The accent color when switched on, the green when plugged in, the waves when charging, and
    // the level. All from 0 to 1.
    private val power = Glide(400)
    private val green = Glide(600)
    private val waves = Glide(600)
    private val filled = Glide(800)
    private val glides = listOf(power, green, waves, filled)
    private val mixer = ArgbEvaluator()
    private var visible = false

    /** How far the waves are, from 0 to 1. */
    private var time = 0f

    /** Only runs while something moves. */
    private val motion = TimeAnimator().apply {
        setTimeListener { _, _, passed ->
            glides.forEach { it.step(passed) }
            time = (time + passed / WAVE_MS) % 1
            if (waves.now == 0f && glides.all { it.done }) cancel()
            tint()
            invalidate()
        }
    }

    /** The height of the number, to center it on the line. */
    private val digits = Rect()
    private var labelX = 0f

    /** There is space for "Ring at 80%", and not only for the number. */
    private var roomy = true

    init {
        isFocusable = true
        describe()
    }

    fun show(s: State, gaining: Boolean) {
        level = s.level.coerceIn(0, 100)
        if (!dragging) target = s.target
        val on = s.phase != Phase.OFF
        power.goal = if (on) 1f else 0f
        green.goal = if (on && s.plugged) 1f else 0f
        waves.goal = if (on && gaining && level < 100) 1f else 0f
        filled.goal = level / 100f
        describe()
        move()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        move()
    }

    /** Some people turn animations off. Then everything changes at once, and nothing moves. */
    private fun move() {
        if (!visible || !ValueAnimator.areAnimatorsEnabled()) {
            motion.cancel()
            glides.forEach { it.now = it.goal }
        } else if (!motion.isStarted && (waves.goal > 0 || glides.any { !it.done })) {
            motion.start()
        }
        tint()
        invalidate()
    }

    private fun tint() {
        fill.color = blend(green.now, R.color.outline, R.color.charge)
        mark.color = blend(power.now, R.color.muted, R.color.accent)
        label.color = mark.color
    }

    private fun blend(amount: Float, from: Int, to: Int) =
        mixer.evaluate(amount, context.getColor(from), context.getColor(to)) as Int

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        // The handle needs space on the right, and above the top at 100%.
        val middle = w / 2
        val top = dp(16).roundToInt()
        val bottom = h - dp(2).roundToInt()
        val half = minOf(middle - dp(24), (bottom - top) * 0.31f).roundToInt()
        body.set(
            (middle - half).toFloat(), top.toFloat(), (middle + half).toFloat(), bottom.toFloat(),
        )
        tip.set(middle - dp(26), body.top - dp(14), middle + dp(26), body.top + dp(6))
        inside.set(body)
        inside.inset(2 * gap, 2 * gap)
        ring.set(body)
        ring.inset(gap, gap)
        length = (inside.width() / 1.2f).roundToInt()
        crest = strip(3 * swell)
        streak = strip(dp(22))

        // The words may shrink a little to fit. If that isn't enough, only the number is shown.
        val size = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 18f, resources.displayMetrics,
        )
        val end = body.right - dp(HANDLE) - gap
        label.textSize = size
        roomy = true
        var fit = 2 * (end - dp(16) - middle) / label.measureText(textFor(100))
        if (fit < 0.85f) {
            roomy = false
            fit = (end - dp(16) - inside.left) / label.measureText(textFor(100))
        }
        label.textSize = size * minOf(fit, 1f)
        labelX = minOf(middle.toFloat(), end - dp(8) - label.measureText(textFor(100)) / 2)
        val number = words.percent(100)
        label.getTextBounds(number, 0, number.length, digits)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), body.top)
        canvas.drawRoundRect(tip, dp(7), dp(7), shell)
        canvas.restore()

        drawCharge(canvas)

        val y = heightOf(target)
        val upper = y - thick / 2
        val lower = y + thick / 2
        val text = textFor(target)
        val halfWidth = label.measureText(text) / 2 + dp(8)
        val halfHeight = digits.height() / 2f
        // At the very top, the words stay just below the wall.
        val center = maxOf(y, body.top + thick / 2 + gap + halfHeight)
        box.set(
            labelX - halfWidth, center - halfHeight - dp(7),
            labelX + halfWidth, center + halfHeight + dp(7),
        )

        // A gap around everything, so that it stays clear with the charge behind it.
        canvas.drawRect(inside.left, upper - gap, inside.right, lower + gap, page)
        canvas.drawRoundRect(box, dp(9), dp(9), page)
        canvas.drawRoundRect(body, dp(26), dp(26), wall)
        val handle = dp(if (dragging) HANDLE + 3 else HANDLE)
        canvas.drawCircle(body.right, y, handle + gap, page)

        // A short piece of line would look like a minus in front of the number.
        val start = startOf(upper)
        if (box.left - start > dp(16)) canvas.drawRect(start, upper, box.left, lower, mark)
        canvas.drawRect(box.right, upper, body.right, lower, mark)
        canvas.drawText(text, labelX, center - digits.exactCenterY(), label)
        canvas.drawCircle(body.right, y, handle, mark)
        drawArrow(canvas, y - dp(7), -dp(6), target < Engine.MAX_TARGET)
        drawArrow(canvas, y + dp(7), dp(6), target > Engine.MIN_TARGET)
    }

    private fun drawCharge(canvas: Canvas) {
        canvas.save()
        canvas.clipRect(inside)
        if (motion.isRunning) {
            drawWaves(canvas, inside.bottom - inside.height() * filled.now)
        } else {
            canvas.drawRect(inside.left, heightOf(level), inside.right, inside.bottom, fill)
        }
        canvas.restore()
        canvas.drawRoundRect(ring, dp(CORNER) + gap, dp(CORNER) + gap, rim)
    }

    private fun drawWaves(canvas: Canvas, surface: Float) {
        val crest = crest ?: return
        val streak = streak ?: return
        val x = inside.left - time * length
        // Lower when the battery is almost empty, so that some charge is always in sight.
        val high = minOf(swell, (inside.bottom - surface) / 2) * waves.now
        spot.set(x, surface - high, x + crest.width, surface + 4 * high)
        canvas.drawBitmap(crest, null, spot, fill)
        canvas.drawRect(inside.left, surface + high, inside.right, inside.bottom, fill)

        // Two streaks of light rise through the charge, and fade before they reach its surface.
        for (i in 0..1) {
            val far = (time + i / 2f) % 1
            val y = inside.bottom - (inside.bottom - surface) * far
            shine.alpha = (75 * waves.now * sin(far * PI)).toInt()
            canvas.drawBitmap(streak, x, y - swell, shine)
        }
    }

    /**
     * A strip with waves along both edges, one wave longer than the battery is wide. It is drawn
     * once and then only moved, which is fast and keeps its edges smooth on every phone.
     */
    private fun strip(thickness: Float): Bitmap? {
        if (length < 1) return null
        val width = inside.width().roundToInt() + length + 1
        val height = ceil(thickness + 2 * swell).toInt()
        val strip = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(strip)
        for (x in 0 until width) {
            val y = swell * (1 + sin(2 * PI.toFloat() * x / length))
            canvas.drawRect(x.toFloat(), y, x + 1f, y + thickness, fill)
        }
        return strip
    }

    /** An arrow fades when the handle can't go any further that way. */
    private fun drawArrow(canvas: Canvas, y: Float, height: Float, usable: Boolean) {
        arrow.reset()
        arrow.moveTo(body.right - dp(6), y - height / 2)
        arrow.lineTo(body.right, y + height / 2)
        arrow.lineTo(body.right + dp(6), y - height / 2)
        arrows.alpha = if (usable) 255 else 70
        canvas.drawPath(arrow, arrows)
    }

    // There is nothing to click, only to drag. Keyboards and screen readers are handled below.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                grip = e.y - heightOf(target)
                // Touches elsewhere are left alone, so that the screen can still scroll.
                if (abs(grip) > dp(28)) return false
                parent.requestDisallowInterceptTouchEvent(true)
                dragging = true
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> if (dragging) moveTo(levelAt(e.y - grip))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                invalidate()
                onTarget(target)
            }
        }
        return true
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val step = when (code) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS -> 1
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MINUS -> -1
            else -> return super.onKeyDown(code, event)
        }
        choose(target + step)
        return true
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.SeekBar"

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        @Suppress("DEPRECATION") // Its replacement needs Android 11.
        info.rangeInfo = RangeInfo.obtain(
            RangeInfo.RANGE_TYPE_INT,
            Engine.MIN_TARGET.toFloat(), Engine.MAX_TARGET.toFloat(), target.toFloat(),
        )
        if (Build.VERSION.SDK_INT >= 30) info.stateDescription = words.percent(target)
        info.addAction(AccessibilityAction.ACTION_SET_PROGRESS)
        if (target < Engine.MAX_TARGET) info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (target > Engine.MIN_TARGET) info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
        when (action) {
            AccessibilityAction.ACTION_SCROLL_FORWARD.id -> choose(target + 5)
            AccessibilityAction.ACTION_SCROLL_BACKWARD.id -> choose(target - 5)
            AccessibilityAction.ACTION_SET_PROGRESS.id -> {
                val key = AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE
                choose((args ?: return false).getFloat(key, target.toFloat()).roundToInt())
            }
            else -> return super.performAccessibilityAction(action, args)
        }
        return true
    }

    private fun choose(value: Int) {
        moveTo(value)
        onTarget(target)
    }

    private fun moveTo(value: Int) {
        val t = value.coerceIn(Engine.MIN_TARGET, Engine.MAX_TARGET)
        if (t == target) return
        target = t
        if (t % 5 == 0) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        describe()
        invalidate()
        onDrag()
    }

    private fun describe() {
        contentDescription = context.getString(R.string.ring_at, words.percent(target))
    }

    private fun textFor(target: Int): String {
        val number = words.percent(target)
        return if (roomy) context.getString(R.string.ring_at, number) else number
    }

    private fun heightOf(percent: Int) =
        (inside.bottom - inside.height() * percent / 100).roundToInt().toFloat()

    private fun levelAt(y: Float) = ((inside.bottom - y) * 100 / inside.height()).roundToInt()

    /** Where the inside begins at this height. Near the top, its rounded corner takes some space. */
    private fun startOf(y: Float): Float {
        val r = dp(CORNER)
        val up = (r - (y - inside.top)).coerceIn(0f, r)
        return inside.left + r - sqrt(r * r - up * up)
    }

    private fun paint(color: Int) = Paint(SMOOTH).apply {
        this.color = context.getColor(color)
    }

    private fun dp(n: Int) = n * resources.displayMetrics.density

    /** A value that moves to its goal, slower as it gets closer. It takes about [ms] milliseconds. */
    private class Glide(private val ms: Int) {
        var goal = 0f
        var now = 0f
        val done get() = now == goal

        fun step(passed: Long) {
            now = goal + (now - goal) * exp(-5f * passed / ms)
            if (abs(goal - now) < 0.001f) now = goal
        }
    }

    private companion object {
        /** Half the width of the handle, and the corners of the charge. */
        const val HANDLE = 20
        const val CORNER = 18

        /** How long a wave takes to move on by its own length. */
        const val WAVE_MS = 2600f

        const val SMOOTH = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
    }
}
