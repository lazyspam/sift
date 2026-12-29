package com.lazyexec.sift.record

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Export
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.fileSize
import com.lazyexec.sift.core.length
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.str
import com.lazyexec.sift.main
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.settings.SetupPage
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.Ui
import com.lazyexec.sift.ui.appIcon
import com.lazyexec.sift.ui.appear
import com.lazyexec.sift.ui.dip
import com.lazyexec.sift.ui.oneLine
import com.lazyexec.sift.ui.pickApp
import com.lazyexec.sift.ui.setSub
import com.lazyexec.sift.ui.tick
import com.lazyexec.sift.work
import java.io.File

/** The Record tab: what runs now, and what was saved. */
class RecordPage(a: MainActivity) : Page(a) {
    private lateinit var now: LinearLayout
    private lateinit var body: LinearLayout
    private var update: (() -> Unit)? = null
    private var pulse: android.animation.Animator? = null
    private var on = false
    private var saving = false
    private val tick =
        object : Runnable {
            override fun run() {
                update?.let {
                    it()
                    main.postDelayed(this, 500)
                }
            }
        }

    override fun build() =
        scroll(str(R.string.tab_record), null, true) {
            now = ui.column()
            body = ui.column()
            it.addView(now)
            it.addView(body)
        }

    override fun shown() {
        view
        on = true
        showing = null
        fill()
        Recorder.onChange = { fill() }
    }

    override fun hidden() {
        on = false
        Recorder.onChange = null
        main.removeCallbacks(tick)
        update = null
        pulse?.cancel()
    }

    private var showing: Any? = null

    private fun fill() {
        val state = listOf(Recorder.file, Recorder.paused)
        // While it runs only the numbers change.
        if (state == showing) {
            update?.invoke()
            return
        }
        val fresh = showing != null
        showing = state
        main.removeCallbacks(tick)
        update = null
        pulse?.cancel()
        now.removeAllViews()
        if (Recorder.file != null) running() else ready()
        if (fresh) now.getChildAt(0).appear()
        saved()
    }

    /** One big button that starts what the lines below it say. */
    private fun ready() {
        val p = Plan.last
        now.addView(
            ui.column(16, 26, 16, 16).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                background = ui.round(ui.card, 22)
                addView(
                    FrameLayout(a).apply {
                        background = ui.round(ui.tint(ui.red, if (ui.dark) 0x2E else 0x1C), 48)
                        dip(.92f)
                        contentDescription = str(R.string.start_recording)
                        addView(
                            View(a).apply {
                                background = ui.ripple(ui.round(ui.red, 36), 36)
                                isDuplicateParentStateEnabled = true
                            },
                            FrameLayout.LayoutParams(ui.dp(72), ui.dp(72), Gravity.CENTER),
                        )
                        setOnClickListener {
                            it.tick()
                            startRecording(a, p)
                        }
                    },
                    ui.lp(96, 96),
                )
                addView(
                    ui.label(
                            if (p.apps.isEmpty()) str(R.string.record_everything)
                            else str(R.string.record_what, p.label),
                            18,
                            ui.text,
                            true,
                        )
                        .apply {
                            gravity = Gravity.CENTER
                            setPadding(0, ui.dp(16), 0, 0)
                        }
                )
                addView(
                    ui.label(p.about, 13, ui.dim).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, ui.dp(4), 0, ui.dp(16))
                    }
                )
                addView(
                    ui.line().apply {
                        fun small(res: Int, s: String, f: () -> Unit) =
                            addView(
                                ui.line(14, 0, 16, 0).apply {
                                    minimumHeight = ui.dp(40)
                                    background = ui.ripple(ui.round(ui.field, 20))
                                    dip()
                                    setOnClickListener { f() }
                                    addView(ui.icon(res, ui.dim, 18))
                                    addView(ui.label(s, 13, ui.text, true).apply { setPadding(ui.dp(8), 0, 0, 0) })
                                },
                                ui.lp(-2, -2, 0f, 4, 0, 4),
                            )
                        small(R.drawable.ic_app, str(R.string.record_pick_app)) {
                            pickApp(a, str(R.string.everything_on_phone)) { x ->
                                Plan.last =
                                    if (x.isEmpty()) p.copy(apps = emptyList())
                                    else p.copy(apps = listOf(x), launch = if (p.apps.isEmpty()) true else p.launch)
                                showing = null
                                fill()
                            }
                        }
                        small(R.drawable.ic_tune, str(R.string.record_options)) { recordSheet(a, p) }
                    },
                    ui.lp(-2, -2),
                )
            },
            ui.lp(-1, -2, 0f, 14, 8, 14),
        )

        val g = ui.group(now, str(R.string.record_quick))
        ui.row(
            g,
            str(R.string.record_catch),
            str(R.string.record_catch_about),
            ui.badge(R.drawable.ic_crash, ui.accent),
            ui.go(),
        ) {
            pickApp(a, null) { x -> startRecording(a, Plan(listOf(x), stopOnCrash = true, launch = true), false) }
        }
        val r =
            ui.row(g, str(R.string.record_last), LAST, ui.badge(R.drawable.ic_past, ui.accent), ui.go()) { v ->
                last(v)
            }
        r.findViewWithTag<TextView>("sub").oneLine()
        ui.row(
            g,
            str(R.string.record_minute),
            str(R.string.record_minute_about),
            ui.badge(R.drawable.ic_timer, ui.accent),
            ui.go(),
        ) {
            startRecording(a, Plan(minutes = 1), false)
        }
    }

    private fun last(row: View) {
        if (Prefs.access == Access.NONE) {
            a.push(SetupPage(a))
            return
        }
        if (saving) return
        saving = true
        row.setSub(str(R.string.reading_log))
        work({
            runCatching {
                Recorder.past(5).let { if (it.isEmpty()) null else Recorder.save(it, str(R.string.record_last_name)) }
            }
        }) { r ->
            saving = false
            row.setSub(LAST)
            r.onFailure { toast(it.message ?: str(R.string.no_log)) }
                .onSuccess { f ->
                    if (f == null) toast(str(R.string.nothing_logged_then))
                    else if (on) {
                        saved()
                        a.push(RecordingPage(a, f))
                    } else toast(str(R.string.saved_to_recordings))
                }
        }
    }

    private fun running() {
        val color = if (Recorder.paused) ui.dim else ui.red
        val g =
            ui.column(0, 16, 0, 10).apply {
                background = ui.round(ui.card, 22)
                clipToOutline = true
            }
        now.addView(g, ui.lp(-1, -2, 0f, 14, 8, 14))
        val pkg = Recorder.plan.apps.firstOrNull()
        val dot = View(a).apply { background = ui.round(color, 5) }
        g.addView(
            ui.line(18, 0, 18, 0).apply {
                addView(dot, ui.lp(10, 10, 0f, 0, 0, 10))
                addView(
                    ui.label(if (Recorder.paused) str(R.string.paused) else str(R.string.recording), 13, color, true),
                    ui.lp(0, -2, 1f),
                )
                if (pkg != null) addView(appIcon(a, pkg), ui.lp(22, 22, 0f, 0, 0, 8))
                addView(
                    ui.label(Recorder.plan.label, 13, ui.dim).apply {
                        isSingleLine = true
                        maxWidth = ui.dp(170)
                        ellipsize = TextUtils.TruncateAt.END
                    }
                )
            }
        )
        if (!Recorder.paused)
            pulse =
                android.animation.ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, .25f).apply {
                    duration = 800
                    repeatMode = android.animation.ValueAnimator.REVERSE
                    repeatCount = -1
                    start()
                }
        val time =
            ui.label("", 46).apply {
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                fontFeatureSettings = "tnum"
                includeFontPadding = false
                gravity = Gravity.CENTER
                setPadding(0, ui.dp(14), 0, ui.dp(10))
            }
        g.addView(time, LinearLayout.LayoutParams(-1, -2))
        val wave = Wave(ui)
        g.addView(wave, ui.lp(-1, 44, 0f, 18, 0, 18))
        val numbers = ArrayList<TextView>()
        g.addView(
            ui.line(10, 12, 10, 4).apply {
                listOf(
                        str(R.string.count_lines),
                        str(R.string.count_errors),
                        str(R.string.count_marks),
                        str(R.string.count_size),
                    )
                    .forEach { s ->
                        addView(
                            ui.column().apply {
                                gravity = Gravity.CENTER_HORIZONTAL
                                numbers +=
                                    ui.label("0", 16, ui.text, true)
                                        .apply { fontFeatureSettings = "tnum" }
                                        .also { addView(it, ui.lp(-2, -2)) }
                                addView(ui.label(s, 12, ui.dim), ui.lp(-2, -2))
                            },
                            ui.lp(0, -2, 1f),
                        )
                    }
            }
        )
        val news =
            ui.label("", 11, ui.dim).apply {
                typeface = Typeface.MONOSPACE
                setLines(3)
                setHorizontallyScrolling(true)
                background = ui.round(ui.field, 12)
                setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9))
            }
        g.addView(news, ui.lp(-1, -2, 0f, 14, 8, 14, 10))
        g.addView(
            ui.line(10, 0, 10, 0).apply {
                fun act(icon: Int, name: String, main: Boolean = false, hold: (() -> Unit)? = null, f: () -> Unit) =
                    addView(
                        ui.column(2, 4, 2, 4).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                            contentDescription = name
                            dip(.92f)
                            setOnClickListener {
                                it.tick()
                                f()
                            }
                            if (hold != null)
                                setOnLongClickListener {
                                    hold()
                                    true
                                }
                            addView(
                                ui.icon(icon, if (main) 0xFFFFFFFF.toInt() else ui.text).apply {
                                    val p = ui.dp(if (main) 15 else 13)
                                    setPadding(p, p, p, p)
                                    background = ui.ripple(ui.round(if (main) ui.red else ui.field, 27))
                                    isDuplicateParentStateEnabled = true
                                },
                                ui.lp(if (main) 54 else 48, if (main) 54 else 48),
                            )
                            addView(
                                ui.label(name, 12, ui.dim).apply {
                                    gravity = Gravity.CENTER
                                    setPadding(0, ui.dp(5), 0, 0)
                                }
                            )
                        },
                        ui.lp(0, -2, 1f),
                    )
                if (Recorder.paused)
                    act(R.drawable.ic_play, str(R.string.resume)) {
                        Recorder.pause(false)
                        fill()
                    }
                else
                    act(R.drawable.ic_pause, str(R.string.pause)) {
                        Recorder.pause(true)
                        fill()
                    }
                act(
                    R.drawable.ic_flag,
                    str(R.string.mark),
                    hold = {
                        ui.prompt(
                            str(R.string.mark_add),
                            str(R.string.mark_hint),
                            "",
                            about = str(R.string.mark_about),
                        ) {
                            Recorder.mark(it)
                        }
                    },
                ) {
                    Recorder.mark()
                    update?.invoke()
                    toast(str(R.string.mark_done))
                }
                act(R.drawable.ic_floating, str(R.string.record_float)) {
                    if (Floating.allowed) {
                        if (Floating.isShown) Floating.hide() else Floating.show(a)
                    } else {
                        toast(str(R.string.allow_overlay))
                        Floating.ask(a)
                    }
                }
                act(R.drawable.ic_stop, str(R.string.stop), true) {
                    Recorder.stop()?.let { f ->
                        fill()
                        a.push(RecordingPage(a, f))
                    }
                }
            }
        )
        update = {
            Recorder.run {
                time.text = length(took)
                numbers[0].text = num(count)
                numbers[1].text = num(errors)
                numbers[1].setTextColor(if (errors > 0) ui.red else ui.text)
                numbers[2].text = num(marks)
                numbers[3].text = fileSize(size)
                news.text = problem.ifEmpty {
                    recent()
                        .takeLast(3)
                        .joinToString("\n") { l ->
                            (if (l.tag == MARK) "" else l.tag + ": ") + l.msg.replace('\n', ' ').take(120)
                        }
                        .ifEmpty { if (paused) str(R.string.paused) else str(R.string.record_first_line) }
                }
            }
            wave.invalidate()
        }
        update!!()
        main.postDelayed(tick, 500)
    }

    private fun saved() {
        body.removeAllViews()
        val all = Recorder.list()
        if (all.isEmpty()) {
            if (Recorder.file == null)
                body.addView(
                    ui.label(str(R.string.record_empty), 13, ui.dim).apply {
                        gravity = Gravity.CENTER
                        setPadding(ui.dp(28), ui.dp(20), ui.dp(28), 0)
                    },
                    LinearLayout.LayoutParams(-1, -2),
                )
            return
        }
        val g = ui.group(body, str(R.string.record_saved, fileSize(all.sumOf { it.length() })))
        all.forEach { f ->
            val m = Recorder.meta(f)
            val about =
                SpannableStringBuilder(
                    if (m == null) "${Clock.near(f.lastModified())} · ${fileSize(f.length())}"
                    else "${Clock.near(m.since)} · ${length(m.took)} · ${fileSize(f.length())}"
                )
            // Colour only for what went wrong.
            fun add(s: String, c: Int) {
                about.append(if ('\n' in about) " · " else "\n")
                val i = about.length
                about.append(s)
                about.setSpan(ForegroundColorSpan(c), i, about.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (m != null) {
                if (m.crashes > 0) add(many(R.plurals.crashes, m.crashes), ui.red)
                if (m.errors > 0) add(many(R.plurals.errors, m.errors), ui.amber)
                if (m.marks > 0) add(many(R.plurals.marks, m.marks), ui.accent)
                if ('\n' !in about) add(str(R.string.no_errors), ui.dim)
            }
            ui.row(
                g,
                Recorder.title(f),
                about,
                m?.apps?.firstOrNull()?.let { appIcon(a, it) } ?: ui.badge(R.drawable.ic_logs),
                ui.button(R.drawable.ic_more, str(R.string.more), ui.dim) { menu(f, m) },
            ) {
                a.push(RecordingPage(a, f))
            }
        }
    }

    private companion object {
        val LAST
            get() = str(R.string.record_last_about)
    }

    private fun menu(f: File, m: Meta?) =
        ui.pick(
            Recorder.title(f),
            listOf(
                str(R.string.share_zip),
                str(R.string.save_zip),
                str(R.string.save_text),
                str(R.string.rename),
                str(R.string.delete),
            ),
        ) {
            val info = m?.apps?.joinToString("") { p -> Export.appInfo(p) } ?: ""
            when (it) {
                0 -> Export.shareZip(a, f, info)
                1 ->
                    a.create(f.nameWithoutExtension + ".zip", "application/zip") { u ->
                        work({ a.contentResolver.openOutputStream(u)!!.use { o -> Export.zip(o, f, info) } }) {
                            toast(str(R.string.saved))
                        }
                    }
                2 ->
                    a.create(f.nameWithoutExtension + ".txt", "text/plain") { u ->
                        work({
                            a.contentResolver.openOutputStream(u)!!.use { o ->
                                f.inputStream().use { i -> i.copyTo(o) }
                            }
                        }) {
                            toast(str(R.string.saved))
                        }
                    }
                3 ->
                    ui.prompt(str(R.string.rename), str(R.string.name), Recorder.title(f)) { n ->
                        if (!Recorder.rename(f, n)) toast(str(R.string.rename_bad))
                        saved()
                    }
                4 ->
                    ui.confirm(str(R.string.recording_delete_ask), str(R.string.delete_final), str(R.string.delete)) {
                        Recorder.delete(f)
                        saved()
                    }
            }
        }
}

/** How much was logged in each of the last seconds, newest on the right. Red where errors were. */
class Wave(private val ui: Ui) : View(ui.a) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    init {
        contentDescription = str(R.string.record_wave)
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val (n, bad) = Recorder.beats()
        val slot = width / n.size.toFloat()
        val w = slot * .56f
        val most = Math.sqrt(maxOf(20, n.maxOrNull() ?: 0).toDouble())
        val mid = height / 2f
        for (i in n.indices) {
            val h = maxOf(w, (height * Math.sqrt(n[i].toDouble()) / most).toFloat())
            val x = slot * i + (slot - w) / 2
            p.color =
                if (n[i] == 0) ui.tint(ui.dim, 0x40)
                else if (bad[i]) ui.red else ui.tint(ui.accent, if (Recorder.paused) 0x66 else 0xCC)
            c.drawRoundRect(x, mid - h / 2, x + w, mid + h / 2, w / 2, w / 2, p)
        }
    }
}
