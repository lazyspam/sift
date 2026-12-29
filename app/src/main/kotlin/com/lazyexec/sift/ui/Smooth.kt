package com.lazyexec.sift.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A filled box whose edges bend into the corners little by little, instead of a quarter circle stuck to a straight
 * line.
 */
class Smooth(
    color: Int,
    private var tl: Float,
    private var tr: Float = tl,
    private var br: Float = tl,
    private var bl: Float = tl,
) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    val path = Path()
    private val box = RectF()

    fun corners(tl: Float, tr: Float, br: Float, bl: Float) = apply {
        this.tl = tl
        this.tr = tr
        this.br = br
        this.bl = bl
        shape()
    }

    override fun onBoundsChange(b: Rect) = shape()

    private fun shape() {
        box.set(bounds)
        path.rewind()
        val w = box.width()
        val h = box.height()
        if (w <= 0 || h <= 0) return
        val most = minOf(w, h) / 2
        path.moveTo(box.left + w / 2, box.top)
        corner(box.right, box.top, 0, tr, most)
        corner(box.right, box.bottom, 1, br, most)
        corner(box.left, box.bottom, 2, bl, most)
        corner(box.left, box.top, 3, tl, most)
        path.close()
        invalidateSelf()
    }

    /** One corner at ([x], [y]), going clockwise; [turn] quarter turns from the top right one. */
    private fun corner(x: Float, y: Float, turn: Int, radius: Float, most: Float) {
        val r = minOf(radius, most)
        if (r <= 0) {
            path.lineTo(x, y)
            return
        }
        // Less room than wanted: less smoothing, down to a plain circle for pills.
        val soft = minOf(SOFT, most / r - 1)
        val reach = (1 + soft) * r
        val arc = 90 * (1 - soft)
        val rad = PI / 180
        val side = (sin(arc / 2 * rad) * r * sqrt(2.0)).toFloat()
        val far = r * tan((90 - arc) / 4 * rad)
        val c = (far * cos(45 * soft * rad)).toFloat()
        val d = (far * sin(45 * soft * rad)).toFloat()
        val b = (reach - side - c - d) / 3
        val a = 2 * b
        // u runs along the first edge towards the corner, v away from it.
        fun px(u: Float, v: Float) =
            when (turn) {
                0 -> x + u
                1 -> x - v
                2 -> x - u
                else -> x + v
            }
        fun py(u: Float, v: Float) =
            when (turn) {
                0 -> y + v
                1 -> y + u
                2 -> y - v
                else -> y - u
            }
        fun curve(u1: Float, v1: Float, u2: Float, v2: Float, u3: Float, v3: Float) =
            path.cubicTo(px(u1, v1), py(u1, v1), px(u2, v2), py(u2, v2), px(u3, v3), py(u3, v3))
        path.lineTo(px(-reach, 0f), py(-reach, 0f))
        curve(-reach + a, 0f, -reach + a + b, 0f, -reach + a + b + c, d)
        val mx = px(-r, r)
        val my = py(-r, r)
        path.arcTo(mx - r, my - r, mx + r, my + r, -90f + 90 * turn + 45 * soft, arc, false)
        curve(0f, reach - a - b, 0f, reach - a, 0f, reach)
    }

    override fun draw(c: Canvas) = c.drawPath(path, p)

    override fun setAlpha(a: Int) {
        p.alpha = a
        invalidateSelf()
    }

    override fun setColorFilter(f: ColorFilter?) {
        p.colorFilter = f
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

    override fun getOutline(o: Outline) {
        // Clipping to a free shape works since Android 13; before that the plain one is close enough.
        if (Build.VERSION.SDK_INT >= 33) o.setPath(path)
        else o.setRoundRect(bounds, minOf(tl, minOf(bounds.width(), bounds.height()) / 2f))
        o.alpha = 0f
    }

    private companion object {
        const val SOFT = .6f
    }
}
