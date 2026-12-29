package com.lazyexec.sift.ai

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineBackgroundSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.View
import com.lazyexec.sift.ui.MEDIUM
import com.lazyexec.sift.ui.Ui
import com.lazyexec.sift.ui.tick

private const val EX = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
private val REFS = Regex("""\[(L\d{1,5}(?:\s*(?:,|and|-|–|to)\s*L?\d{1,5})*)]""")
private val LINE = Regex("""\bL(\d{1,5})\b""")

/** "[L3, L8]" is "L3 L8": each becomes a chip of its own, so brackets are only noise. A half-written one waits. */
fun looseRefs(s: String): String =
    s.replace(REFS) { it.groupValues[1].replace(Regex("""\s*,\s*"""), " ") }
        .replace(Regex("""\s?\[(?:L[^\]\n]{0,24})?$"""), "")

/** The line numbers an answer points at, in the order it names them. */
fun refsIn(s: String): List<Int> = LINE.findAll(s).map { it.groupValues[1].toInt() }.distinct().toList()

/** What the models write, made to look right: bold, code, lists, headings, and line numbers as chips. */
class ChatText(private val ui: Ui, private val known: (Int) -> Boolean, private val open: (Int) -> Unit) {
    fun draw(text: String, writing: Boolean): CharSequence {
        val b = SpannableStringBuilder()
        var fence = -1
        var gap = -1
        looseRefs(text).trimEnd().lines().forEachIndexed { i, raw ->
            if (raw.trimStart().startsWith("```")) {
                if (fence < 0) {
                    if (i > 0) b.append('\n')
                    fence = b.length
                } else {
                    block(b, fence)
                    fence = -1
                }
                return@forEachIndexed
            }
            if (i > 0 && b.isNotEmpty() && b.length != fence) b.append('\n')
            // The line break counts for the height of a line, so it has to shrink as well.
            if (gap >= 0) {
                b.setSpan(RelativeSizeSpan(.4f), gap, b.length, EX)
                gap = -1
            }
            if (fence >= 0) {
                b.append(raw)
                return@forEachIndexed
            }
            if (raw.isBlank()) { // half a line of air between paragraphs
                gap = b.length
                b.append('\u200B')
                return@forEachIndexed
            }
            line(b, raw)
        }
        if (fence >= 0) block(b, fence)
        LINE.findAll(b.toString()).forEach { m ->
            val n = m.groupValues[1].toInt()
            if (!known(n)) return@forEach
            b.setSpan(Chip(ui), m.range.first, m.range.last + 1, EX)
            b.setSpan(
                object : ClickableSpan() {
                    override fun onClick(v: View) {
                        v.tick()
                        open(n)
                    }
                },
                m.range.first,
                m.range.last + 1,
                EX,
            )
        }
        // The newest words are still fading in.
        if (writing)
            for (k in 0 until minOf(TAIL, b.length)) b.setSpan(
                ForegroundColorSpan(ui.tint(ui.text, 30 + 225 * k / TAIL)),
                b.length - 1 - k,
                b.length - k,
                EX,
            )
        return b
    }

    private fun line(b: SpannableStringBuilder, raw: String) {
        val at = b.length
        val item = Regex("^\\s*[-*•] +").find(raw)
        val number = Regex("^\\s*(\\d+[.)]) +").find(raw)
        val head = Regex("^#+ +").find(raw)
        val s =
            when {
                item != null -> "•  " + raw.substring(item.value.length)
                number != null -> number.groupValues[1] + "  " + raw.substring(number.value.length)
                head != null -> raw.substring(head.value.length)
                else -> raw
            }.replace(Regex("(?<![*\\w])\\*([^*\\s][^*]*)\\*(?![*\\w])"), "$1")
        var bold = -1
        var code = -1
        var k = 0
        while (k < s.length) when {
            code < 0 && s.startsWith("**", k) -> {
                if (bold < 0) bold = b.length
                else {
                    b.setSpan(StyleSpan(Typeface.BOLD), bold, b.length, EX)
                    bold = -1
                }
                k += 2
            }
            s[k] == '`' -> {
                if (code < 0) code = b.length
                else {
                    code(b, code)
                    code = -1
                }
                k++
            }
            else -> b.append(s[k++])
        }
        // Still being written: show it the way it is going to look.
        if (bold >= 0) b.setSpan(StyleSpan(Typeface.BOLD), bold, b.length, EX)
        if (code >= 0) code(b, code)
        if (head != null) b.setSpan(StyleSpan(Typeface.BOLD), at, b.length, EX)
        if (item != null || number != null)
            b.setSpan(LeadingMarginSpan.Standard(0, ui.dp(if (item != null) 15 else 20)), at, b.length, EX)
    }

    private fun code(b: SpannableStringBuilder, at: Int) {
        if (at == b.length) return
        b.setSpan(TypefaceSpan("monospace"), at, b.length, EX)
        b.setSpan(RelativeSizeSpan(.9f), at, b.length, EX)
    }

    private fun block(b: SpannableStringBuilder, at: Int) {
        if (at == b.length) return
        b.setSpan(TypefaceSpan("monospace"), at, b.length, EX)
        b.setSpan(RelativeSizeSpan(.85f), at, b.length, EX)
        b.setSpan(LeadingMarginSpan.Standard(ui.dp(12)), at, b.length, EX)
        val color = ui.tint(ui.dim, 0x1F)
        b.setSpan(
            LineBackgroundSpan { c, p, left, right, top, _, bottom, _, _, _, _ ->
                val old = p.color
                p.color = color
                c.drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), p)
                p.color = old
            },
            at,
            b.length,
            EX,
        )
    }

    /** A line number in a small pill. */
    private class Chip(private val ui: Ui) : ReplacementSpan() {
        private val pad = ui.dp(6).toFloat()

        private fun small(p: Paint) =
            Paint(p).apply {
                textSize = p.textSize * .78f
                typeface = MEDIUM
                color = ui.accent
            }

        override fun getSize(p: Paint, t: CharSequence, s: Int, e: Int, m: Paint.FontMetricsInt?): Int {
            if (m != null) p.getFontMetricsInt(m)
            return (small(p).measureText(t, s, e) + 2 * pad).toInt() + ui.dp(3)
        }

        override fun draw(
            c: Canvas,
            t: CharSequence,
            s: Int,
            e: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            p: Paint,
        ) {
            val q = small(p)
            val w = q.measureText(t, s, e) + 2 * pad
            val f = q.fontMetrics
            val v = ui.dp(2.5f)
            val x0 = x + ui.dp(1.5f)
            val base = y - (p.textSize - q.textSize) * .3f
            val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ui.tint(ui.accent, if (ui.dark) 0x38 else 0x1F) }
            val y0 = base + f.ascent - v * .4f
            val y1 = base + f.descent + v * .4f
            c.drawRoundRect(x0, y0, x0 + w, y1, (y1 - y0) / 2, (y1 - y0) / 2, back)
            c.drawText(t, s, e, x0 + pad, base, q)
        }
    }

    private companion object {
        const val TAIL = 28
    }
}
