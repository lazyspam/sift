package com.lazyexec.sift

import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar

class HomePage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    private var live: TextView? = null
    private val tick = object : Runnable {
        override fun run() { if (Recorder.file == null) fill() else { live?.text = recording(); main.postDelayed(this, 1000) } }
    }

    override fun build() = scroll("Sift", null, true, listOf(ui.button(R.drawable.ic_settings, "Settings") { a.push(SettingsPage(a)) })) { body = ui.column(); it.addView(body) }
    override fun shown() { view; fill(); Crashes.onChange = { fill() }; main.postDelayed({ if (body.isAttachedToWindow) fill() }, 1200) }
    override fun hidden() { Crashes.onChange = null; main.removeCallbacks(tick) }

    private fun recording() = Recorder.run { problem.ifEmpty { "${length(took)} · ${plural(count, "line")}" + if (errors > 0) " · ${plural(errors, "error")}" else "" } }

    private fun fill() {
        main.removeCallbacks(tick); live = null
        body.removeAllViews()
        status()
        if (Recorder.file != null) {
            val pkg = Recorder.plan.apps.firstOrNull()
            val r = ui.row(ui.group(body), "Recording ${Recorder.plan.label}", recording(), if (pkg != null) appIcon(a, pkg) else ui.badge(R.drawable.ic_record_on, ui.red),
                ui.button(R.drawable.ic_stop, "Stop recording", ui.red) { Recorder.stop()?.let { f -> fill(); a.push(RecordingPage(a, f)) } }) { a.open(2) }
            live = r.findViewWithTag("sub"); main.postDelayed(tick, 1000)
        }
        tiles()
        crashes()
    }

    /** Is Sift awake, and has anything happened? The switch is right here, the details open from the numbers. */
    private fun status() {
        val access = Prefs.access
        val ok = access != Access.NONE
        val on = Prefs.watch && WatchService.isRunning
        val waiting = on && WatchService.status.let { it.isNotEmpty() && it != "ready" }
        val color = if (!ok || waiting) ui.amber else if (on) ui.green else ui.dim
        val card = ui.column(0, 0, 0, if (ok) 6 else 0).apply { background = ui.round(ui.card, 24); clipToOutline = true }
        body.addView(card, ui.lp(-1, -2, 0f, 14, 8, 14))
        card.addView(ui.line(16, 18, 10, 16).apply {
            background = ui.ripple(); setOnClickListener { a.push(SetupPage(a)) }
            addView(FrameLayout(a).apply {
                background = ui.round(ui.tint(color, 0x1A), 27)
                addView(View(a).apply { background = ui.round(ui.tint(color, 0x2B), 20) }, FrameLayout.LayoutParams(ui.dp(40), ui.dp(40), Gravity.CENTER))
                addView(ui.icon(if (!ok) R.drawable.ic_root else if (waiting) R.drawable.ic_pause else if (on) R.drawable.ic_ok else R.drawable.ic_mute, color), FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER))
            }, ui.lp(54, 54, 0f, 0, 0, 14))
            addView(ui.column().apply {
                addView(ui.label(if (!ok) "Set up log access" else if (waiting) "Crash watch is waiting" else if (on) "Watching for crashes" else "Crash watch is off", 17, ui.text, true))
                addView(ui.label(if (!ok) "Works with root, Shizuku or a computer" else if (waiting) WatchService.status else if (on) "You hear about it when an app crashes" else "Turn it on to hear about crashes", 13, ui.dim).apply { setPadding(0, ui.dp(3), 0, 0) })
            }, ui.lp(0, -2, 1f))
            if (!ok) addView(ui.go()) else addView(FrameLayout(a).apply {
                // Larger than it looks: a near miss would open the page behind it.
                val t = Toggle(ui, Prefs.watch); addView(t, FrameLayout.LayoutParams(ui.dp(48), ui.dp(28), Gravity.CENTER))
                contentDescription = "Watch for crashes, " + if (t.on) "on" else "off"; setOnClickListener { t.flip(); it.tick(); watch(t.on) }
            }, ui.lp(64, 54, 0f, 6))
        })
        if (ok) {
            val all = Crashes.all(); val today = lastWeek(all).first[6]
            card.addView(View(a).apply { setBackgroundColor(ui.tint(ui.dim, 0x22)) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = ui.dp(18); marginEnd = ui.dp(18) })
            card.addView(ui.line(6, 4, 6, 0).apply {
                fun fact(v: String, name: String, c: Int = ui.text, go: () -> Unit) = addView(ui.column(4, 9, 4, 9).apply {
                    gravity = Gravity.CENTER_HORIZONTAL; background = ui.ripple(null, 14); setOnClickListener { go() }
                    addView(ui.label(v, 15, c, true).apply { isSingleLine = true }, ui.lp(-2, -2)); addView(ui.label(name, 12, ui.dim).apply { isSingleLine = true; setPadding(0, ui.dp(1), 0, 0) }, ui.lp(-2, -2))
                }, ui.lp(0, -2, 1f))
                val n = all.count { it.time >= today }
                fact("$n", "Today", if (n > 0) ui.red else ui.text) { a.open(3) }
                fact(all.firstOrNull()?.let { ago(it.time) } ?: "Never", "Last crash") { all.firstOrNull()?.let { a.push(CrashPage(a, it)) } ?: a.open(3) }
                fact(access.label, "Access") { a.push(SetupPage(a)) }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        if (ok && !Notify.allowed && Prefs.watch) ui.row(ui.group(body), "Turn on notifications", "So Sift can tell you when an app crashes", ui.badge(R.drawable.ic_bell, ui.amber), ui.go()) { a.askNotifications() }
    }

    private fun watch(on: Boolean) {
        Prefs.watch = on
        if (on) { a.askNotifications(); WatchService.start(a) } else WatchService.refresh(a)
        // The service needs a moment, and the switch should finish moving first.
        main.postDelayed({ if (body.isAttachedToWindow) fill() }, 450)
    }

    /** The four things to do, as round buttons in one line. */
    private fun tiles() {
        val ok = Prefs.access != Access.NONE
        val line = ui.line().apply { gravity = Gravity.TOP }; body.addView(line, ui.lp(-1, -2, 0f, 10, 18, 10, 8))
        fun round(icon: Int, color: Int, name: String, about: String, go: () -> Unit) = line.addView(ui.column().apply {
            gravity = Gravity.CENTER_HORIZONTAL; contentDescription = about; dip(.92f); setOnClickListener { go() }
            addView(ui.icon(icon, color).apply { setPadding(ui.dp(17), ui.dp(17), ui.dp(17), ui.dp(17)); background = ui.ripple(ui.round(ui.tint(color, if (ui.dark) 0x30 else 0x1C), 30)); isDuplicateParentStateEnabled = true }, ui.lp(60, 60))
            addView(ui.label(name, 13).apply { isSingleLine = true; setPadding(0, ui.dp(8), 0, 0) }, ui.lp(-2, -2))
        }, ui.lp(0, -2, 1f))
        round(R.drawable.ic_ai, ui.accent, "Ask AI", "Ask AI about the log") { a.push(AskPage(a)) }
        round(R.drawable.ic_record, ui.red, "Record", "New recording") { if (!ok) a.push(SetupPage(a)) else if (Recorder.file != null) a.open(2) else recordSheet(a) }
        round(R.drawable.ic_busy, ui.green, "What's busy", "Who fills the log") { a.push(if (ok) BusyPage(a) else SetupPage(a)) }
        val on = Filters.all().count { it.enabled && !it.isEmpty }
        round(R.drawable.ic_filter, ui.amber, if (on == 0) "Filters" else "Filters · $on", "Filters, $on on") { a.push(FiltersPage(a)) }
    }

    private fun crashes() {
        val all = Crashes.all()
        val (starts, names, per) = lastWeek(all)
        val week = all.filter { it.time >= starts[0] }
        val g = ui.group(body)
        if (week.isEmpty()) { ui.row(g, "No crashes this week", if (Prefs.watch) "Sift is keeping an eye on it" else "Crash watch is off", ui.badge(R.drawable.ic_ok, ui.green)); return }
        val worst = week.groupBy { it.pkg }.maxByOrNull { it.value.size }!!
        g.addView(ui.column(16, 14, 16, 12).apply {
            background = ui.ripple(); setOnClickListener { a.open(3) }
            addView(ui.line().apply {
                addView(ui.label("Crashes this week", 15, ui.text, true), ui.lp(0, -2, 1f)); addView(ui.label("${week.size}", 15, ui.red, true)) })
            addView(ui.label("Mostly ${Names.label(worst.key)}", 13, ui.dim).apply { setPadding(0, ui.dp(2), 0, 0) })
            addView(Bars(ui, per, names, ui.red), ui.lp(-1, 84, 0f, 0, 10))
        }, LinearLayout.LayoutParams(-1, -2))

        val r = ui.group(body, "Latest")
        all.groupBy { it.pkg }.values.take(4).forEach { l -> crashGroup(a, r, l) }
    }
}

/** The last seven days: when each starts, its name, and how many crashes it had. */
fun lastWeek(all: List<Crash>): Triple<List<Long>, List<String>, List<Int>> {
    val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_YEAR, -6) }
    val starts = (0..6).map { c.timeInMillis.also { c.add(Calendar.DAY_OF_YEAR, 1) } }
    return Triple(starts, starts.map { Clock.weekday(it) }, starts.indices.map { i -> all.count { it.time >= starts[i] && (i == 6 || it.time < starts[i + 1]) } })
}

/** One row for everything one app did wrong. */
fun crashGroup(a: MainActivity, g: ViewGroup, l: List<Crash>) {
    val c = l[0]
    if (l.size == 1) crashRow(a, g, c)
    else a.ui.row(g, Names.label(c.pkg), "${Clock.near(c.time)}\n${c.line}", appIcon(a, c.pkg), countBadge(a.ui, l.size)) { a.push(AppCrashesPage(a, c.pkg)) }
}

fun countBadge(ui: Ui, n: Int, text: String = "$n") = ui.label(text, 13, ui.red, true).apply {
    gravity = Gravity.CENTER; background = ui.round(ui.tint(ui.red, 0x1F), 11); minWidth = ui.dp(28); setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2)); contentDescription = "$n crashes" }

/** A small column chart: one bar a day, the last one is today. */
class Bars(private val ui: Ui, private val values: List<Int>, private val names: List<String>, private val color: Int) : View(ui.a) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f, resources.displayMetrics) }

    init { contentDescription = names.zip(values).filter { it.second > 0 }.joinToString { "${it.first} ${it.second}" }.ifEmpty { "Nothing yet" } }

    override fun onDraw(c: Canvas) {
        val slot = width / values.size.toFloat(); val w = minOf(slot * .62f, ui.dp(26).toFloat()); val top = ui.dp(16).toFloat(); val bottom = height - ui.dp(17).toFloat()
        val most = maxOf(1, values.maxOrNull() ?: 1); val r = ui.dp(4).toFloat()
        values.forEachIndexed { i, v ->
            val x = slot * (i + .5f); val h = if (v == 0) ui.dp(3).toFloat() else maxOf(ui.dp(6).toFloat(), (bottom - top) * v / most); val last = i == values.size - 1
            p.color = if (v == 0) ui.tint(ui.dim, 0x33) else if (last) color else ui.tint(color, 0x66)
            c.drawRoundRect(x - w / 2, bottom - h, x + w / 2, bottom, minOf(r, h / 2), minOf(r, h / 2), p)
            if (v > 0 && (v == most || last)) { t.color = ui.dim; c.drawText(short(v), x.coerceIn(ui.dp(14).toFloat(), width - ui.dp(14).toFloat()), bottom - h - ui.dp(4), t) }
            if (names[i].isNotEmpty()) { t.color = if (last) ui.text else ui.dim; c.drawText(names[i], x.coerceIn(ui.dp(12).toFloat(), width - ui.dp(12).toFloat()), height - ui.dp(3).toFloat(), t) }
        }
    }
    private fun short(v: Int) = if (v < 10_000) "%,d".format(v) else if (v < 1_000_000) "${v / 1000}k" else "%.1fM".format(v / 1e6)
}
