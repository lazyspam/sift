package com.lazyexec.sift

import android.graphics.Typeface
import android.text.InputType
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Where every question starts: what should the AI look at? */
class AskPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    private var on = false
    private var busy = false

    override fun build() = scroll("Ask AI", ABOUT, actions = listOf(ui.button(R.drawable.ic_settings, "AI settings") { a.push(AiSettingsPage(a)) })) { body = ui.column(); it.addView(body) }
    override fun shown() { view; on = true; busy = false; view.setSub(ABOUT); if (Prefs.access != Access.NONE) Live.hold("ask"); fill() }
    override fun hidden() { on = false; Live.release("ask") }

    private fun fill() {
        body.removeAllViews()
        if (!Ai.ready()) {
            ui.row(ui.group(body), "Add your AI key first", "Claude, OpenAI, Gemini or your own server", ui.badge(R.drawable.ic_ai, ui.amber), ui.go()) { a.push(AiSettingsPage(a)) }
        } else usage(a, ui.group(body), false) { a.push(AiSettingsPage(a)) }

        val g = ui.group(body, "Look at")
        fun way(icon: Int, name: String, about: String, go: () -> Unit) = ui.row(g, name, about, ui.icon(icon, ui.accent), ui.go()) { if (Prefs.access == Access.NONE) a.push(SetupPage(a)) else go() }
        way(R.drawable.ic_past, "The last 2 minutes", "Something just went wrong") { recent(2, "Last 2 minutes", "Something just went wrong on my phone. What happened in these logs?") }
        way(R.drawable.ic_app, "One app", "What it did in the last 30 minutes") { pickApp(a, null) { p -> recent(30, Names.label(p), "What was ${Names.label(p)} ($p) doing? Is anything wrong with it?", p) } }
        Crashes.all().firstOrNull()?.let { c -> way(R.drawable.ic_crash, "The latest crash", "${Names.label(c.pkg)}, ${Clock.short(c.time)}") { a.push(CrashPage(a, c)) } }
        way(R.drawable.ic_timer, "Why is my phone slow or hot?", "Reads the last 30 minutes") { recent(30, "Slow or hot", "My phone feels slow or hot. Do these logs show which app or part is causing it?") }
        way(R.drawable.ic_ok, "General check", "Reads the last 10 minutes") { recent(10, "General check", "Sum up what happened on my phone in these logs. Is anything wrong?") }
        way(R.drawable.ic_logs, "What Logs shows now", "With your search, level and filters") { Live.snapshot(true) { if (it.isEmpty()) toast("The list is empty") else a.push(AiPage(a, it, about = "From the Logs screen")) } }

        val old = ui.column(); body.addView(old)
        work({ Answers.ids().take(20).mapNotNull(Answers::load) }) { l ->
            if (l.isEmpty()) return@work
            val o = ui.group(old, "Earlier answers")
            l.forEach { x -> ui.row(o, x.about, "${Clock.short(x.id)}\n${x.turns.getOrElse(1) { "" }.replace("**", "").replace(Regex("\\s+"), " ").take(70)}", ui.badge(R.drawable.ic_chat), ui.go()) { a.push(AiPage(a, x)) } }
        }
    }

    private fun recent(minutes: Int, about: String, question: String, pkg: String? = null) {
        if (busy) return
        busy = true; view.setSub("Reading the log…")
        work({ runCatching { Recorder.past(minutes, pkg) } }) { r ->
            busy = false; view.setSub(ABOUT)
            if (!on) return@work
            r.onFailure { toast(it.message ?: "Could not read the log") }.onSuccess { l ->
                if (l.isEmpty()) toast(if (pkg == null) "Nothing was logged in that time" else "${Names.label(pkg)} wrote nothing in that time") else a.push(AiPage(a, l, question, about)) }
        }
    }

    private companion object { const val ABOUT = "You see what will be sent before anything leaves the phone." }
}

/** A talk about one piece of log. */
class AiPage private constructor(a: MainActivity, private val lines: List<LogLine>, private val first: String, private val about: String, private val old: Answer?) : Page(a) {
    constructor(a: MainActivity, lines: List<LogLine>, question: String = "What do these logs mean? Is anything wrong?", about: String = "Logs") : this(a, lines, question, about, null)
    constructor(a: MainActivity, old: Answer) : this(a, emptyList(), "", old.about, old)

    private val id = old?.id ?: System.currentTimeMillis()
    private val turns = ArrayList(old?.turns.orEmpty())
    private var tokens = old?.tokens ?: 0
    private var log = old?.log
    private var refs: Map<Int, LogLine> = emptyMap()
    private lateinit var talk: LinearLayout
    private lateinit var page: ScrollView
    private lateinit var chips: LinearLayout
    private lateinit var field: EditText
    private lateinit var send: ImageView
    private lateinit var info: View
    private lateinit var down: ImageView
    private var start: View? = null
    private var retry: View? = null
    private var failed: View? = null
    /** Where the last question starts, so asking it again can take it away. */
    private var last = 0
    private var busy = false
    /** The question that is moving to the top while its answer grows. A finger on the page lets go of it. */
    private var follow: View? = null
    @Volatile private var stopped = false
    private val text = ChatText(ui, { line(it) != null }, ::showLine)

    /** Who is answering, with a light that breathes while they think. */
    private inner class Head(by: String) {
        val label = ui.label(by, 13, ui.dim)
        private val icon = ui.icon(R.drawable.ic_ai, ui.accent, 20)
        private var breath: android.animation.Animator? = null
        val view = ui.line(20, 20, 20, 0).apply { addView(icon.apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(8) }); addView(label, ui.lp(0, -2, 1f)) }
        private val since = android.os.SystemClock.uptimeMillis()
        private val tick = object : Runnable { override fun run() {
            val s = (android.os.SystemClock.uptimeMillis() - since) / 1000
            label.text = if (s < 2) "Reading ${plural(log!!.count { it == '\n' }, "line")}…" else if (s < 6) "Thinking…" else "Thinking… $s s"
            main.postDelayed(this, 1000)
        } }
        fun think() {
            tick.run()
            breath = android.animation.ObjectAnimator.ofPropertyValuesHolder(icon, android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, .78f), android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, .78f), android.animation.PropertyValuesHolder.ofFloat(View.ALPHA, 1f, .5f))
                .apply { duration = 700; repeatMode = android.animation.ValueAnimator.REVERSE; repeatCount = -1; start() }
        }
        fun write(by: String) { main.removeCallbacks(tick); label.text = by }
        fun rest() { main.removeCallbacks(tick); breath?.cancel(); icon.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200).start() }
    }

    @Suppress("ClickableViewAccessibility")
    override fun build(): View {
        talk = ui.column(0, 0, 0, 20); chips = ui.column()
        info = ui.row(ui.group(talk), if (old == null) "What will be sent" else "What was sent", if (old == null) "Preparing…" else "${log!!.count { it == '\n' }} lines, personal details hidden", ui.icon(R.drawable.ic_logs, ui.accent), ui.go()) {
            log?.let { a.push(TextPage(a, "What the AI reads", "Personal details are replaced with <…>", it)) } }
        page = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false; addView(talk)
            setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_MOVE) follow = null; false }
            setOnScrollChangeListener { _, _, _, _, _ -> more() }
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> more() }
        }
        talk.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> keepUp(); more() }
        turns.forEachIndexed { i, t -> if (i % 2 == 0) { last = talk.childCount; question(t) } else { talk.addView(Head(old!!.by).view); answer().text = text.draw(t, false); evidence(t); footer(t, if (i == turns.size - 1) "%,d tokens in all".format(tokens) else "", i == turns.size - 1) } }

        field = ui.input(if (old == null) "Ask about these lines" else "Ask more", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES).apply { maxLines = 5; background = null; gravity = Gravity.CENTER_VERTICAL; minHeight = ui.dp(48); minimumHeight = ui.dp(48); setPadding(ui.dp(16), ui.dp(10), ui.dp(8), ui.dp(10)); onText { sendState() } }
        send = ui.button(R.drawable.ic_send, "Ask") { v ->
            if (busy) { v.tick(); stopped = true; v.contentDescription = "Stopping" } else if (field.text.isNotBlank()) ask(field.text.toString().trim()) }.apply { setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9)) }
        down = ui.button(R.drawable.ic_down, "Go to the end", ui.accent, true) { follow = null; page.smoothScrollTo(0, talk.height) }.apply { elevation = ui.dp(4).toFloat(); visibility = View.INVISIBLE } // never GONE: it is switched on during a layout, which would leave it without a size
        if (old == null) starters() else suggest()
        sendState(false)
        return ui.column().apply {
            setBackgroundColor(ui.bg)
            addView(header("Ask AI", about, actions = listOf(ui.button(R.drawable.ic_more, "More") { menu() })))
            addView(FrameLayout(a).apply { addView(page, FrameLayout.LayoutParams(-1, -1)); addView(down, FrameLayout.LayoutParams(ui.dp(42), ui.dp(42), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, ui.dp(16), ui.dp(12)) }) }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(chips)
            addView(ui.line(0, 0, 5, 0).apply { gravity = Gravity.BOTTOM; background = ui.round(ui.card, 24); addView(field, ui.lp(0, -2, 1f)); addView(send, ui.lp(38, 38, 0f, 0, 5, 0, 5)) }, ui.lp(-1, -2, 0f, 14, 6, 14, 8))
            a.insets(this) { t, b -> setPadding(0, t, 0, b) }
        }.also {
            if (old == null) work({ Digest.of(lines, 45_000, Names::of, Clock::time) }) { d ->
                log = d.text; refs = d.refs; sendState()
                info.setSub("%,d of %,d lines, about %,d tokens".format(d.shown, d.total, d.tokens) + if (d.hidden > 0) "\n${plural(d.hidden, "personal detail")} hidden" else "")
            }
        }
    }

    /** Before the first question: a few to start with, one tap each. */
    private fun starters() {
        val g = ui.column(14, 34, 14, 0)
        g.addView(ui.badge(R.drawable.ic_ai, ui.accent).apply { background = ui.round(ui.tint(ui.accent, 0x1F), 18); setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14)) }, ui.lp(56, 56).apply { gravity = Gravity.CENTER_HORIZONTAL })
        g.addView(ui.label("What do you want to know?", 18, ui.text, true).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(14), 0, ui.dp(16)) }, LinearLayout.LayoutParams(-1, -2))
        (listOf(first) + listOf("What went wrong, and why?", "Which app causes the most trouble?", "Is any of this dangerous?")).distinct().take(4).forEachIndexed { i, s ->
            g.addView(ui.line(16, 12, 14, 12).apply {
                background = ui.ripple(ui.round(if (i == 0) ui.tint(ui.accent, if (ui.dark) 0x33 else 0x1A) else ui.card, 16)); dip(); setOnClickListener { ask(s) }
                addView(ui.label(s, 14, if (i == 0) ui.accent else ui.text), ui.lp(0, -2, 1f)); addView(ui.icon(R.drawable.ic_go, if (i == 0) ui.accent else ui.dim, 16), ui.lp(16, 16, 0f, 10))
                appear(80L + 45 * i)
            }, ui.lp(-1, -2, 0f, 0, 0, 0, 8))
        }
        start = g; talk.addView(g, LinearLayout.LayoutParams(-1, -2))
    }

    private fun sendState(move: Boolean = true) {
        if (!::send.isInitialized) return
        val on = busy || log != null && field.text.isNotBlank()
        if (send.tag == (busy to on)) return
        val turned = (send.tag as? Pair<*, *>)?.first != busy
        send.tag = busy to on
        send.setImageResource(if (busy) R.drawable.ic_stop else R.drawable.ic_send); send.contentDescription = if (busy) "Stop" else "Ask"
        send.imageTintList = android.content.res.ColorStateList.valueOf(if (!on) ui.dim else if (ui.dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        send.background = ui.ripple(ui.round(if (on) ui.accent else ui.field, 19))
        if (move) { send.scaleX = if (turned) .6f else .85f; send.scaleY = send.scaleX; send.rotation = if (turned) -40f else 0f
            send.animate().scaleX(1f).scaleY(1f).rotation(0f).setDuration(280).setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start() }
    }

    /** The new question glides to the top and stays there, so the answer is read from its start. */
    private fun keepUp() { val q = follow ?: return; page.post { if (follow === q) page.smoothScrollTo(0, minOf(q.top - ui.dp(10), talk.height - page.height).coerceAtLeast(0)) } }

    private fun more() {
        val show = talk.height - page.height - page.scrollY > ui.dp(90)
        if (show == (down.tag == true)) return
        down.tag = show; down.animate().cancel()
        if (show) { if (down.visibility != View.VISIBLE) { down.visibility = View.VISIBLE; down.alpha = 0f; down.scaleX = .7f; down.scaleY = .7f }; down.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(EASE).withEndAction(null).start() }
        else down.animate().alpha(0f).scaleX(.7f).scaleY(.7f).setDuration(150).withEndAction { down.visibility = View.INVISIBLE }.start()
    }

    private fun menu() {
        val items = arrayListOf<Pair<String, () -> Unit>>("AI settings" to { a.push(AiSettingsPage(a)) })
        if (turns.size > 1) {
            items.add(0, "Copy everything" to { ui.copy(plain()) }); items.add(1, "Share" to { Export.shareText(a, "sift-answer.txt", plain()) })
            items += "Delete this talk" to { ui.confirm("Delete this talk?", "It can not be brought back.", "Delete") { Answers.remove(id); a.pop() } }
        }
        ui.pick(about, items.map { it.first }) { items[it].second() }
    }
    private fun plain() = turns.mapIndexed { i, t -> if (i % 2 == 0) "> $t" else t.replace("**", "") }.joinToString("\n\n")

    private fun question(q: String) = ui.label(q, 15).apply {
        val r = ui.dp(20).toFloat(); val s = ui.dp(6).toFloat()
        background = ui.ripple(ui.round(ui.tint(ui.accent, if (ui.dark) 0x38 else 0x1F), 0).apply { cornerRadii = floatArrayOf(r, r, r, r, s, s, r, r) }); setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
        setOnLongClickListener { ui.pick("Your question", listOf("Change and ask again", "Copy")) { if (it == 0) { field.setText(q); field.setSelection(q.length); a.showKeyboard(field) } else ui.copy(q) }; true }
    }.also { talk.addView(it, ui.lp(-2, -2, 0f, 56, 20, 14).apply { gravity = Gravity.END }) }

    private fun answer() = ui.label("", 15).apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(4)); setLineSpacing(0f, 1.25f); movementMethod = LinkMovementMethod.getInstance(); highlightColor = 0 }
        .also { talk.addView(it, LinearLayout.LayoutParams(-1, -2)) }

    /** The lines an answer points at, folded away until someone wants to check. */
    private fun evidence(t: String) {
        val found = refsIn(looseRefs(t)).filter { line(it) != null }.take(20)
        if (found.isEmpty()) return
        val g = ui.group(talk).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(10) }
        val rows = ui.column(0, 0, 0, 6).apply { visibility = View.GONE }
        val arrow = ui.icon(R.drawable.ic_go, ui.dim, 16).apply { rotation = 90f }
        g.addView(ui.line(16, 0, 16, 0).apply {
            minimumHeight = ui.dp(44); background = ui.ripple()
            addView(ui.label("Based on ${plural(found.size, "line")}", 13, ui.dim), ui.lp(0, -2, 1f)); addView(arrow)
            setOnClickListener { val open = rows.visibility == View.GONE; rows.visibility = if (open) View.VISIBLE else View.GONE; follow = null
                arrow.animate().rotation(if (open) -90f else 90f).setDuration(220).setInterpolator(EASE).start(); if (open) for (i in 0 until rows.childCount) rows.getChildAt(i).appear(25L * i) }
        }, LinearLayout.LayoutParams(-1, -2))
        found.forEach { n -> rows.addView(ui.line(16, 7, 16, 7).apply {
            gravity = Gravity.TOP; background = ui.ripple(); setOnClickListener { showLine(n) }
            addView(ui.label("L$n", 12, ui.accent, true), ui.lp(44, -2)); addView(ui.label(line(n)!!.take(300), 12).apply { typeface = Typeface.MONOSPACE; maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }, ui.lp(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2)) }
        g.addView(rows, LinearLayout.LayoutParams(-1, -2))
    }

    private fun footer(t: String, about: String, newest: Boolean) = ui.line(9, 2, 20, 0).apply {
        fun small(res: Int, name: String, f: (ImageView) -> Unit) = ui.button(res, name, ui.dim) { f(it as ImageView) }.also { it.setPadding(ui.dp(11), ui.dp(11), ui.dp(11), ui.dp(11)); addView(it, ui.lp(42, 42)) }
        small(R.drawable.ic_copy, "Copy answer") { v ->
            ui.copy(t.replace("**", "")); v.tick()
            // A tick instead of the icon says it worked, right where the finger is.
            v.swap(R.drawable.ic_ok, ui.green); v.postDelayed({ v.swap(R.drawable.ic_copy, ui.dim) }, 1300)
        }
        if (newest) retry = small(R.drawable.ic_retry, "Answer again") { v ->
            if (!busy && turns.size > 1) { v.animate().rotation(360f).setDuration(350).start(); val q = turns[turns.size - 2]; turns.subList(turns.size - 2, turns.size).clear(); talk.removeViews(last, talk.childCount - last); ask(q) }
        }
        addView(ui.label(about, 12, ui.dim).apply { gravity = Gravity.END }, ui.lp(0, -2, 1f))
    }.also { talk.addView(it, LinearLayout.LayoutParams(-1, -2)) }

    private fun suggest() {
        chips.removeAllViews()
        val l = listOf("What should I do now?", "Explain it simpler", "How sure are you?", "Which app is it?").filter { it !in turns }.take(3)
        if (l.isNotEmpty()) chips.addView(ui.chips(*l.mapIndexed { i, s -> ui.chip(s, false) { ask(s) }.apply { appear(50L * i) } }.toTypedArray()))
    }

    private fun ask(q: String) {
        if (!Ai.ready()) { a.push(AiSettingsPage(a)); return }
        val sent = log ?: return
        if (busy || q.isEmpty()) return
        busy = true; stopped = false; send.tick(); info.findViewWithTag<TextView>("title").text = "What was sent"
        start?.let(talk::removeView); start = null; failed?.let { talk.removeViews(last, talk.childCount - last) }; failed = null
        retry?.visibility = View.GONE; retry = null
        last = talk.childCount
        val asked = question(q); turns += q
        asked.pivotX = 0f; asked.alpha = 0f; asked.translationY = ui.dp(36).toFloat(); asked.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(EASE).start()
        val head = Head(""); talk.addView(head.view); head.view.appear(120); head.think()
        val wait = Loading(ui, Loading.Kind.TEXT, 3); talk.addView(wait, ui.lp(-1, -2, 0f, 0, 10))
        a.hideKeyboard(); field.setText(""); field.hint = "Ask more"; chips.removeAllViews(); sendState()
        follow = asked
        val by = "${Ai.provider.label} · ${Ai.model(Ai.provider)}"; val all = turns.toList()
        val got = StringBuilder(); var view: TextView? = null; var drawing = false
        fun draw(writing: Boolean) { drawing = false; val v = view ?: answer().also { view = it; talk.removeView(wait); head.write(by); it.appear() }; v.text = text.draw(got.toString(), writing) }
        Thread({
            // Leaving the page does not stop it: the answer is paid for, and waits under Earlier answers.
            val r = runCatching { Ai.ask(sent, all) { s -> if (stopped) throw InterruptedException(); main.post { got.append(s); if (!drawing) { drawing = true; main.postDelayed({ if (drawing) draw(true) }, 50) } } } }
            main.post {
                busy = false; sendState(); head.rest()
                val e = r.exceptionOrNull()
                if (got.isEmpty() || e != null && e !is InterruptedException) {
                    drawing = false; talk.removeView(head.view); talk.removeView(wait); view?.let(talk::removeView); turns.removeAt(turns.size - 1)
                    if (turns.size > 1) suggest()
                    if (e is InterruptedException) { talk.removeView(asked); if (field.text.isEmpty()) { field.setText(q); field.setSelection(q.length) } }
                    else failed = failure(if (e is java.net.UnknownHostException) "There is no internet connection." else e?.message ?: "Something went wrong.", q)
                    return@post
                }
                draw(false); turns += got.toString(); val used = r.getOrDefault(0); tokens += used
                evidence(got.toString()); footer(got.toString(), if (r.isSuccess) "%,d tokens".format(used) else "Stopped", true).appear(); suggest(); talk.tick()
                val x = Answer(id, about, sent, turns.toList(), tokens, by); work({ Answers.save(x) })
            }
        }, "ai").start()
    }

    private fun failure(why: String, q: String) = ui.column(16, 13, 16, 8).apply {
        background = ui.round(ui.tint(ui.red, if (ui.dark) 0x26 else 0x14), 18)
        addView(ui.label("No answer", 15, ui.red, true)); addView(ui.label(why, 13).apply { setPadding(0, ui.dp(3), 0, ui.dp(4)); setTextIsSelectable(true) })
        addView(ui.line().apply {
            fun act(s: String, f: () -> Unit) = addView(ui.label(s, 14, ui.accent, true).apply { gravity = Gravity.CENTER; minHeight = ui.dp(40); setPadding(0, 0, ui.dp(24), 0); setOnClickListener { f() } })
            act("Try again") { ask(q) }; act("AI settings") { a.push(AiSettingsPage(a)) }
        })
    }.also { talk.addView(it, ui.lp(-1, -2, 0f, 14, 14, 14)); it.appear() }

    private fun showLine(n: Int) {
        refs[n]?.let { lineSheet(a, it, false, null) } ?: ui.sheet("Line $n") { p, _ -> p.addView(ui.label(line(n) ?: "", 13).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(ui.dp(28), ui.dp(8), ui.dp(28), ui.dp(16)) }) }
    }

    private fun line(n: Int): String? {
        val l = log ?: return null; val mark = "[L$n] "
        val i = if (l.startsWith(mark)) 0 else l.indexOf("\n$mark").let { if (it < 0) return null else it + 1 }
        return l.substring(i + mark.length, l.indexOf("\n[L", i).let { if (it < 0) l.length else it }).trim()
    }
}

/** Tokens used today against the limit, and with [full] the last two weeks. */
fun usage(a: MainActivity, g: LinearLayout, full: Boolean, click: (() -> Unit)? = null) {
    val ui = a.ui; val days = Ai.days(14); val now = days.last(); val limit = Ai.dailyLimit
    g.addView(ui.column(16, 13, 16, 14).apply {
        if (click != null) { background = ui.ripple(); setOnClickListener { click() } }
        addView(ui.line().apply {
            addView(ui.label("%,d tokens today".format(now.tokens), 15, ui.text, true), ui.lp(0, -2, 1f))
            addView(ui.label(plural(now.asks, "question"), 13, ui.dim))
        })
        if (limit > 0) {
            val part = (now.tokens.toFloat() / limit).coerceIn(0f, 1f)
            addView(LinearLayout(a).apply {
                background = ui.round(ui.field, 3); clipToOutline = true
                addView(View(a).apply { background = ui.round(if (part > .9f) ui.red else ui.accent, 3) }, LinearLayout.LayoutParams(0, -1, part)); addView(View(a), LinearLayout.LayoutParams(0, -1, 1f - part))
            }, ui.lp(-1, 6, 0f, 0, 10))
        }
        val sub = if (limit > 0) "%d%% of your limit of %,d a day".format(now.tokens * 100L / limit, limit) else "No daily limit"
        addView(ui.label("$sub · ${Ai.provider.label}", 12, ui.dim).apply { setPadding(0, ui.dp(7), 0, 0) })
        if (full) {
            val c = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -13) }
            val names = days.indices.map { i -> val s = "${c.get(java.util.Calendar.DAY_OF_MONTH)}"; c.add(java.util.Calendar.DAY_OF_YEAR, 1); if (i % 2 == 1) s else "" }
            addView(Bars(ui, days.map { it.tokens }, names, ui.accent), ui.lp(-1, 92, 0f, 0, 12))
            addView(ui.label("Last 14 days: %,d tokens, %s".format(days.sumOf { it.tokens }, plural(days.sumOf { it.asks }, "question")), 12, ui.dim).apply { setPadding(0, ui.dp(8), 0, 0) })
        }
    }, LinearLayout.LayoutParams(-1, -2))
}

class AiSettingsPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    override fun build() = scroll("AI", "Your own key, sent only to the provider you pick.") { body = ui.column(); it.addView(body) }
    override fun shown() { view; fill() }

    private fun fill() {
        body.removeAllViews()
        val p = Ai.provider
        val g = ui.group(body)
        ui.row(g, "Provider", null, ui.icon(R.drawable.ic_ai, ui.accent), ui.go(p.label)) { ui.pick("Provider", Provider.entries.map { it.label }, p.ordinal, listOf("Anthropic", "", "Google", "Ollama, LM Studio, OpenRouter and others")) { Ai.provider = Provider.entries[it]; fill() } }
        if (p == Provider.CUSTOM) ui.row(g, "Server address", Ai.customUrl.ifEmpty { "For example http://192.168.1.5:11434/v1" }, ui.icon(R.drawable.ic_sources, ui.accent), ui.go()) {
            ui.prompt("Server address", "https://…/v1", Ai.customUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI) { u -> if (u.isNotEmpty() && !u.startsWith("http")) toast("Start with http:// or https://") else { Ai.customUrl = u; fill() } }
        }
        ui.row(g, "API key", if (Keys.has(p)) "Saved, encrypted on this phone" else if (p == Provider.CUSTOM) "Optional" else "Not set", ui.icon(R.drawable.ic_root, ui.accent), ui.go()) {
            ui.prompt("${p.label} API key", if (Keys.has(p)) "Enter a new key, or save empty to remove" else p.keyHint, "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                "Stored encrypted. It is never put in backups or exports.") { k -> work({ Keys.set(p, k) }) { fill() } }
        }
        ui.row(g, "Model", Ai.model(p).ifEmpty { "Choose one" }, ui.icon(R.drawable.ic_chip, ui.accent), ui.go()) { v ->
            v.setSub("Getting the list from ${p.label}…")
            work({ runCatching { Ai.models(p) } }) { r ->
                v.setSub(Ai.model(p).ifEmpty { "Choose one" })
                r.onFailure { toast(it.message ?: "Could not get the list") }
                val l = r.getOrNull().orEmpty()
                if (l.isEmpty()) ui.prompt("Model", "Model name", Ai.model(p)) { Ai.setModel(p, it); fill() }
                else ui.pick("Model", l, l.indexOf(Ai.model(p))) { Ai.setModel(p, l[it]); fill() }
            }
        }
        val s = ui.group(body, "Usage")
        usage(a, s, true)
        ui.row(s, "Daily limit", "Sift stops asking when it is reached", end = ui.go(if (Ai.dailyLimit == 0) "None" else "%,d".format(Ai.dailyLimit))) {
            val v = listOf(50_000, 200_000, 1_000_000, 0)
            ui.pick("Tokens a day", v.map { if (it == 0) "No limit" else "%,d".format(it) }, v.indexOf(Ai.dailyLimit)) { Ai.dailyLimit = v[it]; fill() }
        }
        body.addView(ui.label("Nothing is sent until you ask. Emails, addresses, keys, IDs and phone numbers are hidden first, but no filter catches everything, so look at the preview when it matters. Your provider's own page shows what it really costs.", 13, ui.dim).apply { setPadding(ui.dp(28), ui.dp(16), ui.dp(28), 0) })
    }
}
