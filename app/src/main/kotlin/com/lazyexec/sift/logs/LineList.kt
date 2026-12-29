package com.lazyexec.sift.logs

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.str
import com.lazyexec.sift.prefs
import com.lazyexec.sift.record.Recorder
import com.lazyexec.sift.ui.Ui

/** The list itself, shared by the live log and saved recordings. Only the rows on screen are ever formatted. */
class LineList(private val ui: Ui, private val click: (LogLine) -> Unit, private val selectionChanged: () -> Unit) :
    RecyclerView.Adapter<LineList.Row>() {
    /** Every line, and the rows on screen: lines that keep repeating share one row. */
    val all = ArrayList<LogLine>()
    val lines = ArrayList<LogLine>()
    private val times = HashMap<LogLine, Int>()
    private var fold = true
    val selected = LinkedHashSet<LogLine>()
    var query = ""
    private var flash: LogLine? = null
    private var size = 12f
    private var wrap = false
    private var date = false
    private var time = true
    private var app = true
    private var tag = true
    private var ids = false
    val layout = LinearLayoutManager(ui.a)
    val view =
        RecyclerView(ui.a).apply {
            layoutManager = layout
            adapter = this@LineList
            itemAnimator = null
            setHasFixedSize(true)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            recycledViewPool.setMaxRecycledViews(0, 30)
        }
    var atEnd = true
        private set

    init {
        look()
        view.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                // The bar fades out frame by frame after every new line, so it is only there for a finger.
                override fun onScrollStateChanged(r: RecyclerView, state: Int) {
                    if (state != RecyclerView.SCROLL_STATE_IDLE) r.isVerticalScrollBarEnabled = true
                    else if (atEnd) r.isVerticalScrollBarEnabled = false
                }

                override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) {
                    // Only a finger stops following. New rows of another height also "scroll" the list.
                    if (r.scrollState != RecyclerView.SCROLL_STATE_IDLE || !atEnd) atEnd = !r.canScrollVertically(1)
                    scrolled()
                }
            }
        )
    }

    var scrolled: () -> Unit = {}

    fun look() {
        size = Prefs.textSize.toFloat()
        wrap = Prefs.wrap
        fold = prefs.getBoolean("fold", true)
        date = Prefs.shows("date")
        time = Prefs.shows("time")
        app = Prefs.shows("app")
        tag = Prefs.shows("tag")
        ids = Prefs.shows("ids")
        notifyDataSetChanged()
    }

    /** The row this line repeats: one of the last four, not older than ten seconds. Two messages often take turns. */
    private fun twin(l: LogLine): Int {
        if (fold && l.tag != Recorder.MARK)
            for (i in lines.size - 1 downTo maxOf(0, lines.size - 4)) {
                val o = lines[i]
                if (
                    o.pid == l.pid &&
                        o.prio == l.prio &&
                        l.time - o.time in 0..10_000 &&
                        o.tag == l.tag &&
                        o.msg == l.msg
                )
                    return i
            }
        return -1
    }

    private fun put(l: LogLine): Int {
        val i = twin(l)
        if (i < 0) lines += l else times.merge(lines[i], 2) { n, _ -> n + 1 }
        return i
    }

    fun set(l: List<LogLine>) {
        all.clear()
        all.addAll(l)
        lines.clear()
        times.clear()
        l.forEach(::put)
        clearSelection()
        notifyDataSetChanged()
        if (l.isNotEmpty()) toEnd()
    }

    fun append(l: List<LogLine>, keep: Int) {
        val follow = atEnd
        val old = lines.size
        val again = java.util.TreeSet<Int>()
        all.addAll(l)
        for (x in l) put(x).let { if (it in 0 until old) again += it }
        again.forEach { notifyItemChanged(it, times) }
        if (lines.size > old) notifyItemRangeInserted(old, lines.size - old)
        fun extra(n: Int) = (n - keep).let { if (it > keep / 20 + 500 || it > 0 && l.size > keep / 2) it else 0 }
        all.subList(0, extra(all.size)).clear()
        val extra = extra(lines.size)
        if (extra > 0) {
            lines.subList(0, extra).apply {
                forEach(times::remove)
                clear()
            }
            notifyItemRangeRemoved(0, extra)
        }
        if (follow) toEnd()
    }

    fun toEnd() {
        atEnd = true
        view.isVerticalScrollBarEnabled = false
        if (lines.isNotEmpty()) view.scrollToPosition(lines.size - 1)
        scrolled()
    }

    /** Brings one line to the middle and leaves it tinted. */
    fun show(l: LogLine) {
        var i = lines.indexOf(l)
        if (i < 0)
            i = lines.indexOfLast {
                it.time <= l.time && it.pid == l.pid && it.tag == l.tag && it.msg == l.msg
            } // folded into that row
        if (i >= 0) showRow(i)
    }

    /** The first row at or after this moment. */
    fun showTime(t: Long) = showRow(lines.indexOfFirst { it.time >= t }.let { if (it < 0) lines.size - 1 else it })

    private fun showRow(i: Int) {
        val l = lines.getOrNull(i) ?: return
        flash = l
        atEnd = false
        layout.scrollToPositionWithOffset(i, view.height / 3)
        notifyDataSetChanged()
        scrolled()
    }

    fun toStart() {
        atEnd = false
        view.scrollToPosition(0)
    }

    fun clearSelection() {
        if (selected.isNotEmpty()) {
            selected.clear()
            notifyDataSetChanged()
        }
        selectionChanged()
    }

    fun selectAll() {
        selected.addAll(all)
        notifyDataSetChanged()
        selectionChanged()
    }

    override fun getItemCount() = lines.size

    override fun onCreateViewHolder(p: ViewGroup, t: Int) = Row()

    override fun onBindViewHolder(h: Row, i: Int) {
        // Lines that belong together share one heading.
        val l = lines[i]
        val p = lines.getOrNull(i - 1)
        h.bind(
            l,
            p == null ||
                p.pid != l.pid ||
                p.prio != l.prio ||
                p.tag != l.tag ||
                p.time / 1000 != l.time / 1000 ||
                l in times,
        )
    }

    inner class Row(private val box: LinearLayout = ui.column(22, 0, 18, 0)) : RecyclerView.ViewHolder(box) {
        private val head =
            ui.label("", 11, ui.dim).apply {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }
        private val body =
            ui.label("", 12).apply {
                typeface = Typeface.MONOSPACE
                breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
                hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                includeFontPadding = false
                setPadding(0, ui.dp(2), 0, 0)
            }
        private var headed = true
        private var line: LogLine? = null

        init {
            box.layoutParams = RecyclerView.LayoutParams(-1, -2)
            box.addView(head)
            box.addView(body)
            // Not a ripple: that one fades in for many frames each time a row is reused.
            box.background =
                android.graphics.drawable.StateListDrawable().apply {
                    addState(
                        intArrayOf(android.R.attr.state_activated),
                        android.graphics.drawable.ColorDrawable(ui.tint(ui.accent, 0x2E)),
                    )
                    addState(
                        intArrayOf(android.R.attr.state_pressed),
                        android.graphics.drawable.ColorDrawable(ui.tint(ui.dim, 0x22)),
                    )
                }
            box.setOnClickListener {
                val l = line ?: return@setOnClickListener
                if (selected.isNotEmpty()) toggle(l) else click(l)
            }
            box.setOnLongClickListener {
                line?.let(::toggle)
                true
            }
        }

        private fun toggle(l: LogLine) {
            if (!selected.add(l)) selected.remove(l)
            bind(l, headed)
            selectionChanged()
        }

        fun bind(l: LogLine, first: Boolean) {
            line = l
            headed = first
            // Colour is kept for what matters: warnings and errors.
            val c = if (l.prio >= 5) ui.level(l.prio) else ui.dim
            head.visibility = if (first) View.VISIBLE else View.GONE
            box.setPadding(ui.dp(22), ui.dp(if (first) 7 else 0), ui.dp(18), ui.dp(1))
            val b = StringBuilder().append(Levels.letter(l.prio))
            if (date) b.append("  ").append(Clock.date(l.time))
            if (time) b.append("  ").append(Clock.time(l.time))
            if (app && l.buffer != Buffers.KERNEL) b.append("  ").append(Names.of(l.uid))
            if (ids) b.append("  ").append(l.pid).append(':').append(l.tid)
            if (tag) b.append("  ").append(l.tag)
            // Up front, so a long tag can not push it off the screen.
            val n = times[l]?.let { str(R.string.times_short, num(it)) } ?: ""
            if (n.isNotEmpty()) b.insert(1, "  $n")
            head.text =
                SpannableStringBuilder(b).apply {
                    setSpan(ForegroundColorSpan(c), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (n.isNotEmpty())
                        setSpan(ForegroundColorSpan(ui.accent), 3, 3 + n.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            val full = wrap
            // Laying out a huge line can freeze the screen. The details show all of it.
            val s = if (full) l.msg.take(4_000) else l.msg.take(400).replace('\n', ' ')
            body.maxLines = if (full) Int.MAX_VALUE else 2
            body.ellipsize = if (full) null else TextUtils.TruncateAt.END
            body.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            body.text = mark(s)
            body.setTextColor(if (l.tag == Recorder.MARK) ui.accent else ui.text)
            box.isActivated = l in selected || l === flash
            box.contentDescription = null
        }

        private fun mark(s: String): CharSequence {
            if (query.isEmpty()) return s
            var at = s.indexOf(query, 0, true)
            if (at < 0) return s
            val b = SpannableStringBuilder(s)
            while (at >= 0) {
                b.setSpan(
                    BackgroundColorSpan(ui.tint(ui.amber, 0x55)),
                    at,
                    at + query.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                at = s.indexOf(query, at + query.length, true)
            }
            return b
        }
    }
}
