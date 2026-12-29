package com.lazyexec.sift.ai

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
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Export
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.str
import com.lazyexec.sift.logs.LogLine
import com.lazyexec.sift.logs.lineSheet
import com.lazyexec.sift.main
import com.lazyexec.sift.ui.EASE
import com.lazyexec.sift.ui.Loading
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.TextPage
import com.lazyexec.sift.ui.appear
import com.lazyexec.sift.ui.dip
import com.lazyexec.sift.ui.onText
import com.lazyexec.sift.ui.setSub
import com.lazyexec.sift.ui.swap
import com.lazyexec.sift.ui.tick
import com.lazyexec.sift.work

/** A talk about one piece of log. */
class AiPage
private constructor(
    a: MainActivity,
    private val lines: List<LogLine>,
    private val first: String,
    private val about: String,
    private val old: Answer?,
) : Page(a) {
    constructor(
        a: MainActivity,
        lines: List<LogLine>,
        question: String = str(R.string.ai_first),
        about: String = str(R.string.tab_logs),
    ) : this(a, lines, question, about, null)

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
        val view =
            ui.line(20, 20, 20, 0).apply {
                addView(icon.apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(8) })
                addView(label, ui.lp(0, -2, 1f))
            }
        private val since = android.os.SystemClock.uptimeMillis()
        private val tick =
            object : Runnable {
                override fun run() {
                    val s = (android.os.SystemClock.uptimeMillis() - since) / 1000
                    label.text =
                        if (s < 2) many(R.plurals.ai_reading, log!!.count { it == '\n' })
                        else if (s < 6) str(R.string.ai_thinking) else str(R.string.ai_thinking_for, num(s))
                    main.postDelayed(this, 1000)
                }
            }

        fun think() {
            tick.run()
            breath =
                android.animation.ObjectAnimator.ofPropertyValuesHolder(
                        icon,
                        android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, .78f),
                        android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, .78f),
                        android.animation.PropertyValuesHolder.ofFloat(View.ALPHA, 1f, .5f),
                    )
                    .apply {
                        duration = 700
                        repeatMode = android.animation.ValueAnimator.REVERSE
                        repeatCount = -1
                        start()
                    }
        }

        fun write(by: String) {
            main.removeCallbacks(tick)
            label.text = by
        }

        fun rest() {
            main.removeCallbacks(tick)
            breath?.cancel()
            icon.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200).start()
        }
    }

    @Suppress("ClickableViewAccessibility")
    override fun build(): View {
        talk = ui.column(0, 0, 0, 20)
        chips = ui.column()
        info =
            ui.row(
                ui.group(talk),
                if (old == null) str(R.string.ai_will_send) else str(R.string.ai_was_sent),
                if (old == null) str(R.string.ai_preparing)
                else many(R.plurals.ai_sent_lines, log!!.count { it == '\n' }),
                ui.icon(R.drawable.ic_logs, ui.accent),
                ui.go(),
            ) {
                log?.let { a.push(TextPage(a, str(R.string.ai_reads), str(R.string.ai_reads_about), it)) }
            }
        page =
            ScrollView(a).apply {
                isVerticalScrollBarEnabled = false
                addView(talk)
                setOnTouchListener { _, e ->
                    if (e.actionMasked == android.view.MotionEvent.ACTION_MOVE) follow = null
                    false
                }
                setOnScrollChangeListener { _, _, _, _, _ -> more() }
                addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> more() }
            }
        talk.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            keepUp()
            more()
        }
        turns.forEachIndexed { i, t ->
            if (i % 2 == 0) {
                last = talk.childCount
                question(t)
            } else {
                talk.addView(Head(old!!.by).view)
                answer().text = text.draw(t, false)
                evidence(t)
                footer(t, if (i == turns.size - 1) many(R.plurals.ai_tokens_all, tokens) else "", i == turns.size - 1)
            }
        }

        field =
            ui.input(
                    if (old == null) str(R.string.ai_ask_these) else str(R.string.ai_ask_more),
                    "",
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
                )
                .apply {
                    maxLines = 5
                    background = null
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = ui.dp(48)
                    minimumHeight = ui.dp(48)
                    setPadding(ui.dp(16), ui.dp(10), ui.dp(8), ui.dp(10))
                    onText { sendState() }
                }
        send =
            ui.button(R.drawable.ic_send, str(R.string.ask)) { v ->
                    if (busy) {
                        v.tick()
                        stopped = true
                        v.contentDescription = str(R.string.ai_stopping)
                    } else if (field.text.isNotBlank()) ask(field.text.toString().trim())
                }
                .apply { setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9)) }
        down =
            ui.button(R.drawable.ic_down, str(R.string.ai_to_end), ui.accent, true) {
                    follow = null
                    page.smoothScrollTo(0, talk.height)
                }
                .apply {
                    visibility = View.INVISIBLE
                } // never GONE: it is switched on during a layout, which would leave it without a size
        if (old == null) starters() else suggest()
        sendState(false)
        return ui.column()
            .apply {
                setBackgroundColor(ui.bg)
                addView(
                    header(
                        str(R.string.ask_ai),
                        about,
                        actions = listOf(ui.button(R.drawable.ic_more, str(R.string.more)) { menu() }),
                    )
                )
                addView(
                    FrameLayout(a).apply {
                        addView(page, FrameLayout.LayoutParams(-1, -1))
                        addView(
                            down,
                            FrameLayout.LayoutParams(ui.dp(42), ui.dp(42), Gravity.BOTTOM or Gravity.END).apply {
                                setMargins(0, 0, ui.dp(16), ui.dp(12))
                            },
                        )
                    },
                    LinearLayout.LayoutParams(-1, 0, 1f),
                )
                addView(chips)
                addView(
                    ui.line(0, 0, 5, 0).apply {
                        gravity = Gravity.BOTTOM
                        background = ui.round(ui.card, 24)
                        addView(field, ui.lp(0, -2, 1f))
                        addView(send, ui.lp(38, 38, 0f, 0, 5, 0, 5))
                    },
                    ui.lp(-1, -2, 0f, 14, 6, 14, 8),
                )
                a.insets(this) { t, b -> setPadding(0, t, 0, b) }
            }
            .also {
                if (old == null)
                    work({ Digest.of(lines, 45_000, Names::of, Clock::time) }) { d ->
                        log = d.text
                        refs = d.refs
                        sendState()
                        info.setSub(
                            many(R.plurals.ai_info, d.total, num(d.shown), num(d.tokens)) +
                                if (d.hidden > 0) "\n" + many(R.plurals.ai_hidden, d.hidden) else ""
                        )
                    }
            }
    }

    /** Before the first question: a few to start with, one tap each. */
    private fun starters() {
        val g = ui.column(14, 34, 14, 0)
        g.addView(
            ui.badge(R.drawable.ic_ai, ui.accent).apply {
                background = ui.round(ui.tint(ui.accent, 0x1F), 18)
                setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
            },
            ui.lp(56, 56).apply { gravity = Gravity.CENTER_HORIZONTAL },
        )
        g.addView(
            ui.label(str(R.string.ai_what), 18, ui.text, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, ui.dp(14), 0, ui.dp(16))
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        (listOf(first) + listOf(str(R.string.ai_q_wrong), str(R.string.ai_q_trouble), str(R.string.ai_q_danger)))
            .distinct()
            .take(4)
            .forEachIndexed { i, s ->
                g.addView(
                    ui.line(16, 12, 14, 12).apply {
                        background =
                            ui.ripple(
                                ui.round(if (i == 0) ui.tint(ui.accent, if (ui.dark) 0x33 else 0x1A) else ui.card, 16)
                            )
                        dip()
                        setOnClickListener { ask(s) }
                        addView(ui.label(s, 14, if (i == 0) ui.accent else ui.text), ui.lp(0, -2, 1f))
                        addView(ui.icon(R.drawable.ic_go, if (i == 0) ui.accent else ui.dim, 16), ui.lp(16, 16, 0f, 10))
                        appear(80L + 45 * i)
                    },
                    ui.lp(-1, -2, 0f, 0, 0, 0, 8),
                )
            }
        start = g
        talk.addView(g, LinearLayout.LayoutParams(-1, -2))
    }

    private fun sendState(move: Boolean = true) {
        if (!::send.isInitialized) return
        val on = busy || log != null && field.text.isNotBlank()
        if (send.tag == (busy to on)) return
        val turned = (send.tag as? Pair<*, *>)?.first != busy
        send.tag = busy to on
        send.setImageResource(if (busy) R.drawable.ic_stop else R.drawable.ic_send)
        send.contentDescription = if (busy) str(R.string.stop) else str(R.string.ask)
        send.imageTintList =
            android.content.res.ColorStateList.valueOf(
                if (!on) ui.dim else if (ui.dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            )
        send.background = ui.ripple(ui.round(if (on) ui.accent else ui.field, 19))
        if (move) {
            send.scaleX = if (turned) .6f else .85f
            send.scaleY = send.scaleX
            send.rotation = if (turned) -40f else 0f
            send
                .animate()
                .scaleX(1f)
                .scaleY(1f)
                .rotation(0f)
                .setDuration(280)
                .setInterpolator(android.view.animation.OvershootInterpolator(2.2f))
                .start()
        }
    }

    /** The new question glides to the top and stays there, so the answer is read from its start. */
    private fun keepUp() {
        val q = follow ?: return
        page.post {
            if (follow === q)
                page.smoothScrollTo(0, minOf(q.top - ui.dp(10), talk.height - page.height).coerceAtLeast(0))
        }
    }

    private fun more() {
        val show = talk.height - page.height - page.scrollY > ui.dp(90)
        if (show == (down.tag == true)) return
        down.tag = show
        down.animate().cancel()
        if (show) {
            if (down.visibility != View.VISIBLE) {
                down.visibility = View.VISIBLE
                down.alpha = 0f
                down.scaleX = .7f
                down.scaleY = .7f
            }
            down
                .animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200)
                .setInterpolator(EASE)
                .withEndAction(null)
                .start()
        } else
            down
                .animate()
                .alpha(0f)
                .scaleX(.7f)
                .scaleY(.7f)
                .setDuration(150)
                .withEndAction { down.visibility = View.INVISIBLE }
                .start()
    }

    private fun menu() {
        val items = arrayListOf<Pair<String, () -> Unit>>(str(R.string.ai_settings) to { a.push(AiSettingsPage(a)) })
        if (turns.size > 1) {
            items.add(0, str(R.string.ai_copy_all) to { ui.copy(plain()) })
            items.add(1, str(R.string.share) to { Export.shareText(a, "sift-answer.txt", plain()) })
            items +=
                str(R.string.ai_delete) to
                    {
                        ui.confirm(str(R.string.ai_delete_ask), str(R.string.delete_final), str(R.string.delete)) {
                            Answers.remove(id)
                            a.pop()
                        }
                    }
        }
        ui.pick(about, items.map { it.first }) { items[it].second() }
    }

    private fun plain() =
        turns.mapIndexed { i, t -> if (i % 2 == 0) "> $t" else t.replace("**", "") }.joinToString("\n\n")

    private fun question(q: String) =
        ui.label(q, 15)
            .apply {
                val r = ui.dp(20).toFloat()
                val s = ui.dp(6).toFloat()
                background = ui.ripple(ui.round(ui.tint(ui.accent, if (ui.dark) 0x38 else 0x1F), 0).corners(r, r, s, r))
                setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
                setOnLongClickListener {
                    ui.pick(str(R.string.ai_your_question), listOf(str(R.string.ai_change), str(R.string.copy))) {
                        if (it == 0) {
                            field.setText(q)
                            field.setSelection(q.length)
                            a.showKeyboard(field)
                        } else ui.copy(q)
                    }
                    true
                }
            }
            .also { talk.addView(it, ui.lp(-2, -2, 0f, 56, 20, 14).apply { gravity = Gravity.END }) }

    private fun answer() =
        ui.label("", 15)
            .apply {
                setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(4))
                setLineSpacing(0f, 1.25f)
                movementMethod = LinkMovementMethod.getInstance()
                highlightColor = 0
            }
            .also { talk.addView(it, LinearLayout.LayoutParams(-1, -2)) }

    /** The lines an answer points at, folded away until someone wants to check. */
    private fun evidence(t: String) {
        val found = refsIn(looseRefs(t)).filter { line(it) != null }.take(20)
        if (found.isEmpty()) return
        val g = ui.group(talk).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(10) }
        val rows = ui.column(0, 0, 0, 6).apply { visibility = View.GONE }
        val arrow = ui.icon(R.drawable.ic_go, ui.dim, 16).apply { rotation = 90f }
        g.addView(
            ui.line(16, 0, 16, 0).apply {
                minimumHeight = ui.dp(44)
                background = ui.ripple()
                addView(ui.label(many(R.plurals.ai_based_on, found.size), 13, ui.dim), ui.lp(0, -2, 1f))
                addView(arrow)
                setOnClickListener {
                    val open = rows.visibility == View.GONE
                    rows.visibility = if (open) View.VISIBLE else View.GONE
                    follow = null
                    arrow.animate().rotation(if (open) -90f else 90f).setDuration(220).setInterpolator(EASE).start()
                    if (open) for (i in 0 until rows.childCount) rows.getChildAt(i).appear(25L * i)
                }
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        found.forEach { n ->
            rows.addView(
                ui.line(16, 7, 16, 7).apply {
                    gravity = Gravity.TOP
                    background = ui.ripple()
                    setOnClickListener { showLine(n) }
                    addView(ui.label("L$n", 12, ui.accent, true), ui.lp(44, -2))
                    addView(
                        ui.label(line(n)!!.take(300), 12).apply {
                            typeface = Typeface.MONOSPACE
                            maxLines = 3
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        },
                        ui.lp(0, -2, 1f),
                    )
                },
                LinearLayout.LayoutParams(-1, -2),
            )
        }
        g.addView(rows, LinearLayout.LayoutParams(-1, -2))
    }

    private fun footer(t: String, about: String, newest: Boolean) =
        ui.line(9, 2, 20, 0)
            .apply {
                fun small(res: Int, name: String, f: (ImageView) -> Unit) =
                    ui.button(res, name, ui.dim) { f(it as ImageView) }
                        .also {
                            it.setPadding(ui.dp(11), ui.dp(11), ui.dp(11), ui.dp(11))
                            addView(it, ui.lp(42, 42))
                        }
                small(R.drawable.ic_copy, str(R.string.ai_copy_answer)) { v ->
                    ui.copy(t.replace("**", ""))
                    v.tick()
                    // A tick instead of the icon says it worked, right where the finger is.
                    v.swap(R.drawable.ic_ok, ui.accent)
                    v.postDelayed({ v.swap(R.drawable.ic_copy, ui.dim) }, 1300)
                }
                if (newest)
                    retry =
                        small(R.drawable.ic_retry, str(R.string.ai_again)) { v ->
                            if (!busy && turns.size > 1) {
                                v.animate().rotation(360f).setDuration(350).start()
                                val q = turns[turns.size - 2]
                                turns.subList(turns.size - 2, turns.size).clear()
                                talk.removeViews(last, talk.childCount - last)
                                ask(q)
                            }
                        }
                addView(ui.label(about, 12, ui.dim).apply { gravity = Gravity.END }, ui.lp(0, -2, 1f))
            }
            .also { talk.addView(it, LinearLayout.LayoutParams(-1, -2)) }

    private fun suggest() {
        chips.removeAllViews()
        val l =
            listOf(str(R.string.ai_q_now), str(R.string.ai_q_simpler), str(R.string.ai_q_sure), str(R.string.ai_q_app))
                .filter { it !in turns }
                .take(3)
        if (l.isNotEmpty())
            chips.addView(
                ui.chips(
                    *l.mapIndexed { i, s -> ui.chip(s, false) { ask(s) }.apply { appear(50L * i) } }.toTypedArray()
                )
            )
    }

    private fun ask(q: String) {
        if (!Ai.ready()) {
            a.push(AiSettingsPage(a))
            return
        }
        val sent = log ?: return
        if (busy || q.isEmpty()) return
        busy = true
        stopped = false
        send.tick()
        info.findViewWithTag<TextView>("title").text = str(R.string.ai_was_sent)
        start?.let(talk::removeView)
        start = null
        failed?.let { talk.removeViews(last, talk.childCount - last) }
        failed = null
        retry?.visibility = View.GONE
        retry = null
        last = talk.childCount
        val asked = question(q)
        turns += q
        asked.pivotX = 0f
        asked.alpha = 0f
        asked.translationY = ui.dp(36).toFloat()
        asked.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(EASE).start()
        val head = Head("")
        talk.addView(head.view)
        head.view.appear(120)
        head.think()
        val wait = Loading(ui, Loading.Kind.TEXT, 3)
        talk.addView(wait, ui.lp(-1, -2, 0f, 0, 10))
        a.hideKeyboard()
        field.setText("")
        field.hint = str(R.string.ai_ask_more)
        chips.removeAllViews()
        sendState()
        follow = asked
        val by = "${Ai.provider.label} · ${Ai.model(Ai.provider)}"
        val all = turns.toList()
        val got = StringBuilder()
        var view: TextView? = null
        var drawing = false
        fun draw(writing: Boolean) {
            drawing = false
            val v =
                view
                    ?: answer().also {
                        view = it
                        talk.removeView(wait)
                        head.write(by)
                        it.appear()
                    }
            v.text = text.draw(got.toString(), writing)
        }
        Thread(
                {
                    // Leaving the page does not stop it: the answer is paid for, and waits under Earlier answers.
                    val r = runCatching {
                        Ai.ask(sent, all) { s ->
                            if (stopped) throw InterruptedException()
                            main.post {
                                got.append(s)
                                if (!drawing) {
                                    drawing = true
                                    main.postDelayed({ if (drawing) draw(true) }, 50)
                                }
                            }
                        }
                    }
                    main.post {
                        busy = false
                        sendState()
                        head.rest()
                        val e = r.exceptionOrNull()
                        if (got.isEmpty() || e != null && e !is InterruptedException) {
                            drawing = false
                            talk.removeView(head.view)
                            talk.removeView(wait)
                            view?.let(talk::removeView)
                            turns.removeAt(turns.size - 1)
                            if (turns.size > 1) suggest()
                            if (e is InterruptedException) {
                                talk.removeView(asked)
                                if (field.text.isEmpty()) {
                                    field.setText(q)
                                    field.setSelection(q.length)
                                }
                            } else
                                failed =
                                    failure(
                                        if (e is java.net.UnknownHostException) str(R.string.no_internet)
                                        else if (e is java.net.SocketTimeoutException) str(R.string.ai_slow)
                                        else e?.message ?: str(R.string.went_wrong),
                                        q,
                                    )
                            return@post
                        }
                        draw(false)
                        turns += got.toString()
                        val used = r.getOrDefault(0)
                        tokens += used
                        evidence(got.toString())
                        footer(
                                got.toString(),
                                if (r.isSuccess) many(R.plurals.tokens, used) else str(R.string.ai_stopped),
                                true,
                            )
                            .appear()
                        suggest()
                        talk.tick()
                        val x = Answer(id, about, sent, turns.toList(), tokens, by)
                        work({ Answers.save(x) })
                    }
                },
                "ai",
            )
            .start()
    }

    private fun failure(why: String, q: String) =
        ui.column(16, 13, 16, 8)
            .apply {
                background = ui.round(ui.tint(ui.red, if (ui.dark) 0x26 else 0x14), 18)
                addView(ui.label(str(R.string.ai_no_answer), 15, ui.red, true))
                addView(
                    ui.label(why, 13).apply {
                        setPadding(0, ui.dp(3), 0, ui.dp(4))
                        setTextIsSelectable(true)
                    }
                )
                addView(
                    ui.line().apply {
                        fun act(s: String, f: () -> Unit) =
                            addView(
                                ui.label(s, 14, ui.accent, true).apply {
                                    gravity = Gravity.CENTER
                                    minHeight = ui.dp(40)
                                    setPadding(0, 0, ui.dp(24), 0)
                                    setOnClickListener { f() }
                                }
                            )
                        act(str(R.string.try_again)) { ask(q) }
                        act(str(R.string.ai_settings)) { a.push(AiSettingsPage(a)) }
                    }
                )
            }
            .also {
                talk.addView(it, ui.lp(-1, -2, 0f, 14, 14, 14))
                it.appear()
            }

    private fun showLine(n: Int) {
        refs[n]?.let { lineSheet(a, it, false, null) }
            ?: ui.sheet(str(R.string.ai_line, "$n")) { p, _ ->
                p.addView(
                    ui.label(line(n) ?: "", 13).apply {
                        typeface = Typeface.MONOSPACE
                        setTextIsSelectable(true)
                        setPadding(ui.dp(28), ui.dp(8), ui.dp(28), ui.dp(16))
                    }
                )
            }
    }

    private fun line(n: Int): String? {
        val l = log ?: return null
        val mark = "[L$n] "
        val i = if (l.startsWith(mark)) 0 else l.indexOf("\n$mark").let { if (it < 0) return null else it + 1 }
        return l.substring(i + mark.length, l.indexOf("\n[L", i).let { if (it < 0) l.length else it }).trim()
    }
}
