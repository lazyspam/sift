package com.lazyexec.sift.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.lazyexec.sift.R
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.str
import com.lazyexec.sift.core.texts

/** A small column chart: one bar a day, the last one is today. */
class Bars(private val ui: Ui, private val values: List<Int>, private val names: List<String>, private val color: Int) :
    View(ui.a) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize =
                android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_SP,
                    10.5f,
                    resources.displayMetrics,
                )
        }

    init {
        contentDescription =
            names
                .zip(values)
                .filter { it.second > 0 }
                .joinToString { "${it.first} ${num(it.second)}" }
                .ifEmpty { str(R.string.bars_none) }
    }

    override fun onDraw(c: Canvas) {
        val slot = width / values.size.toFloat()
        val w = minOf(slot * .62f, ui.dp(26).toFloat())
        val top = ui.dp(16).toFloat()
        val bottom = height - ui.dp(17).toFloat()
        val most = maxOf(1, values.maxOrNull() ?: 1)
        val r = ui.dp(4).toFloat()
        values.forEachIndexed { i, v ->
            val x = slot * (i + .5f)
            val h = if (v == 0) ui.dp(3).toFloat() else maxOf(ui.dp(6).toFloat(), (bottom - top) * v / most)
            val last = i == values.size - 1
            p.color = if (v == 0) ui.tint(ui.dim, 0x33) else if (last) color else ui.tint(color, 0x66)
            c.drawRoundRect(x - w / 2, bottom - h, x + w / 2, bottom, minOf(r, h / 2), minOf(r, h / 2), p)
            if (v > 0 && (v == most || last)) {
                t.color = ui.dim
                c.drawText(
                    short(v),
                    x.coerceIn(ui.dp(14).toFloat(), width - ui.dp(14).toFloat()),
                    bottom - h - ui.dp(4),
                    t,
                )
            }
            if (names[i].isNotEmpty()) {
                t.color = if (last) ui.text else ui.dim
                c.drawText(
                    names[i],
                    x.coerceIn(ui.dp(12).toFloat(), width - ui.dp(12).toFloat()),
                    height - ui.dp(3).toFloat(),
                    t,
                )
            }
        }
    }

    private fun short(v: Int) =
        if (v < 10_000) num(v)
        else if (v < 1_000_000) str(R.string.thousands, num(v / 1000))
        else str(R.string.millions, "%.1f".format(texts.locale, v / 1e6))
}
