package com.lazyexec.sift.home

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.ai.AskPage
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.ago
import com.lazyexec.sift.core.length
import com.lazyexec.sift.core.plural
import com.lazyexec.sift.crash.Crashes
import com.lazyexec.sift.crash.Notify
import com.lazyexec.sift.crash.WatchService
import com.lazyexec.sift.crash.crashGroup
import com.lazyexec.sift.crash.lastWeek
import com.lazyexec.sift.logs.BusyPage
import com.lazyexec.sift.logs.Filters
import com.lazyexec.sift.logs.FiltersPage
import com.lazyexec.sift.main
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.record.Recorder
import com.lazyexec.sift.record.RecordingPage
import com.lazyexec.sift.record.recordSheet
import com.lazyexec.sift.settings.SettingsPage
import com.lazyexec.sift.settings.SetupPage
import com.lazyexec.sift.ui.Bars
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.Toggle
import com.lazyexec.sift.ui.appIcon
import com.lazyexec.sift.ui.dip
import com.lazyexec.sift.ui.tick

class HomePage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    private var live: TextView? = null
    private val tick =
        object : Runnable {
            override fun run() {
                if (Recorder.file == null) fill()
                else {
                    live?.text = recording()
                    main.postDelayed(this, 1000)
                }
            }
        }

    private var lit = -1f

    override fun build() =
        scroll("", tab = true) {
            body = ui.column()
            it.addView(body)
        }

    override fun shown() {
        view
        fill()
        Cover.load { refresh() }
        Crashes.onChange = { fill() }
        main.postDelayed({ if (body.isAttachedToWindow) fill() }, 1200)
    }

    override fun hidden() {
        Crashes.onChange = null
        main.removeCallbacks(tick)
    }

    private fun recording() = Recorder.run {
        problem.ifEmpty {
            "${length(took)} · ${plural(count, "line")}" + if (errors > 0) " · ${plural(errors, "error")}" else ""
        }
    }

    private fun fill() {
        main.removeCallbacks(tick)
        live = null
        body.removeAllViews()
        status()
        if (Recorder.file != null) {
            val pkg = Recorder.plan.apps.firstOrNull()
            val r =
                ui.row(
                    ui.group(body),
                    "Recording ${Recorder.plan.label}",
                    recording(),
                    if (pkg != null) appIcon(a, pkg) else ui.badge(R.drawable.ic_record_on, ui.red),
                    ui.button(R.drawable.ic_stop, "Stop recording", ui.red) {
                        Recorder.stop()?.let { f ->
                            fill()
                            a.push(RecordingPage(a, f))
                        }
                    },
                ) {
                    a.open(2)
                }
            live = r.findViewWithTag("sub")
            main.postDelayed(tick, 1000)
        }
        tiles()
        crashes()
    }

    /** Is Sift awake, and has anything happened? The switch is right here. */
    private fun status() {
        val access = Prefs.access
        val ok = access != Access.NONE
        val on = ok && Prefs.watch && WatchService.isRunning
        val waiting = on && WatchService.status.let { it.isNotEmpty() && it != "ready" }
        if (ok)
            body.addView(
                ui.label(summary(), 14, ui.dim).apply {
                    gravity = Gravity.CENTER
                    setPadding(ui.dp(28), ui.dp(10), ui.dp(28), ui.dp(4))
                },
                LinearLayout.LayoutParams(-1, -2),
            )
        val card = FrameLayout(a)
        body.addView(card, ui.lp(-1, 196, 0f, 14, 10, 14))
        val now = if (on && !waiting) 1f else 0f
        card.addView(CoverView(ui, if (lit < 0) now else lit).apply { turn(now) }, FrameLayout.LayoutParams(-1, -1))
        lit = now
        card.addView(
            View(a).apply {
                background = ui.ripple(null, 28)
                contentDescription = if (ok) "Crashes" else "Set up log access"
                setOnClickListener { if (ok) a.open(3) else a.push(SetupPage(a)) }
            },
            FrameLayout.LayoutParams(-1, -1),
        )
        val white = 0xFFFFFFFF.toInt()
        val soft = 0xD9FFFFFF.toInt()
        card.addView(
            ui.line(20, 0, 10, 10).apply {
                minimumHeight = ui.dp(64)
                addView(
                    ui.column().apply {
                        addView(
                            ui.label(
                                if (!ok) "Set up log access"
                                else if (waiting) "Crash watch is waiting"
                                else if (on) "Watching for crashes" else "Crash watch is off",
                                20,
                                white,
                                true,
                            )
                        )
                        if (!ok || waiting)
                            addView(
                                ui.label(
                                        if (ok) WatchService.status else "Works with root, Shizuku or a computer",
                                        13,
                                        soft,
                                    )
                                    .apply { setPadding(0, ui.dp(3), 0, 0) }
                            )
                    },
                    ui.lp(0, -2, 1f),
                )
                if (!ok) addView(ui.icon(R.drawable.ic_go, white, 18), ui.lp(18, 18, 0f, 8, 0, 10))
                else
                    addView(
                        FrameLayout(a).apply {
                            // Larger than it looks: a near miss would open the page behind it.
                            val t = Toggle(ui, Prefs.watch, true)
                            addView(t, FrameLayout.LayoutParams(ui.dp(54), ui.dp(32), Gravity.CENTER))
                            contentDescription = "Watch for crashes, " + if (t.on) "on" else "off"
                            setOnClickListener {
                                t.flip()
                                it.tick()
                                watch(t.on)
                            }
                        },
                        ui.lp(70, 54),
                    )
            },
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM),
        )
        if (ok)
            card.addView(
                FrameLayout(a).apply {
                    contentDescription = "Log access: ${access.label}"
                    dip(.94f)
                    setOnClickListener { a.push(SetupPage(a)) }
                    addView(
                        ui.line(11, 0, 13, 0).apply {
                            background = ui.round(0x4D000000, 18)
                            addView(
                                ui.icon(
                                    when (access) {
                                        Access.ROOT -> R.drawable.ic_root
                                        Access.SHIZUKU -> R.drawable.ic_shizuku
                                        else -> R.drawable.ic_usb
                                    },
                                    white,
                                    15,
                                )
                            )
                            addView(
                                ui.label(access.label, 13, white, true).apply { isSingleLine = true },
                                ui.lp(-2, -2, 0f, 6),
                            )
                        },
                        FrameLayout.LayoutParams(-2, ui.dp(36), Gravity.CENTER_VERTICAL),
                    )
                },
                FrameLayout.LayoutParams(-2, ui.dp(48)).apply {
                    topMargin = ui.dp(6)
                    marginStart = ui.dp(13)
                },
            )
        card.addView(
            ui.line().apply {
                fun corner(icon: Int, name: String, go: () -> Unit) =
                    addView(
                        FrameLayout(a).apply {
                            contentDescription = name
                            dip(.9f)
                            setOnClickListener { go() }
                            addView(
                                ui.icon(icon, white).apply {
                                    background = ui.round(0x4D000000, 18)
                                    setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9))
                                },
                                FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.CENTER),
                            )
                        },
                        ui.lp(46, 48),
                    )
                corner(R.drawable.ic_picture, "Change the picture") { picture() }
                corner(R.drawable.ic_settings, "Settings") { a.push(SettingsPage(a)) }
            },
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = ui.dp(6)
                marginEnd = ui.dp(8)
            },
        )
        if (ok && !Notify.allowed && Prefs.watch)
            ui.row(
                ui.group(body),
                "Turn on notifications",
                "So Sift can tell you when an app crashes",
                ui.badge(R.drawable.ic_bell, ui.amber),
                ui.go(),
            ) {
                a.askNotifications()
            }
    }

    private fun picture() {
        val choose = { a.choose("image/*") { Cover.set(it) { refresh() } } }
        if (!Cover.own) choose()
        else
            ui.pick("Picture", listOf("Choose another", "Use the dunes")) {
                if (it == 0) choose()
                else {
                    Cover.clear()
                    fill()
                }
            }
    }

    private fun refresh() {
        if (body.isAttachedToWindow) fill()
    }

    /** The day in one sentence. */
    private fun summary(): String {
        val all = Crashes.all()
        val start = lastWeek(all).first[6]
        val today = all.filter { it.time >= start }
        if (today.isEmpty())
            return if (all.isEmpty()) "No crashes so far"
            else "No crashes today, the last one was ${ago(all[0].time).replaceFirstChar { it.lowercase() }}"
        val by = today.groupBy { it.pkg }
        val worst = Names.label(by.maxByOrNull { it.value.size }!!.key)
        return plural(today.size, "crash", "crashes") +
            " today" +
            if (by.size == 1) (if (today.size == 1) ", in " else ", all in ") + worst else ", mostly $worst"
    }

    private fun watch(on: Boolean) {
        Prefs.watch = on
        if (on) {
            a.askNotifications()
            WatchService.start(a)
        } else WatchService.refresh(a)
        // The service needs a moment, and the switch should finish moving first.
        main.postDelayed({ if (body.isAttachedToWindow) fill() }, 450)
    }

    /** The four things to do, as round buttons in one line. */
    private fun tiles() {
        val ok = Prefs.access != Access.NONE
        val line = ui.line().apply { gravity = Gravity.TOP }
        body.addView(line, ui.lp(-1, -2, 0f, 10, 18, 10, 8))
        fun round(icon: Int, name: String, about: String, go: () -> Unit) =
            line.addView(
                ui.column().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    contentDescription = about
                    dip(.92f)
                    setOnClickListener { go() }
                    addView(
                        ui.icon(icon).apply {
                            setPadding(ui.dp(17), ui.dp(17), ui.dp(17), ui.dp(17))
                            background = ui.ripple(ui.round(ui.card, 30))
                            isDuplicateParentStateEnabled = true
                        },
                        ui.lp(60, 60),
                    )
                    addView(
                        ui.label(name, 13).apply {
                            isSingleLine = true
                            setPadding(0, ui.dp(8), 0, 0)
                        },
                        ui.lp(-2, -2),
                    )
                },
                ui.lp(0, -2, 1f),
            )
        round(R.drawable.ic_ai, "Ask AI", "Ask AI about the log") { a.push(AskPage(a)) }
        round(R.drawable.ic_record, "Record", "New recording") {
            if (!ok) a.push(SetupPage(a)) else if (Recorder.file != null) a.open(2) else recordSheet(a)
        }
        round(R.drawable.ic_busy, "What's busy", "Who fills the log") { a.push(if (ok) BusyPage(a) else SetupPage(a)) }
        val on = Filters.all().count { it.enabled && !it.isEmpty }
        round(R.drawable.ic_filter, if (on == 0) "Filters" else "Filters · $on", "Filters, $on on") {
            a.push(FiltersPage(a))
        }
    }

    private fun crashes() {
        val all = Crashes.all()
        val (starts, names, per) = lastWeek(all)
        val week = all.filter { it.time >= starts[0] }
        val g = ui.group(body)
        if (week.isEmpty()) {
            ui.row(
                g,
                "No crashes this week",
                if (Prefs.watch) "Sift is keeping an eye on it" else "Crash watch is off",
                ui.badge(R.drawable.ic_ok, ui.accent),
            )
            return
        }
        val worst = week.groupBy { it.pkg }.maxByOrNull { it.value.size }!!
        g.addView(
            ui.column(16, 14, 16, 12).apply {
                background = ui.ripple()
                setOnClickListener { a.open(3) }
                addView(
                    ui.line().apply {
                        addView(ui.label("Crashes this week", 15, ui.text, true), ui.lp(0, -2, 1f))
                        addView(ui.label("${week.size}", 15, ui.red, true))
                    }
                )
                addView(
                    ui.label("Mostly ${Names.label(worst.key)}", 13, ui.dim).apply { setPadding(0, ui.dp(2), 0, 0) }
                )
                addView(Bars(ui, per, names, ui.red), ui.lp(-1, 84, 0f, 0, 10))
            },
            LinearLayout.LayoutParams(-1, -2),
        )

        val r = ui.group(body, "Latest")
        all.groupBy { it.pkg }.values.take(4).forEach { l -> crashGroup(a, r, l) }
    }
}
