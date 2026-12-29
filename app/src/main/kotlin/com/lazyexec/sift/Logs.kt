package com.lazyexec.sift

import android.content.Intent
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

/** The list itself, shared by the live log and saved recordings. Only the rows on screen are ever formatted. */
class LineList(private val ui: Ui, private val click: (LogLine) -> Unit, private val selectionChanged: () -> Unit) : RecyclerView.Adapter<LineList.Row>() {
    /** Every line, and the rows on screen: lines that keep repeating share one row. */
    val all = ArrayList<LogLine>()
    val lines = ArrayList<LogLine>()
    private val times = HashMap<LogLine, Int>()
    private var fold = true
    val selected = LinkedHashSet<LogLine>()
    var query = ""
    private var flash: LogLine? = null
    private var size = 12f; private var wrap = false
    private var date = false; private var time = true; private var app = true; private var tag = true; private var ids = false
    val layout = LinearLayoutManager(ui.a)
    val view = RecyclerView(ui.a).apply {
        layoutManager = layout; adapter = this@LineList; itemAnimator = null; setHasFixedSize(true)
        isVerticalScrollBarEnabled = false; clipToPadding = false; recycledViewPool.setMaxRecycledViews(0, 30)
    }
    var atEnd = true; private set

    init {
        look()
        view.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            // The bar fades out frame by frame after every new line, so it is only there for a finger.
            override fun onScrollStateChanged(r: RecyclerView, state: Int) { if (state != RecyclerView.SCROLL_STATE_IDLE) r.isVerticalScrollBarEnabled = true else if (atEnd) r.isVerticalScrollBarEnabled = false }
            override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) {
                // Only a finger stops following. New rows of another height also "scroll" the list.
                if (r.scrollState != RecyclerView.SCROLL_STATE_IDLE || !atEnd) atEnd = !r.canScrollVertically(1)
                scrolled()
            }
        })
    }
    var scrolled: () -> Unit = {}

    fun look() {
        size = Prefs.textSize.toFloat(); wrap = Prefs.wrap; fold = prefs.getBoolean("fold", true)
        date = Prefs.shows("date"); time = Prefs.shows("time"); app = Prefs.shows("app"); tag = Prefs.shows("tag"); ids = Prefs.shows("ids")
        notifyDataSetChanged()
    }

    /** The row this line repeats: one of the last four, not older than ten seconds. Two messages often take turns. */
    private fun twin(l: LogLine): Int {
        if (fold && l.tag != Recorder.MARK) for (i in lines.size - 1 downTo maxOf(0, lines.size - 4)) {
            val o = lines[i]
            if (o.pid == l.pid && o.prio == l.prio && l.time - o.time in 0..10_000 && o.tag == l.tag && o.msg == l.msg) return i
        }
        return -1
    }
    private fun put(l: LogLine): Int { val i = twin(l); if (i < 0) lines += l else times.merge(lines[i], 2) { n, _ -> n + 1 }; return i }

    fun set(l: List<LogLine>) { all.clear(); all.addAll(l); lines.clear(); times.clear(); l.forEach(::put); clearSelection(); notifyDataSetChanged(); if (l.isNotEmpty()) toEnd() }

    fun append(l: List<LogLine>, keep: Int) {
        val follow = atEnd
        val old = lines.size; val again = java.util.TreeSet<Int>()
        all.addAll(l)
        for (x in l) put(x).let { if (it in 0 until old) again += it }
        again.forEach { notifyItemChanged(it, times) }
        if (lines.size > old) notifyItemRangeInserted(old, lines.size - old)
        fun extra(n: Int) = (n - keep).let { if (it > keep / 20 + 500 || it > 0 && l.size > keep / 2) it else 0 }
        all.subList(0, extra(all.size)).clear()
        val extra = extra(lines.size)
        if (extra > 0) { lines.subList(0, extra).apply { forEach(times::remove); clear() }; notifyItemRangeRemoved(0, extra) }
        if (follow) toEnd()
    }

    fun toEnd() { atEnd = true; view.isVerticalScrollBarEnabled = false; if (lines.isNotEmpty()) view.scrollToPosition(lines.size - 1); scrolled() }
    /** Brings one line to the middle and leaves it tinted. */
    fun show(l: LogLine) {
        var i = lines.indexOf(l)
        if (i < 0) i = lines.indexOfLast { it.time <= l.time && it.pid == l.pid && it.tag == l.tag && it.msg == l.msg } // folded into that row
        if (i >= 0) showRow(i)
    }
    /** The first row at or after this moment. */
    fun showTime(t: Long) = showRow(lines.indexOfFirst { it.time >= t }.let { if (it < 0) lines.size - 1 else it })
    private fun showRow(i: Int) {
        val l = lines.getOrNull(i) ?: return
        flash = l; atEnd = false; layout.scrollToPositionWithOffset(i, view.height / 3); notifyDataSetChanged(); scrolled()
    }
    fun toStart() { atEnd = false; view.scrollToPosition(0) }
    fun clearSelection() { if (selected.isNotEmpty()) { selected.clear(); notifyDataSetChanged() }; selectionChanged() }
    fun selectAll() { selected.addAll(all); notifyDataSetChanged(); selectionChanged() }

    override fun getItemCount() = lines.size
    override fun onCreateViewHolder(p: ViewGroup, t: Int) = Row()
    override fun onBindViewHolder(h: Row, i: Int) {
        // Lines that belong together share one heading.
        val l = lines[i]; val p = lines.getOrNull(i - 1)
        h.bind(l, p == null || p.pid != l.pid || p.prio != l.prio || p.tag != l.tag || p.time / 1000 != l.time / 1000 || l in times)
    }

    inner class Row(private val box: LinearLayout = ui.column(22, 0, 18, 0)) : RecyclerView.ViewHolder(box) {
        private val head = ui.label("", 11, ui.dim).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false }
        private val body = ui.label("", 12).apply { typeface = Typeface.MONOSPACE; breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE; hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE; includeFontPadding = false; setPadding(0, ui.dp(2), 0, 0) }
        private var headed = true
        private var line: LogLine? = null

        init {
            box.layoutParams = RecyclerView.LayoutParams(-1, -2)
            box.addView(head); box.addView(body)
            // Not a ripple: that one fades in for many frames each time a row is reused.
            box.background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_activated), android.graphics.drawable.ColorDrawable(ui.tint(ui.accent, 0x2E)))
                addState(intArrayOf(android.R.attr.state_pressed), android.graphics.drawable.ColorDrawable(ui.tint(ui.dim, 0x22)))
            }
            box.setOnClickListener {
                val l = line ?: return@setOnClickListener
                if (selected.isNotEmpty()) toggle(l) else click(l)
            }
            box.setOnLongClickListener { line?.let(::toggle); true }
        }

        private fun toggle(l: LogLine) { if (!selected.add(l)) selected.remove(l); bind(l, headed); selectionChanged() }

        fun bind(l: LogLine, first: Boolean) {
            line = l; headed = first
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
            val n = times[l]?.let { "×%,d".format(it) } ?: ""
            if (n.isNotEmpty()) b.insert(1, "  $n")
            head.text = SpannableStringBuilder(b).apply {
                setSpan(ForegroundColorSpan(c), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (n.isNotEmpty()) setSpan(ForegroundColorSpan(ui.accent), 3, 3 + n.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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
            while (at >= 0) { b.setSpan(BackgroundColorSpan(ui.tint(ui.amber, 0x55)), at, at + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); at = s.indexOf(query, at + query.length, true) }
            return b
        }
    }
}

/** What both log screens have in common: search, list, selection bar, jump button. */
abstract class LinesPage(a: MainActivity, private val tab: Boolean) : Page(a) {
    protected lateinit var list: LineList
    protected lateinit var head: LinearLayout
    protected lateinit var empty: TextView
    /** Stands in for the list until there is something to show. */
    protected lateinit var wait: Loading
    private lateinit var picked: LinearLayout
    private lateinit var count: TextView
    private lateinit var jump: View

    /** Adds the title row. */
    protected abstract fun fillHead(h: LinearLayout)
    protected lateinit var field: android.widget.EditText
    protected abstract fun search(q: String)
    protected abstract fun open(l: LogLine)

    override fun build(): View {
        list = LineList(ui, ::open) { selection() }
        head = ui.column()
        fillHead(head)
        val s = ui.input("Search text or tag").apply { isSingleLine = true; setText(startQuery()); visibility = if (text.isEmpty()) View.GONE else View.VISIBLE }
        field = s
        val later = Runnable { val q = s.text.toString().trim(); list.query = q; search(q) }
        s.onText { main.removeCallbacks(later); main.postDelayed(later, 220) }
        head.addView(s, ui.lp(-1, -2, 0f, 14, 0, 14, 6))
        count = ui.label("", 16, ui.text, true)
        picked = ui.line(8, 4, 8, 4).apply {
            visibility = View.GONE; setBackgroundColor(ui.bg)
            addView(ui.button(R.drawable.ic_close, "Clear selection") { list.clearSelection() })
            addView(count, ui.lp(0, -2, 1f, 6))
            addView(ui.button(R.drawable.ic_ai, "Explain with AI", ui.accent) { val l = sorted(); list.clearSelection(); a.push(AiPage(a, l, about = plural(l.size, "chosen line"))) })
            addView(ui.button(R.drawable.ic_copy, "Copy") { ui.copy(sorted().joinToString("\n") { it.export() }); list.clearSelection() })
            addView(ui.button(R.drawable.ic_more, "More") { more() })
        }
        empty = ui.nothing(R.drawable.ic_search, "").apply { visibility = View.GONE }
        wait = Loading(ui, Loading.Kind.LINES, 20)
        jump = ui.button(R.drawable.ic_down, "Newest", ui.accent, true) { list.toEnd() }.apply { elevation = ui.dp(6).toFloat(); visibility = View.GONE }
        list.scrolled = { jump.visibility = if (list.atEnd) View.GONE else View.VISIBLE }
        val body = FrameLayout(a).apply {
            addView(list.view, FrameLayout.LayoutParams(-1, -1)); addView(wait, FrameLayout.LayoutParams(-1, -1)); addView(empty, FrameLayout.LayoutParams(-1, -2))
            addView(jump, FrameLayout.LayoutParams(ui.dp(46), ui.dp(46), Gravity.BOTTOM or Gravity.END))
        }
        return ui.column().apply {
            setBackgroundColor(ui.bg)
            addView(picked, LinearLayout.LayoutParams(-1, -2)); addView(head, LinearLayout.LayoutParams(-1, -2)); addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
            a.insets(this) { t, b ->
                setPadding(0, t, 0, 0); list.view.setPadding(0, 0, 0, b + ui.dp(if (tab) 84 else 16))
                (jump.layoutParams as FrameLayout.LayoutParams).setMargins(0, 0, ui.dp(18), b + ui.dp(if (tab) 88 else 20)); jump.requestLayout()
            }
        }
    }

    protected fun waiting(on: Boolean) {
        if (on == (wait.visibility == View.VISIBLE)) return
        wait.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) list.view.appear()
    }
    protected open fun startQuery() = ""
    protected fun searchButton() = ui.button(R.drawable.ic_search, "Search") { a.toggleSearch(field) }
    private fun sorted() = list.selected.sortedBy { it.id }

    private fun selection() {
        if (!::picked.isInitialized) return
        val n = list.selected.size
        picked.visibility = if (n > 0) View.VISIBLE else View.GONE
        head.visibility = if (n > 0) View.GONE else View.VISIBLE
        count.text = "$n selected"
    }

    override fun back(): Boolean = if (::list.isInitialized && list.selected.isNotEmpty()) { list.clearSelection(); true }
        else if (::field.isInitialized && field.visibility == View.VISIBLE) { a.toggleSearch(field); true } else false

    private fun more() {
        val one = list.selected.singleOrNull()
        val items = arrayListOf<Pair<String, () -> Unit>>(
            "Select all" to { list.selectAll() },
            "Save to recordings" to { val l = sorted(); list.clearSelection(); work({ Recorder.save(l) }) { toast("Saved to recordings") } },
            "Share as text" to { val l = sorted(); list.clearSelection(); Export.shareText(a, "sift-${Clock.file(System.currentTimeMillis())}.txt", l.joinToString("\n") { it.export() }) })
        if (one != null) {
            items += "Show only this tag" to { filter(Filter(System.nanoTime(), one.tag, tag = one.tag)) }
            items += "Hide this tag" to { filter(Filter(System.nanoTime(), "Hide ${one.tag}", including = false, tag = one.tag)) }
            Names.packages(one.uid).firstOrNull()?.let { p -> items += "Show only ${Names.label(p)}" to { filter(Filter(System.nanoTime(), Names.label(p), pkg = p)) } }
        }
        ui.pick("${list.selected.size} selected", items.map { it.first }) { items[it].second() }
    }

    private fun filter(f: Filter) { list.clearSelection(); a.push(FilterPage(a, f)) }
}

class LogsPage(a: MainActivity) : LinesPage(a, true), Live.Listener {
    private lateinit var title: LinearLayout
    private lateinit var pause: android.widget.ImageView
    private lateinit var stop: android.widget.ImageView
    private lateinit var tune: android.widget.ImageView
    private var paused = false
    private var filters = 0

    override fun startQuery() = Live.query

    override fun open(l: LogLine) = lineSheet(a, l, true) {
        Live.snapshot(false) { all ->
            val i = all.indexOf(l)
            if (i < 0) toast("Android has already dropped that part") else a.push(RecordingPage(a, "Around ${Clock.time(l.time).take(8)}", null, l) { all.subList(maxOf(0, i - 300), minOf(all.size, i + 300)).toList() })
        }
    }

    override fun fillHead(h: LinearLayout) {
        stop = ui.button(R.drawable.ic_stop, "Stop recording", ui.red) { toggleRecording() }
        tune = ui.button(R.drawable.ic_tune, "Level, filters and sources") { tools() }
        pause = ui.button(R.drawable.ic_pause, "Pause") { paused = !paused; if (!paused) refilter(); changed() }
        title = header("Logs", "Reading the log…", true, listOf(stop, searchButton(), tune, pause, ui.button(R.drawable.ic_more, "More") { menu() }))
        h.addView(title)
    }

    private fun tools() {
        ui.sheet("Show") { p, d ->
            val g = ui.group(p); val lv = Prefs.minPrio
            ui.row(g, "Level", null, end = ui.go(if (lv <= 2) "All" else "${Levels.NAMES[lv - 2]} and up")) { d.dismiss(); ui.pick("Show from", Levels.NAMES, lv - 2) { Prefs.minPrio = it + 2; refilter(); changed() } }
            ui.row(g, "Filters", null, end = ui.go(if (filters == 0) "None" else "$filters on")) { d.dismiss(); a.push(FiltersPage(a)) }
            ui.row(g, "Sources", null, end = ui.go(Prefs.buffers.sorted().joinToString { Buffers.name(it) })) { d.dismiss(); sources(a) { changed() } }
        }
    }

    override fun shown() {
        view
        list.look()
        Live.listener = this
        filters = Filters.all().count { it.enabled && !it.isEmpty }
        if (!paused) refilter()
        if (Prefs.access != Access.NONE) Live.hold("screen")
        changed()
    }

    override fun hidden() { Live.listener = null; Live.release("screen") }

    private fun refilter() = Live.filter(Filters.all(), list.query, Prefs.minPrio)
    override fun search(q: String) { paused = false; refilter(); changed() }

    override fun reset(lines: List<LogLine>) { if (!paused) { list.set(lines); changed() } }
    override fun append(lines: List<LogLine>) { if (!paused) list.append(lines, Prefs.keep); changed() }

    override fun changed() {
        val s = Live.state
        val sub = when {
            Prefs.access == Access.NONE -> "Not set up yet"
            paused -> "Paused · ${"%,d".format(list.all.size)} lines"
            s is Live.State.Failed -> s.why
            s === Live.State.Connecting || Live.total == 0 -> "Reading the log…"
            else -> "%,d lines".format(list.all.size) + (if (list.all.size < Live.total) " of %,d".format(Live.total) else "") +
                (if (Live.dropped > 0) " · %,d skipped".format(Live.dropped) else "") + (if (Live.kernelDenied) " · kernel needs root" else "")
        }
        title.setSub(sub)
        pause.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause); pause.contentDescription = if (paused) "Resume" else "Pause"
        stop.visibility = if (Recorder.file != null) View.VISIBLE else View.GONE
        tune.imageTintList = android.content.res.ColorStateList.valueOf(if (Prefs.minPrio > 2 || filters > 0) ui.accent else ui.text)
        val soon = Prefs.access != Access.NONE && s !is Live.State.Failed && Live.total == 0
        waiting(list.lines.isEmpty() && soon)
        empty.visibility = if (list.lines.isEmpty() && !soon) View.VISIBLE else View.GONE
        empty.text = when {
            Prefs.access == Access.NONE -> "Choose how Sift reads logs.\nTap here to set it up."
            s is Live.State.Failed -> s.why
            else -> "Nothing matches.\nLoosen the search, level or filters."
        }
        if (Prefs.access == Access.NONE) empty.setOnClickListener { a.push(SetupPage(a)) }
        else if (s is Live.State.Failed) { empty.setOnClickListener { Live.restart(false) }; title.setOnClickListener { Live.restart(false) } } else { title.setOnClickListener(null); title.isClickable = false; empty.setOnClickListener(null); empty.isClickable = false }
    }

    private fun toggleRecording() {
        if (Prefs.access == Access.NONE) { a.push(SetupPage(a)); return }
        if (Recorder.file == null) recordSheet(a) else { Recorder.stop(); toast("Saved to recordings") }
        changed()
    }

    private fun menu() = ui.pick("Logs", listOf("Explain with AI", if (Recorder.file == null) "Start recording" else "Stop recording", "Save these lines", "Share these lines", "Recordings", "Go to oldest", "Clear the list", "Restart")) {
        when (it) {
            0 -> a.push(AskPage(a)); 1 -> toggleRecording()
            2 -> { val l = ArrayList(list.all); work({ Recorder.save(l) }) { toast("Saved to recordings") } }
            3 -> { val l = ArrayList(list.all); work({ Recorder.save(l) }) { f -> Export.shareZip(a, f) } }
            4 -> { a.open(2) }; 5 -> list.toStart(); 6 -> Live.clear(); 7 -> Live.restart(true)
        }
    }

    companion object {
        fun sources(a: MainActivity, done: () -> Unit) {
            val on = Prefs.buffers.toMutableSet()
            a.ui.sheet("Sources") { p, _ ->
                val g = a.ui.group(p)
                Buffers.ALL.forEach { b -> a.ui.toggle(g, Buffers.name(b), Buffers.about(b), b in on) { if (it) on += b else on -= b } }
            }.setOnDismissListener {
                if (on != Prefs.buffers) { if (on.isEmpty()) toast("Keep at least one source") else { Prefs.buffers = on; Live.restart(true) } }
                done()
            }
        }
    }
}

/** Lines that do not change any more: a recording, the minute before a crash, or a piece of the live log. */
class RecordingPage(a: MainActivity, private val title: String, private val file: File?, private val focus: LogLine? = null, private val source: () -> List<LogLine>) : LinesPage(a, false) {
    constructor(a: MainActivity, f: File) : this(a, Recorder.title(f), f, null, { load(f) })

    private var all: List<LogLine> = emptyList()
    private var level = 2
    private var q = ""

    override fun fillHead(h: LinearLayout) {
        h.addView(header(title, " ", actions = listOfNotNull(searchButton(),
            ui.button(R.drawable.ic_flag, "Jump to") { jump() },
            ui.button(R.drawable.ic_more, "More") { menu() })))
        h.addView(strip, ui.lp(-1, 34, 0f, 18, 0, 18, 6)); h.addView(facts)
    }
    /** What stands out in here. A tap goes to the next one. */
    private val facts = ui.column()
    private fun facts() {
        facts.removeAllViews()
        val crash = all.filter(Recorder::isCrash); val mark = all.filter { it.tag == Recorder.MARK }; // A long message is several rows here, but still one error.
        val errors = file?.let { Recorder.meta(it)?.errors } ?: all.count { it.prio >= 6 }
        if (crash.isEmpty() && mark.isEmpty() && errors == 0) return
        fun next(l: List<LogLine>): (View) -> Unit { var i = -1; return { v -> v.tick(); i = (i + 1) % l.size; val x = l[i]; if (x in list.all) goTo(x) else { level = 2; apply { goTo(x) }; facts() } } }
        facts.addView(ui.chips(*listOfNotNull(
            if (crash.isEmpty()) null else ui.chip(plural(crash.size, "crash", "crashes"), true, ui.red, next(crash)),
            if (mark.isEmpty()) null else ui.chip(plural(mark.size, "mark"), true, ui.accent, next(mark)),
            if (errors == 0) null else ui.chip(if (level == 6) "Only errors" else plural(errors, "error"), level == 6, ui.red) { v -> v.tick(); level = if (level == 6) 2 else 6; apply { list.toStart() }; facts() },
        ).toTypedArray()).apply { setPadding(ui.dp(16), 0, ui.dp(8), ui.dp(8)) })
    }
    private val strip = Timeline(ui) { t -> list.showTime(t) }.apply { visibility = View.INVISIBLE }

    override fun build(): View = super.build().also {
        work(source) { r -> all = r; strip.set(r); facts(); waiting(false); say(if (r.isEmpty()) "Nothing was logged" else ""); list.set(r); info(r.size); if (focus == null) list.toStart() else goTo(focus) }
    }

    private fun info(n: Int) = head.setSub((if (n < all.size) "%,d of ".format(n) else "") + "%,d lines".format(all.size) + (if (all.size == MAX) " (the newest)" else "") + if (level > 2) " · ${Levels.NAMES[level - 2]} and up" else "")

    private fun apply(then: () -> Unit = {}) {
        val m = Matcher(emptyList(), q, level) { emptyList() }
        work({ if (q.isEmpty() && level == 2) all else all.filter { m.matches(it) || it.tag == Recorder.MARK } }) { list.set(it); info(it.size); say(if (it.isEmpty()) "Nothing matches" else ""); then() }
    }

    private fun say(s: String) { empty.text = s; empty.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE }

    override fun search(q: String) { if (q != this.q) { this.q = q; apply { list.toStart() } } }

    private fun goTo(l: LogLine) = list.show(l)

    override fun open(l: LogLine) = lineSheet(a, l, false, if (q.isEmpty() && level == 2) null else ({ level = 2; if (q.isNotEmpty()) { q = ""; a.toggleSearch(field) }; apply { goTo(l) } }))

    /** Marks and crashes, then the first errors. */
    private fun jump() {
        val (big, errors) = all.filter { it.prio >= 6 || it.tag == Recorder.MARK }.partition { it.tag == Recorder.MARK || Recorder.isCrash(it) }
        val to = big.take(100) + errors.take(40)
        if (to.isEmpty()) { toast("No marks or errors in here"); return }
        ui.pick("Jump to", to.map { if (it.tag == Recorder.MARK) it.msg else if (Recorder.isCrash(it)) "Crash" else it.msg.replace('\n', ' ').take(80) },
            subs = to.map { "${Clock.time(it.time)} · " + if (it.tag == Recorder.MARK) "Your mark" else it.tag }) { i -> if (to[i] in list.all) goTo(to[i]) else { level = 2; apply { goTo(to[i]) } } }
    }

    private fun menu() {
        val items = arrayListOf<Pair<String, () -> Unit>>("Explain with AI" to { a.push(AiPage(a, all, about = title)) },
            "Level" to { ui.pick("Show from", Levels.NAMES, level - 2) { level = it + 2; apply { list.toStart() }; facts() } }, "Go to the end" to { list.toEnd() })
        if (file != null) items += "Share as ZIP" to { Export.shareZip(a, file, Recorder.meta(file)?.apps?.joinToString("") { Export.appInfo(it) } ?: "") }
        else items += "Share as text" to { Export.shareText(a, "sift-${Clock.file(System.currentTimeMillis())}.txt", all.joinToString("\n") { it.export() }) }
        ui.pick(title, items.map { it.first }) { items[it].second() }
    }

    companion object {
        const val MAX = 200_000
        private val LINE = Regex("""^(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d{3})\s+(\S+)\s+(\d+)\s+(\d+) ([VDIWEF]) (.*?): (.*)$""")
        fun load(f: File): List<LogLine> {
            val out = ArrayDeque<LogLine>(); val c = java.util.Calendar.getInstance().apply { timeInMillis = f.lastModified() }; var id = 0L
            f.forEachLine { s ->
                val m = LINE.find(s)?.groupValues ?: return@forEachLine
                c.set(java.util.Calendar.MONTH, m[1].toInt() - 1); c.set(java.util.Calendar.DAY_OF_MONTH, m[2].toInt()); c.set(java.util.Calendar.HOUR_OF_DAY, m[3].toInt())
                c.set(java.util.Calendar.MINUTE, m[4].toInt()); c.set(java.util.Calendar.SECOND, m[5].toInt()); c.set(java.util.Calendar.MILLISECOND, m[6].toInt())
                out += LogLine(++id, c.timeInMillis, 0, Levels.LETTERS.indexOf(m[10]) + 2, m[8].toInt(), m[9].toInt(), m[7].toIntOrNull() ?: 0, m[11], m[12])
                if (out.size > MAX) out.removeFirst()
            }
            return out.toList()
        }
    }
}

/** When it was busy, where errors came and where you left a mark. Touch it to go there. */
class Timeline(private val ui: Ui, private val go: (Long) -> Unit) : View(ui.a) {
    private var from = 0L; private var span = 0L
    private val n = IntArray(BARS); private val bad = BooleanArray(BARS); private val marks = ArrayList<Long>()
    private var at = -1f
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    init { contentDescription = "Timeline. Touch to jump." }

    fun set(l: List<LogLine>) {
        n.fill(0); bad.fill(false); marks.clear(); at = -1f
        from = l.firstOrNull()?.time ?: 0; span = (l.lastOrNull()?.time ?: 0) - from
        visibility = if (l.size < 50 || span < 3000) GONE else VISIBLE
        if (visibility == GONE) return
        for (x in l) {
            val i = ((x.time - from) * BARS / (span + 1)).toInt().coerceIn(0, BARS - 1)
            n[i]++; if (x.prio >= 6) bad[i] = true
            if (x.tag == Recorder.MARK) marks += x.time
        }
        invalidate()
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val w = width.toFloat() / BARS; val h = height - ui.dp(8).toFloat(); val most = Math.sqrt((n.maxOrNull() ?: 1).toDouble().coerceAtLeast(1.0)); val r = ui.dp(1).toFloat()
        for (i in 0 until BARS) {
            if (n[i] == 0) continue
            paint.color = if (bad[i]) ui.tint(ui.red, 0xB0) else ui.tint(ui.dim, 0x66)
            // The square root keeps quiet moments visible next to a storm.
            val t = maxOf(ui.dp(2).toFloat(), (h * Math.sqrt(n[i].toDouble()) / most).toFloat())
            c.drawRoundRect(i * w + r / 2, height - t, (i + 1) * w - r / 2, height.toFloat(), r, r, paint)
        }
        paint.color = ui.accent
        for (m in marks) c.drawCircle(((m - from).toFloat() / span * width).coerceIn(ui.dp(3).toFloat(), width - ui.dp(3).toFloat()), ui.dp(3).toFloat(), ui.dp(3).toFloat(), paint)
        if (at >= 0) c.drawRect(at - r / 2, ui.dp(7).toFloat(), at + r / 2, height.toFloat(), paint)
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN || e.actionMasked == android.view.MotionEvent.ACTION_MOVE) { at = e.x.coerceIn(0f, width.toFloat()); go(from + (span * (at / width)).toLong()); invalidate() }
        return true
    }
    companion object { private const val BARS = 72 }
}

class FiltersPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    override fun build() = scroll("Filters", "Lines must match one “show” filter, and no “hide” filter.", actions = listOf(
        ui.button(R.drawable.ic_plus, "New filter") { a.push(FilterPage(a, Filter(System.nanoTime()))) }, ui.button(R.drawable.ic_more, "More") { menu() })) { body = ui.column(); it.addView(body) }
    override fun shown() = fill()

    private fun fill() {
        view; body.removeAllViews()
        val all = Filters.all()
        if (all.isEmpty()) { body.addView(ui.nothing(R.drawable.ic_filter, "No filters yet.\nTap + to make one, or tap a log line and choose Filter.")); return }
        for ((show, title) in listOf(true to "Show", false to "Hide")) {
            val part = all.filter { it.including == show }.ifEmpty { null } ?: continue
            val g = ui.group(body, title)
            part.forEach { f ->
                val t = Toggle(ui, f.enabled).apply { layoutParams = ui.lp(48, 28); isClickable = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES; contentDescription = "On or off" }
                t.setOnClickListener { t.flip(); Filters.put(f.copy(enabled = t.on)) }
                ui.row(g, f.name.ifEmpty { "Untitled" }, f.summary(), end = t) { a.push(FilterPage(a, Filters.all().first { it.id == f.id })) }
            }
        }
    }

    private fun menu() = ui.pick("Filters", listOf("Import from a file", "Export to a file", "Delete all")) {
        when (it) {
            0 -> a.choose { u -> work({ Filters.parse(a.contentResolver.openInputStream(u)!!.use { s -> s.reader().readText() }) }) { l ->
                Filters.save(Filters.all() + l.mapIndexed { i, f -> f.copy(id = System.nanoTime() + i) }); fill(); toast("${l.size} added") } }
            1 -> a.create("sift-filters.json", "application/json") { u -> work({ a.contentResolver.openOutputStream(u)!!.use { o -> o.write(Filters.json(Filters.all()).toByteArray()) } }) { toast("Saved") } }
            2 -> ui.confirm("Delete all filters?", "They can not be brought back.", "Delete") { Filters.save(emptyList()); fill() }
        }
    }
}

class FilterPage(a: MainActivity, private val start: Filter) : Page(a) {
    private var f = start
    override fun build(): View {
        val known = Filters.all().any { it.id == start.id }
        val actions = ArrayList<View>()
        if (known) actions += ui.button(R.drawable.ic_trash, "Delete") { ui.confirm("Delete this filter?", "It can not be brought back.", "Delete") { Filters.remove(f.id); f = start; a.pop() } }
        return scroll(if (known) "Edit filter" else "New filter", "Leave a field empty to ignore it.", actions = actions) { c ->
            fun field(label: String, value: String, number: Boolean = false, set: (String) -> Unit) {
                c.addView(ui.label(label, 13, ui.dim).apply { setPadding(ui.dp(28), ui.dp(14), ui.dp(28), ui.dp(6)) })
                c.addView(ui.input("Any", value, if (number) android.text.InputType.TYPE_CLASS_NUMBER else android.text.InputType.TYPE_CLASS_TEXT).apply { isSingleLine = true; onText { set(it.trim()) } }, ui.lp(-1, -2, 0f, 14, 0, 14))
            }
            field("Name", f.name) { f = f.copy(name = it) }
            val mode = ui.column(14, 14, 14, 0); c.addView(mode)
            fun modes() { mode.removeAllViews(); mode.addView(ui.line().apply {
                addView(ui.chip("Show matching", f.including) { f = f.copy(including = true); modes() }); addView(ui.chip("Hide matching", !f.including, ui.red) { f = f.copy(including = false); modes() }) }) }
            modes()
            c.addView(ui.label("Levels", 13, ui.dim).apply { setPadding(ui.dp(28), ui.dp(16), ui.dp(28), ui.dp(6)) })
            val lv = FrameLayout(a); c.addView(lv)
            fun levels() { lv.removeAllViews(); lv.addView(ui.chips(*Levels.NAMES.mapIndexed { i, n -> val p = i + 2; ui.chip(n, p in f.levels, ui.level(p)) { f = f.copy(levels = if (p in f.levels) f.levels - p else f.levels + p); levels() } }.toTypedArray())) }
            levels()
            val g = ui.group(c, "App")
            lateinit var app: View
            app = ui.row(g, if (f.pkg.isEmpty()) "Any app" else Names.label(f.pkg), f.pkg, end = ui.go()) {
                pickApp(a, "Any app") { p -> f = f.copy(pkg = p); app.findViewWithTag<TextView>("title").text = if (p.isEmpty()) "Any app" else Names.label(p); app.setSub(p) }
            }
            field("Tag", f.tag) { f = f.copy(tag = it) }
            field("Message contains", f.content) { f = f.copy(content = it) }
            field("UID", f.uid, true) { f = f.copy(uid = it) }
            field("Process ID", f.pid, true) { f = f.copy(pid = it) }
            field("Thread ID", f.tid, true) { f = f.copy(tid = it) }
            val o = ui.group(c)
            ui.toggle(o, "Regular expressions", "For tag and message", f.regex) { f = f.copy(regex = it) }
            ui.toggle(o, "Match upper and lower case", null, f.caseSensitive) { f = f.copy(caseSensitive = it) }
            c.addView(ui.pill("Save filter") { save() }, ui.lp(-1, 50, 0f, 14, 18, 14, 0))
        }
    }

    private fun save() {
        if (f.isEmpty) { toast("Fill in at least one field"); return }
        if (f.regex) for (r in listOf(f.tag, f.content)) runCatching { java.util.regex.Pattern.compile(r) }.onFailure { toast("Regular expression: ${it.message?.lines()?.first()}"); return }
        Filters.put(f); a.pop()
    }

    override fun back(): Boolean {
        if (f == start) return false
        ui.confirm("Leave without saving?", "Your changes to this filter will be lost.", "Leave") { a.pop() }
        return true
    }
}

fun pickApp(a: MainActivity, none: String?, done: (String) -> Unit) = a.withApps { showApps(a, none, done) }

private class AppItem(val pkg: String, val name: String, val info: android.content.pm.ApplicationInfo)

private fun showApps(a: MainActivity, none: String?, done: (String) -> Unit) {
    val ui = a.ui; val pm = a.packageManager
    ui.sheet("Choose an app") { p, d ->
        var apps = emptyList<AppItem>(); val shown = ArrayList<AppItem>(); var query = ""
        val icons = HashMap<String, android.graphics.drawable.Drawable>()
        val ad = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = shown.size
            override fun onCreateViewHolder(v: ViewGroup, t: Int): RecyclerView.ViewHolder {
                val box = FrameLayout(a).apply { layoutParams = RecyclerView.LayoutParams(-1, -2) }
                ui.row(box, "", " ", android.widget.ImageView(a).apply { tag = "icon"; layoutParams = ui.lp(38, 38) }) {}.layoutParams = FrameLayout.LayoutParams(-1, -2)
                return object : RecyclerView.ViewHolder(box) {}
            }
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                val x = shown[i]; val r = (h.itemView as ViewGroup).getChildAt(0)
                r.findViewWithTag<TextView>("title").text = x.name; r.setSub(x.pkg)
                r.setOnClickListener { d.dismiss(); done(x.pkg) }
                val icon = r.findViewWithTag<android.widget.ImageView>("icon")
                icon.setImageDrawable(icons[x.pkg]); icon.contentDescription = null
                h.itemView.tag = x.pkg
                // Icons take a while to read: not while a finger is scrolling.
                if (x.pkg !in icons) work({ x.info.loadIcon(pm) }) { icons[x.pkg] = it; if (h.itemView.tag == x.pkg) icon.setImageDrawable(it) }
            }
        }
        fun fill() { shown.clear(); apps.filterTo(shown) { it.pkg.contains(query, true) || it.name.contains(query, true) }; ad.notifyDataSetChanged() }
        p.addView(ui.input("Search apps").apply { isSingleLine = true; onText { query = it.trim(); fill() } }, ui.lp(-1, -2, 0f, 14, 8, 14, 6))
        val top = ui.column(); p.addView(top)
        if (none != null) ui.row(top, none) { d.dismiss(); done("") }
        val list = RecyclerView(a).apply { layoutManager = LinearLayoutManager(a); adapter = ad }
        val wait = Loading(ui, Loading.Kind.ROWS, 9)
        p.addView(FrameLayout(a).apply { addView(list, FrameLayout.LayoutParams(-1, -1)); addView(wait, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(-1, (a.resources.displayMetrics.heightPixels * .55).toInt()))
        work({
            // Apps you can open come first, parts of the system after them.
            val open = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).mapTo(HashSet()) { it.activityInfo.packageName }
            pm.getInstalledApplications(0).map { AppItem(it.packageName, pm.getApplicationLabel(it).toString(), it) }.sortedWith(compareBy({ it.pkg !in open }, { it.name.lowercase() }))
        }) {
            apps = it; wait.visibility = View.GONE; fill(); list.appear()
            if (apps.size < 5) ui.row(top, "Only a few apps here?", "Allow \"Get installed apps\" for Sift in the phone's settings", ui.icon(R.drawable.ic_app, ui.amber), ui.go()) { d.dismiss(); appInfo(a, BuildConfig.APPLICATION_ID) }
        }
    }
}
