package com.lazyexec.sift.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Floating bar of frosted glass. The pill springs from tab to tab and the icons fill up as it arrives. */
class TabBar(
    private val ui: Ui,
    private val behind: View,
    private val items: List<Triple<Int, Int, String>>,
    private val pick: (Int) -> Unit,
) : FrameLayout(ui.a) {
    private class Cell(val box: View, val line: ImageView, val full: ImageView, val name: TextView)

    private val glass = if (Build.VERSION.SDK_INT >= 31) Glass() else null
    private val cells: List<Cell>
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (ui.dark) 0x2EFFFFFF else 0x14000000 }
    private val rim =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ui.dp(1).toFloat()
            color = if (ui.dark) 0x1FFFFFFF else 0x12000000
        }
    private val chosen = if (ui.dark) blend(ui.accent, Color.WHITE, .38f) else ui.accent
    private val spring = OvershootInterpolator(1.1f)
    private var at = 0f
    private var swell = 0f
    private var moving: ValueAnimator? = null

    init {
        clipToOutline = true
        outlineProvider =
            object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) {
                    o.setRoundRect(0, 0, v.width, v.height, v.height / 2f)
                    o.alpha = 0f
                }
            }
        if (glass != null) addView(glass, LayoutParams(-1, -1)) else setBackgroundColor(ui.card)
        val row = ui.line()
        cells = items.mapIndexed { i, (line, full, name) ->
            val a = ui.icon(line, ui.text, 23)
            val b = ui.icon(full, chosen, 23)
            val t =
                ui.label(name, 10.5, ui.text).apply {
                    gravity = Gravity.CENTER
                    oneLine()
                    setPadding(ui.dp(4), ui.dp(2), ui.dp(4), 0)
                }
            val box =
                ui.column().apply {
                    gravity = Gravity.CENTER
                    contentDescription = name
                    addView(
                        FrameLayout(ui.a).apply {
                            addView(a, LayoutParams(ui.dp(23), ui.dp(23)))
                            addView(b, LayoutParams(ui.dp(23), ui.dp(23)))
                        },
                        LinearLayout.LayoutParams(-2, -2),
                    )
                    addView(t, LinearLayout.LayoutParams(-1, -2))
                    setOnClickListener {
                        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        pick(i)
                    }
                }
            row.addView(box, LinearLayout.LayoutParams(0, -1, 1f))
            Cell(box, a, b, t)
        }
        addView(row, LayoutParams(-1, -1))
        setWillNotDraw(false)
        paint()
    }

    fun select(i: Int, animate: Boolean) {
        moving?.cancel()
        cells.forEachIndexed { k, c ->
            c.box.isSelected = k == i
            c.name.typeface = if (k == i) MEDIUM else android.graphics.Typeface.DEFAULT
        }
        if (!animate || width == 0 || !ValueAnimator.areAnimatorsEnabled()) {
            at = i.toFloat()
            swell = 0f
            paint()
            return
        }
        val from = at
        moving =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 520
                interpolator = null
                addUpdateListener {
                    val t = it.animatedFraction
                    at = from + (i - from) * spring.getInterpolation(t)
                    swell = Math.sin(Math.PI * minOf(1f, t * 1.2f)).toFloat()
                    paint()
                }
                start()
            }
    }

    /** The page behind has moved or changed. */
    fun refresh() {
        if (glass != null && isShown) glass.invalidate()
    }

    private fun paint() {
        cells.forEachIndexed { i, c ->
            val on = (1f - Math.abs(at - i)).coerceIn(0f, 1f)
            c.line.alpha = 1f - on
            c.full.alpha = on
            c.name.setTextColor(blend(ui.text, chosen, on))
        }
        invalidate()
    }

    override fun drawChild(c: Canvas, child: View, time: Long): Boolean {
        val more = super.drawChild(c, child, time)
        // Over the glass and under the icons.
        if (child === glass) drawPill(c)
        return more
    }

    override fun onDraw(c: Canvas) {
        if (glass == null) drawPill(c)
    }

    private fun drawPill(c: Canvas) {
        val slot = width / items.size.toFloat()
        val gap = ui.dp(5)
        val x = slot * (at + .5f)
        val w = (slot - 2 * gap) * (1 + .16f * swell) / 2
        val h = (height - 2 * gap) * (1 + .05f * swell) / 2
        val y = height / 2f
        c.drawRoundRect(x - w, y - h, x + w, y + h, h, h, pill)
        c.drawRoundRect(x - w, y - h, x + w, y + h, h, h, rim)
        val half = rim.strokeWidth / 2
        c.drawRoundRect(half, half, width - half, height - half, y, y, rim)
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> animate().scaleX(.97f).scaleY(.97f).setDuration(110).start()
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL ->
                animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(OvershootInterpolator(2f)).start()
        }
        return super.dispatchTouchEvent(e)
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val mix = { x: Int, y: Int -> (x + (y - x) * t).toInt() }
        return Color.rgb(
            mix(Color.red(a), Color.red(b)),
            mix(Color.green(a), Color.green(b)),
            mix(Color.blue(a), Color.blue(b)),
        )
    }

    /** What lies behind the bar, blurred. */
    @androidx.annotation.RequiresApi(31)
    private inner class Glass : View(ui.a) {
        init {
            val r = ui.dp(22).toFloat()
            setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(ui.bg)
            c.save()
            c.translate(-this@TabBar.left.toFloat(), -this@TabBar.top.toFloat())
            behind.draw(c)
            c.restore()
            c.drawColor(ui.tint(ui.card, if (ui.dark) 0xC0 else 0xB8))
        }
    }
}
