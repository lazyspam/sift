package com.lazyexec.sift.record

import android.view.View
import android.widget.LinearLayout
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.ai.AiPage
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Export
import com.lazyexec.sift.core.export
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.str
import com.lazyexec.sift.logs.Levels
import com.lazyexec.sift.logs.LinesPage
import com.lazyexec.sift.logs.LogLine
import com.lazyexec.sift.logs.Matcher
import com.lazyexec.sift.logs.lineSheet
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.Ui
import com.lazyexec.sift.ui.setSub
import com.lazyexec.sift.ui.tick
import com.lazyexec.sift.work
import java.io.File

/** Lines that do not change any more: a recording, the minute before a crash, or a piece of the live log. */
class RecordingPage(
    a: MainActivity,
    private val title: String,
    private val file: File?,
    private val focus: LogLine? = null,
    private val source: () -> List<LogLine>,
) : LinesPage(a, false) {
    constructor(a: MainActivity, f: File) : this(a, Recorder.title(f), f, null, { load(f) })

    private var all: List<LogLine> = emptyList()
    private var level = 2
    private var q = ""

    override fun fillHead(h: LinearLayout) {
        h.addView(
            header(
                title,
                " ",
                actions =
                    listOfNotNull(
                        searchButton(),
                        ui.button(R.drawable.ic_flag, str(R.string.jump_to)) { jump() },
                        ui.button(R.drawable.ic_more, str(R.string.more)) { menu() },
                    ),
            )
        )
        h.addView(strip, ui.lp(-1, 34, 0f, 18, 0, 18, 6))
        h.addView(facts)
    }

    /** What stands out in here. A tap goes to the next one. */
    private val facts = ui.column()

    private fun facts() {
        facts.removeAllViews()
        val crash = all.filter(Recorder::isCrash)
        val mark = all.filter { it.tag == Recorder.MARK }
        // A long message is several rows here, but still one error.
        val errors = file?.let { Recorder.meta(it)?.errors } ?: all.count { it.prio >= 6 }
        if (crash.isEmpty() && mark.isEmpty() && errors == 0) return
        fun next(l: List<LogLine>): (View) -> Unit {
            var i = -1
            return { v ->
                v.tick()
                i = (i + 1) % l.size
                val x = l[i]
                if (x in list.all) goTo(x)
                else {
                    level = 2
                    apply { goTo(x) }
                    facts()
                }
            }
        }
        facts.addView(
            ui.chips(
                    *listOfNotNull(
                            if (crash.isEmpty()) null
                            else ui.chip(many(R.plurals.crashes, crash.size), true, ui.red, next(crash)),
                            if (mark.isEmpty()) null
                            else ui.chip(many(R.plurals.marks, mark.size), true, ui.accent, next(mark)),
                            if (errors == 0) null
                            else
                                ui.chip(
                                    if (level == 6) str(R.string.only_errors) else many(R.plurals.errors, errors),
                                    level == 6,
                                    ui.red,
                                ) { v ->
                                    v.tick()
                                    level = if (level == 6) 2 else 6
                                    apply { list.toStart() }
                                    facts()
                                },
                        )
                        .toTypedArray()
                )
                .apply { setPadding(ui.dp(16), 0, ui.dp(8), ui.dp(8)) }
        )
    }

    private val strip = Timeline(ui) { t -> list.showTime(t) }.apply { visibility = View.INVISIBLE }

    override fun build(): View =
        super.build().also {
            work(source) { r ->
                all = r
                strip.set(r)
                facts()
                waiting(false)
                say(if (r.isEmpty()) str(R.string.nothing_logged) else "")
                list.set(r)
                info(r.size)
                if (focus == null) list.toStart() else goTo(focus)
            }
        }

    private fun info(n: Int) =
        head.setSub(
            listOfNotNull(
                    if (n < all.size) many(R.plurals.lines_of, all.size, num(n)) else many(R.plurals.lines, all.size),
                    if (all.size == MAX) str(R.string.lines_newest) else null,
                    if (level > 2) Levels.up(level) else null,
                )
                .joinToString(" · ")
        )

    private fun apply(then: () -> Unit = {}) {
        val m = Matcher(emptyList(), q, level) { emptyList() }
        work({ if (q.isEmpty() && level == 2) all else all.filter { m.matches(it) || it.tag == Recorder.MARK } }) {
            list.set(it)
            info(it.size)
            say(if (it.isEmpty()) str(R.string.nothing_matches) else "")
            then()
        }
    }

    private fun say(s: String) {
        empty.text = s
        empty.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun search(q: String) {
        if (q != this.q) {
            this.q = q
            apply { list.toStart() }
        }
    }

    private fun goTo(l: LogLine) = list.show(l)

    override fun open(l: LogLine) =
        lineSheet(
            a,
            l,
            false,
            if (q.isEmpty() && level == 2) null
            else
                ({
                    level = 2
                    if (q.isNotEmpty()) {
                        q = ""
                        a.toggleSearch(field)
                    }
                    apply { goTo(l) }
                }),
        )

    /** Marks and crashes, then the first errors. */
    private fun jump() {
        val (big, errors) =
            all.filter { it.prio >= 6 || it.tag == Recorder.MARK }
                .partition { it.tag == Recorder.MARK || Recorder.isCrash(it) }
        val to = big.take(100) + errors.take(40)
        if (to.isEmpty()) {
            toast(str(R.string.jump_none))
            return
        }
        ui.pick(
            str(R.string.jump_to),
            to.map {
                if (it.tag == Recorder.MARK) it.msg
                else if (Recorder.isCrash(it)) str(R.string.jump_crash) else it.msg.replace('\n', ' ').take(80)
            },
            subs =
                to.map {
                    "${Clock.time(it.time)} · " + if (it.tag == Recorder.MARK) str(R.string.jump_mark) else it.tag
                },
        ) { i ->
            if (to[i] in list.all) goTo(to[i])
            else {
                level = 2
                apply { goTo(to[i]) }
            }
        }
    }

    private fun menu() {
        val items =
            arrayListOf<Pair<String, () -> Unit>>(
                str(R.string.explain_ai) to { a.push(AiPage(a, all, about = title)) },
                str(R.string.level) to
                    {
                        ui.pick(str(R.string.show_from), Levels.names(), level - 2) {
                            level = it + 2
                            apply { list.toStart() }
                            facts()
                        }
                    },
                str(R.string.jump_end) to { list.toEnd() },
            )
        if (file != null)
            items +=
                str(R.string.share_zip) to
                    {
                        Export.shareZip(
                            a,
                            file,
                            Recorder.meta(file)?.apps?.joinToString("") { Export.appInfo(it) } ?: "",
                        )
                    }
        else
            items +=
                str(R.string.share_text) to
                    {
                        Export.shareText(
                            a,
                            "sift-${Clock.file(System.currentTimeMillis())}.txt",
                            all.joinToString("\n") { it.export() },
                        )
                    }
        ui.pick(title, items.map { it.first }) { items[it].second() }
    }

    companion object {
        const val MAX = 200_000
        private val LINE =
            Regex("""^(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d{3})\s+(\S+)\s+(\d+)\s+(\d+) ([VDIWEF]) (.*?): (.*)$""")

        fun load(f: File): List<LogLine> {
            val out = ArrayDeque<LogLine>()
            val c = java.util.Calendar.getInstance().apply { timeInMillis = f.lastModified() }
            var id = 0L
            f.forEachLine { s ->
                val m = LINE.find(s)?.groupValues ?: return@forEachLine
                c.set(java.util.Calendar.MONTH, m[1].toInt() - 1)
                c.set(java.util.Calendar.DAY_OF_MONTH, m[2].toInt())
                c.set(java.util.Calendar.HOUR_OF_DAY, m[3].toInt())
                c.set(java.util.Calendar.MINUTE, m[4].toInt())
                c.set(java.util.Calendar.SECOND, m[5].toInt())
                c.set(java.util.Calendar.MILLISECOND, m[6].toInt())
                out +=
                    LogLine(
                        ++id,
                        c.timeInMillis,
                        0,
                        Levels.LETTERS.indexOf(m[10]) + 2,
                        m[8].toInt(),
                        m[9].toInt(),
                        m[7].toIntOrNull() ?: 0,
                        m[11],
                        m[12],
                    )
                if (out.size > MAX) out.removeFirst()
            }
            return out.toList()
        }
    }
}

/** When it was busy, where errors came and where you left a mark. Touch it to go there. */
class Timeline(private val ui: Ui, private val go: (Long) -> Unit) : View(ui.a) {
    private var from = 0L
    private var span = 0L
    private val n = IntArray(BARS)
    private val bad = BooleanArray(BARS)
    private val marks = ArrayList<Long>()
    private var at = -1f
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    init {
        contentDescription = str(R.string.timeline)
    }

    fun set(l: List<LogLine>) {
        n.fill(0)
        bad.fill(false)
        marks.clear()
        at = -1f
        from = l.firstOrNull()?.time ?: 0
        span = (l.lastOrNull()?.time ?: 0) - from
        visibility = if (l.size < 50 || span < 3000) GONE else VISIBLE
        if (visibility == GONE) return
        for (x in l) {
            val i = ((x.time - from) * BARS / (span + 1)).toInt().coerceIn(0, BARS - 1)
            n[i]++
            if (x.prio >= 6) bad[i] = true
            if (x.tag == Recorder.MARK) marks += x.time
        }
        invalidate()
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val w = width.toFloat() / BARS
        val h = height - ui.dp(8).toFloat()
        val most = Math.sqrt((n.maxOrNull() ?: 1).toDouble().coerceAtLeast(1.0))
        val r = ui.dp(1).toFloat()
        for (i in 0 until BARS) {
            if (n[i] == 0) continue
            paint.color = if (bad[i]) ui.tint(ui.red, 0xB0) else ui.tint(ui.dim, 0x66)
            // The square root keeps quiet moments visible next to a storm.
            val t = maxOf(ui.dp(2).toFloat(), (h * Math.sqrt(n[i].toDouble()) / most).toFloat())
            c.drawRoundRect(i * w + r / 2, height - t, (i + 1) * w - r / 2, height.toFloat(), r, r, paint)
        }
        paint.color = ui.accent
        for (m in marks) c.drawCircle(
            ((m - from).toFloat() / span * width).coerceIn(ui.dp(3).toFloat(), width - ui.dp(3).toFloat()),
            ui.dp(3).toFloat(),
            ui.dp(3).toFloat(),
            paint,
        )
        if (at >= 0) c.drawRect(at - r / 2, ui.dp(7).toFloat(), at + r / 2, height.toFloat(), paint)
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
        if (
            e.actionMasked == android.view.MotionEvent.ACTION_DOWN ||
                e.actionMasked == android.view.MotionEvent.ACTION_MOVE
        ) {
            at = e.x.coerceIn(0f, width.toFloat())
            go(from + (span * (at / width)).toLong())
            invalidate()
        }
        return true
    }

    companion object {
        private const val BARS = 72
    }
}
