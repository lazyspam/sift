package com.lazyexec.sift.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/** [over]: lies on a picture, so it brings its own contrast. */
class Toggle(private val ui: Ui, var on: Boolean, private val over: Boolean = false) : View(ui.a) {
    private var pos = if (on) 1f else 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun flip() {
        on = !on
        ValueAnimator.ofFloat(pos, if (on) 1f else 0f).apply {
            duration = 220
            interpolator = EASE
            addUpdateListener {
                pos = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val w = width.toFloat()
        val inset = ui.dp(4)
        p.color = if (over) 0x59FFFFFF else ui.tint(ui.dim, 0x55)
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
        p.color = if (over) Color.WHITE else ui.accent
        p.alpha = (255 * pos).toInt()
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
        p.color =
            if (over) Color.WHITE else android.animation.ArgbEvaluator().evaluate(pos, Color.WHITE, ui.onAccent) as Int
        val r = h / 2 - inset
        val x = h / 2 + (w - h) * pos
        c.drawCircle(x, h / 2, r, p)
        if (over) {
            p.color = 0xFF14161A.toInt()
            p.alpha = (255 * pos).toInt()
            c.drawCircle(x, h / 2, r, p)
            p.color = Color.WHITE
            p.alpha = (255 * pos).toInt()
            p.strokeWidth = ui.dp(2).toFloat()
            p.strokeCap = Paint.Cap.ROUND
            c.drawLine(x - r * .4f, h / 2 + r * .02f, x - r * .1f, h / 2 + r * .32f, p)
            c.drawLine(x - r * .1f, h / 2 + r * .32f, x + r * .42f, h / 2 - r * .28f, p)
        }
    }
}
