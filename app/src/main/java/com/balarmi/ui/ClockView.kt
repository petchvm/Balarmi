package com.balarmi.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.balarmi.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * The battery from the app icon, shaking like an alarm clock. It tilts, but its charge stays level.
 * It fills the space that is left over, and draws nothing if there is too little.
 */
class ClockView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val clock = context.getDrawable(R.drawable.clock)!!
    private val disc = paint(R.color.ic_launcher_background)
    private val charge = paint(R.color.clock_charge)
    private val wave = paint(R.color.page).apply { style = Paint.Style.STROKE }
    private val inside = RectF()

    private val beat = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = SHAKE_MS + PAUSE_MS
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        // Some people turn animations off. Then it stands still, tilted like the icon.
        if (isVisible && ValueAnimator.areAnimatorsEnabled()) beat.start() else beat.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        // The waves reach half as far again as the disc.
        val radius = minOf(width / 3f, height / 3f, dp(110))
        if (radius < dp(28)) return
        val time = if (beat.isRunning) beat.animatedFraction else STILL
        canvas.translate(width / 2f, height / 2f)

        wave.strokeWidth = radius / 24
        for (i in 0..1) {
            val far = (time + i / 2f) % 1
            wave.alpha = (90 * (1 - far)).toInt()
            canvas.drawCircle(0f, 0f, radius * (1 + far / 2), wave)
        }
        canvas.drawCircle(0f, 0f, radius, disc)

        // The numbers below are on the grid of the launcher icon, counted from its middle.
        val unit = radius / 36
        val tilt = tiltAt(time)
        val surface = -5.55f * cos(tilt * PI.toFloat() / 180) * unit
        canvas.save()
        canvas.clipRect(-radius, surface, radius, radius)
        canvas.rotate(tilt)
        inside.set(-10.70f * unit, -11.33f * unit, 10.82f * unit, 17.59f * unit)
        canvas.drawRoundRect(inside, 3.44f * unit, 3.44f * unit, charge)
        canvas.restore()

        // Android would blur it if the canvas were scaled instead.
        val half = (54 * unit).roundToInt()
        clock.setBounds(-half, -half, half, half)
        canvas.rotate(tilt)
        clock.draw(canvas)
    }

    /** Swings a few times and ends where it began, then waits for the next beat. */
    private fun tiltAt(time: Float): Float {
        val shake = time * (SHAKE_MS + PAUSE_MS) / SHAKE_MS
        return if (shake < 1) TILT * cos(shake * SWINGS * 2 * PI.toFloat()) else TILT
    }

    private fun paint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = context.getColor(color)
    }

    private fun dp(n: Int) = n * resources.displayMetrics.density

    private companion object {
        /** As long as the vibration and the pause after it. */
        const val SHAKE_MS = 800L
        const val PAUSE_MS = 500L
        const val SWINGS = 4
        const val TILT = 12f

        /** A moment in the pause, with both waves in sight. */
        const val STILL = 0.7f
    }
}
