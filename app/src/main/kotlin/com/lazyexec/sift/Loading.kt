package com.lazyexec.sift

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.view.View

/**
 * Grey shapes standing where the content is going to be, with a soft light passing over them.
 * Nothing shows for the first moment, so quick loads do not flicker, and nothing runs once it is gone.
 */
class Loading(private val ui: Ui, private val kind: Kind, private val rows: Int = 14) : View(ui.a) {
    enum class Kind(val row: Int) { LINES(46), ROWS(66), TEXT(26) }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val move = Matrix()
    private val moving = ValueAnimator.areAnimatorsEnabled()
    private var since = 0L

    init { contentDescription = "Loading" }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); restart() }
    override fun onVisibilityChanged(v: View, how: Int) { super.onVisibilityChanged(v, how); if (how == VISIBLE && v === this) restart() }
    private fun restart() { since = SystemClock.uptimeMillis(); invalidate() }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else ui.dp(kind.row * rows + 10))

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val base = ui.tint(ui.dim, if (ui.dark) 0x30 else 0x24); val light = ui.tint(ui.dim, if (ui.dark) 0x58 else 0x48)
        paint.shader = LinearGradient(0f, 0f, w * .6f, 0f, intArrayOf(base, light, base), null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val t = SystemClock.uptimeMillis() - since
        if (t < 120) { postInvalidateDelayed(120 - t); return }
        if (moving) { move.setTranslate(width * (-.6f + 1.6f * (t % 1400) / 1400f), 0f); paint.shader.setLocalMatrix(move) }
        val fade = ((t - 120) / 200f).coerceAtMost(1f)
        for (i in 0 until rows) {
            val y = kind.row * i + 6
            if (ui.dp(y) > height) break
            // Lower rows are fainter: there may be fewer things than shapes.
            paint.alpha = (255 * fade * (1f - i / rows.toFloat() * .8f)).toInt()
            val a = WIDTHS[i % WIDTHS.size]; val b = WIDTHS[(i * 3 + 2) % WIDTHS.size]
            when (kind) {
                Kind.LINES -> { bar(c, 22, y + 2, .22f + a * .2f, 7); bar(c, 22, y + 17, .4f + b * .5f, 10) }
                Kind.ROWS -> { box(c, 16, y + 8, 38, 38, 10); bar(c, 68, y + 11, .2f + a * .3f, 12); bar(c, 68, y + 31, .3f + b * .35f, 9) }
                Kind.TEXT -> bar(c, 24, y, if (i == rows - 1) .4f else .7f + a * .16f, 11)
            }
        }
        if (moving) postInvalidateOnAnimation()
    }

    private fun bar(c: Canvas, x: Int, y: Int, part: Float, h: Int) { val l = ui.dp(x).toFloat(); c.drawRoundRect(l, ui.dp(y).toFloat(), l + (width - 2 * ui.dp(22)) * part, ui.dp(y + h).toFloat(), ui.dp(h / 2f).toFloat(), ui.dp(h / 2f).toFloat(), paint) }
    private fun box(c: Canvas, x: Int, y: Int, w: Int, h: Int, r: Int) = c.drawRoundRect(ui.dp(x).toFloat(), ui.dp(y).toFloat(), ui.dp(x + w).toFloat(), ui.dp(y + h).toFloat(), ui.dp(r).toFloat(), ui.dp(r).toFloat(), paint)

    private companion object { val WIDTHS = floatArrayOf(.9f, .5f, .75f, .3f, 1f, .6f, .4f) }
}

/** Content that takes the place of a [Loading] rises in softly. */
fun View.appear(wait: Long = 0) {
    alpha = 0f; translationY = 8 * resources.displayMetrics.density
    animate().alpha(1f).translationY(0f).setStartDelay(wait).setDuration(240).setInterpolator(EASE).withEndAction { animate().startDelay = 0 }.start()
}

/** Gives in a little under the finger. Works beside any click listener. */
fun View.dip(to: Float = .96f) {
    fun scale(v: Float, ms: Long) = android.animation.ObjectAnimator.ofPropertyValuesHolder(null as Any?, android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, v), android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, v)).apply { duration = ms; interpolator = EASE }
    stateListAnimator = android.animation.StateListAnimator().apply { addState(intArrayOf(android.R.attr.state_pressed), scale(to, 110)); addState(intArrayOf(), scale(1f, 260)) }
}

fun View.tick() { performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }

/** One icon shrinks away, the next one springs out. */
fun android.widget.ImageView.swap(res: Int, color: Int) {
    animate().scaleX(.4f).scaleY(.4f).alpha(0f).setDuration(90).withEndAction {
        setImageResource(res); imageTintList = android.content.res.ColorStateList.valueOf(color)
        animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240).setInterpolator(android.view.animation.OvershootInterpolator(2.5f)).withEndAction(null).start()
    }.start()
}
