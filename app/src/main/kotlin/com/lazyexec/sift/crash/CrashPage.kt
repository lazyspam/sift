package com.lazyexec.sift.crash

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.ai.Ai
import com.lazyexec.sift.ai.AiPage
import com.lazyexec.sift.ai.AiSettingsPage
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Export
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.str
import com.lazyexec.sift.logs.Buffers
import com.lazyexec.sift.logs.LogLine
import com.lazyexec.sift.record.Plan
import com.lazyexec.sift.record.RecordingPage
import com.lazyexec.sift.record.recordSheet
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.appInfo
import com.lazyexec.sift.ui.tile
import com.lazyexec.sift.work

class CrashPage(a: MainActivity, private val c: Crash) : Page(a) {
    private var text = ""
    private var short: Trace? = null
    private var full = false
    private val rows = ArrayList<TraceRow>()
    private val top by lazy { ui.column() }
    private val list =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = rows.size + 1

            override fun getItemViewType(i: Int) = if (i == 0) 0 else 1

            override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
                val v =
                    if (t == 0) top
                    else
                        ui.label("", Prefs.textSize).apply {
                            typeface = Typeface.MONOSPACE
                            breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
                            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                        }
                v.layoutParams =
                    RecyclerView.LayoutParams(-1, -2).apply {
                        if (t == 1) {
                            leftMargin = ui.dp(14)
                            rightMargin = ui.dp(14)
                        }
                    }
                return object : RecyclerView.ViewHolder(v) {}
            }

            override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                if (i > 0) bind(h.itemView as TextView, i - 1)
            }
        }

    private fun bind(v: TextView, i: Int) {
        val r = rows[i]
        val fold = r.kind == TraceRow.Kind.FOLD
        val first = i == 0
        val last = i == rows.size - 1
        val s = (if (fold || full) r.text else r.text.removePrefix("at ")).take(4_000)
        // Rows of code hang in a little, so where one ends and the next starts stays clear when they wrap.
        v.text =
            if (fold) s
            else
                SpannableStringBuilder(s).apply {
                    setSpan(
                        android.text.style.LeadingMarginSpan.Standard(
                            0,
                            ui.dp(if (r.kind == TraceRow.Kind.HEAD) 0 else 14),
                        ),
                        0,
                        length,
                        Spanned.SPAN_INCLUSIVE_INCLUSIVE,
                    )
                }
        v.setTextColor(
            when (r.kind) {
                TraceRow.Kind.HEAD -> ui.red
                TraceRow.Kind.OWN -> ui.text
                TraceRow.Kind.FOLD -> ui.accent
                TraceRow.Kind.PLAIN -> if (c.type == CrashType.ANR || full) ui.text else ui.dim
            }
        )
        v.typeface =
            if (r.kind == TraceRow.Kind.HEAD || r.kind == TraceRow.Kind.OWN)
                Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            else Typeface.MONOSPACE
        val y = if (fold) 9 else 4
        v.setPadding(ui.dp(16), ui.dp(if (first) 14 else y), ui.dp(16), ui.dp(if (last) 14 else y))
        val k = ui.dp(18).toFloat()
        val t = if (first) k else 0f
        val b = if (last) k else 0f
        v.background = ui.ripple(ui.round(ui.card, 0).corners(t, t, b, b))
        v.setOnClickListener(
            if (!fold) null
            else
                View.OnClickListener {
                    val at = rows.indexOf(r)
                    if (at < 0) return@OnClickListener
                    rows.removeAt(at)
                    rows.addAll(at, r.more.map { TraceRow(TraceRow.Kind.PLAIN, it.trim()) })
                    list.notifyDataSetChanged()
                }
        )
        v.isClickable = fold
        v.setOnLongClickListener {
            ui.copy(if (fold) r.more.joinToString("\n") else r.text)
            true
        }
    }

    override fun build(): View {
        val col = ui.column()
        col.setBackgroundColor(ui.bg)
        col.addView(
            header(
                Names.label(c.pkg),
                actions =
                    listOf(
                        ui.button(R.drawable.ic_copy, str(R.string.copy)) { ui.copy(text) },
                        ui.button(R.drawable.ic_share, str(R.string.share)) {
                            ui.pick(
                                str(R.string.share),
                                listOf(str(R.string.crash_as_text), str(R.string.crash_as_zip)),
                            ) {
                                if (it == 0) Export.shareText(a, "${c.pkg}-crash.txt", text)
                                else Export.shareZip(a, c.file, Export.appInfo(c.pkg), c.before)
                            }
                        },
                        ui.button(R.drawable.ic_more, str(R.string.more)) { menu() },
                    ),
            )
        )
        val r =
            RecyclerView(a).apply {
                layoutManager = LinearLayoutManager(a)
                adapter = list
                itemAnimator = null
                clipToPadding = false
                a.insets(this) { _, b -> setPadding(0, 0, 0, b + ui.dp(24)) }
            }
        col.addView(r, LinearLayout.LayoutParams(-1, 0, 1f))
        a.insets(col) { t, _ -> col.setPadding(0, t, 0, 0) }
        head()
        work({
            val s = c.file.readText()
            s to trace(c.type, c.pkg, s)
        }) { (s, t) ->
            text = s
            short = t
            head()
            show()
        }
        return col
    }

    private fun show() {
        rows.clear()
        if (full) text.lines().mapTo(rows) { TraceRow(TraceRow.Kind.PLAIN, it.replace("\t", "")) }
        else short?.let { rows += it.rows }
        list.notifyDataSetChanged()
    }

    /** What happened, in words, before the report itself. */
    private fun head() {
        top.removeAllViews()
        val card = ui.group(top)
        val color = if (c.type == CrashType.ANR) ui.amber else ui.red
        ui.row(card, c.problem.name, c.problem.why.take(300), ui.badge(crashIcon(c.type), color))
        meaning(c.type, c.title)?.let {
            card.addView(
                ui.label(it, 14).apply {
                    setLineSpacing(0f, 1.1f)
                    background = ui.round(ui.tint(color, 0x14), 12)
                    setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
                },
                ui.lp(-1, -2, 0f, 12, 2, 12, 8),
            )
        }
        fun fact(k: String, v: String, f: (() -> Unit)? = null) =
            card.addView(
                ui.line(16, 6, 16, 6).apply {
                    addView(ui.label(k, 13, ui.dim), ui.lp(84, -2))
                    addView(
                        ui.label(v, 13, if (f == null) ui.text else ui.accent).apply {
                            if (f != null) paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                        },
                        ui.lp(0, -2, 1f),
                    )
                    if (f != null) {
                        background = ui.ripple()
                        setOnClickListener { f() }
                    }
                }
            )
        fact(str(R.string.fact_when), Clock.near(c.time, seconds = true))
        short?.where?.let { fact(str(R.string.fact_where), it) }
        short?.thread?.let {
            fact(str(R.string.fact_thread), if (it == "main") str(R.string.crash_main_thread) else it)
        }
        val same = Crashes.all().count { it.pkg == c.pkg && it.type == c.type && it.problem.key == c.problem.key }
        if (same > 1) fact(str(R.string.fact_happened), many(R.plurals.times, same))
        card.addView(View(a), ui.lp(1, 8))

        top.addView(
            ui.line(14, 10, 14, 0).apply {
                tile(ui, this, R.drawable.ic_ai, str(R.string.explain), true, ::explain)
                if (c.before.exists())
                    tile(ui, this, R.drawable.ic_past, str(R.string.crash_before)) {
                        a.push(
                            RecordingPage(a, str(R.string.crash_before_title), null) { RecordingPage.load(c.before) }
                        )
                    }
                a.packageManager.getLaunchIntentForPackage(c.pkg)?.let { i ->
                    tile(ui, this, R.drawable.ic_record, str(R.string.record)) {
                        recordSheet(a, Plan(listOf(c.pkg), stopOnCrash = true, launch = true))
                    }
                    tile(ui, this, R.drawable.ic_launch, str(R.string.open)) { a.startActivity(i) }
                }
            }
        )
        top.addView(
            ui.line(28, 16, 18, 4).apply {
                addView(ui.label(str(R.string.crash_report), 13, ui.dim), ui.lp(0, -2, 1f))
                if (short?.rows?.any { it.kind == TraceRow.Kind.FOLD } == true)
                    addView(
                        ui.label(
                                if (full) str(R.string.crash_shorten) else str(R.string.crash_show_all),
                                13,
                                ui.accent,
                                true,
                            )
                            .apply {
                                gravity = Gravity.CENTER
                                minHeight = ui.dp(36)
                                setPadding(ui.dp(10), 0, ui.dp(10), 0)
                                background = ui.ripple(null, 18)
                                setOnClickListener {
                                    full = !full
                                    head()
                                    show()
                                }
                            }
                    )
            }
        )
    }

    private fun explain() {
        if (!Ai.ready()) a.push(AiSettingsPage(a))
        else
            work({ if (c.before.exists()) RecordingPage.load(c.before).takeLast(300) else emptyList() }) { b ->
                a.push(
                    AiPage(
                        a,
                        b +
                            text.lines().mapIndexed { i, s ->
                                LogLine(
                                    -1L - i,
                                    c.time,
                                    Buffers.CRASH,
                                    6,
                                    0,
                                    0,
                                    0,
                                    if (c.type == CrashType.JAVA) "AndroidRuntime" else "crash",
                                    s,
                                )
                            },
                        str(R.string.crash_ask, Names.label(c.pkg), c.pkg),
                        str(R.string.crash_of, Names.label(c.pkg)),
                    )
                )
            }
    }

    private fun menu() {
        val muted = c.pkg in Prefs.muted
        ui.pick(
            Names.label(c.pkg),
            listOf(
                if (muted) str(R.string.crash_watch_app) else str(R.string.crash_ignore_app),
                str(R.string.app_info),
                str(R.string.delete),
            ),
        ) {
            when (it) {
                0 -> {
                    Prefs.muted = if (muted) Prefs.muted - c.pkg else Prefs.muted + c.pkg
                    toast(if (muted) str(R.string.crash_watching) else str(R.string.ignored))
                }
                1 -> appInfo(a, c.pkg)
                2 -> {
                    Crashes.remove(setOf(c.id))
                    a.pop()
                }
            }
        }
    }
}
