package com.lazyexec.sift

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.text.style.ForegroundColorSpan
import android.text.Spanned
import android.text.SpannableStringBuilder
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

fun length(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
fun plural(n: Int, one: String, many: String = one + "s") = "%,d %s".format(n, if (n == 1) one else many)

/** Shows what is about to be recorded, and starts it. */
fun recordSheet(a: MainActivity, first: Plan = Plan.last) {
    if (Prefs.access == Access.NONE) { a.push(SetupPage(a)); return }
    if (Recorder.file != null) { toast("Already recording"); return }
    val ui = a.ui
    var p = first
    ui.sheet("New recording") { box, d ->
        fun fill() {
            box.removeAllViews()
            val g = ui.group(box)
            p.apps.forEach { pkg -> ui.row(g, Names.label(pkg), pkg, appIcon(a, pkg), ui.button(R.drawable.ic_close, "Remove") { p = p.copy(apps = p.apps - pkg); fill() }) }
            ui.row(g, if (p.apps.isEmpty()) "Pick an app" else "Add another app", if (p.apps.isEmpty()) "Now set to everything on the phone" else null, ui.icon(if (p.apps.isEmpty()) R.drawable.ic_app else R.drawable.ic_plus, ui.accent), ui.go()) {
                pickApp(a, null) { p = p.copy(apps = (p.apps + it).distinct()); fill() }
            }
            val o = ui.group(box)
            fun choice(icon: Int, title: String, values: List<Int>, now: Int, name: (Int) -> String, set: (Int) -> Unit) =
                ui.row(o, title, null, ui.icon(icon, ui.dim), ui.go(name(now))) { ui.pick(title, values.map(name), values.indexOf(now)) { set(values[it]); fill() } }
            choice(R.drawable.ic_level, "Level", (2..7).toList(), p.minPrio, { if (it == 2) "All" else Levels.NAMES[it - 2] + if (it < 7) " and up" else "" }) { p = p.copy(minPrio = it) }
            choice(R.drawable.ic_past, "Start from", listOf(0, 1, 5, 15, 30), p.back, { if (it == 0) "Now" else "$it min ago" }) { p = p.copy(back = it) }
            choice(R.drawable.ic_timer, "Stop after", listOf(0, 1, 5, 15, 30, 60), p.minutes, { if (it == 0) "When I stop it" else "$it min" }) { p = p.copy(minutes = it) }
            val t = ui.group(box)
            if (p.apps.isNotEmpty()) {
                ui.toggle(t, "Open the app", "Goes there right after starting", p.launch) { p = p.copy(launch = it) }
                ui.toggle(t, "Stop when it crashes", "Saves the recording and tells you", p.stopOnCrash) { p = p.copy(stopOnCrash = it) }
            }
            ui.toggle(t, "Floating window", "Live lines on top of other apps", p.floating && Floating.allowed) {
                p = p.copy(floating = it)
                if (it && !Floating.allowed) { toast("Allow Sift to show over other apps"); Floating.ask(a) }
            }
            if (Filters.all().any { it.enabled && !it.isEmpty }) ui.toggle(t, "Use my filters", null, p.filters) { p = p.copy(filters = it) }
            box.addView(ui.pill("Start recording") {
                d.dismiss(); startRecording(a, p)
            }, ui.lp(-1, 48, 0f, 14, 16, 14, 0))
        }
        fill()
    }
}

fun startRecording(a: MainActivity, p: Plan, remember: Boolean = true) {
    if (Prefs.access == Access.NONE) { a.push(SetupPage(a)); return }
    if (Recorder.file != null) { toast("Already recording"); return }
    a.askNotifications()
    Recorder.start(if (p.apps.isEmpty()) p.copy(launch = false, stopOnCrash = false) else p, remember)
    if (p.floating) Floating.show(a)
    if (p.launch && p.apps.isNotEmpty()) a.packageManager.getLaunchIntentForPackage(p.apps[0])?.let { a.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } ?: toast("Open the app yourself")
}

/** The Record tab: what runs now, and what was saved. */
class RecordPage(a: MainActivity) : Page(a) {
    private lateinit var now: LinearLayout
    private lateinit var body: LinearLayout
    private var update: (() -> Unit)? = null
    private var pulse: android.animation.Animator? = null
    private var on = false
    private var saving = false
    private val tick = object : Runnable { override fun run() { update?.let { it(); main.postDelayed(this, 500) } } }

    override fun build() = scroll("Record", null, true) { now = ui.column(); body = ui.column(); it.addView(now); it.addView(body) }
    override fun shown() { view; on = true; showing = null; fill(); Recorder.onChange = { fill() } }
    override fun hidden() { on = false; Recorder.onChange = null; main.removeCallbacks(tick); update = null; pulse?.cancel() }

    private var showing: Any? = null
    private fun fill() {
        val state = listOf(Recorder.file, Recorder.paused)
        // While it runs only the numbers change.
        if (state == showing) { update?.invoke(); return }
        val fresh = showing != null
        showing = state
        main.removeCallbacks(tick); update = null; pulse?.cancel(); now.removeAllViews()
        if (Recorder.file != null) running() else ready()
        if (fresh) now.getChildAt(0).appear()
        saved()
    }

    /** One big button that starts what the lines below it say. */
    private fun ready() {
        val p = Plan.last
        now.addView(ui.column(16, 26, 16, 16).apply {
            gravity = Gravity.CENTER_HORIZONTAL; background = ui.round(ui.card, 22)
            addView(FrameLayout(a).apply {
                background = ui.round(ui.tint(ui.red, if (ui.dark) 0x2E else 0x1C), 48); dip(.92f); contentDescription = "Start recording"
                addView(View(a).apply { background = ui.ripple(ui.round(ui.red, 36), 36); isDuplicateParentStateEnabled = true }, FrameLayout.LayoutParams(ui.dp(72), ui.dp(72), Gravity.CENTER))
                setOnClickListener { it.tick(); startRecording(a, p) }
            }, ui.lp(96, 96))
            addView(ui.label(if (p.apps.isEmpty()) "Record everything" else "Record ${p.label}", 18, ui.text, true).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(16), 0, 0) })
            addView(ui.label(p.about, 13, ui.dim).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(4), 0, ui.dp(16)) })
            addView(ui.line().apply {
                fun small(res: Int, s: String, f: () -> Unit) = addView(ui.line(14, 0, 16, 0).apply {
                    minimumHeight = ui.dp(40); background = ui.ripple(ui.round(ui.field, 20)); dip(); setOnClickListener { f() }
                    addView(ui.icon(res, ui.dim, 18)); addView(ui.label(s, 13, ui.text, true).apply { setPadding(ui.dp(8), 0, 0, 0) })
                }, ui.lp(-2, -2, 0f, 4, 0, 4))
                small(R.drawable.ic_app, "Pick app") { pickApp(a, "Everything on the phone") { x ->
                    Plan.last = if (x.isEmpty()) p.copy(apps = emptyList()) else p.copy(apps = listOf(x), launch = if (p.apps.isEmpty()) true else p.launch); showing = null; fill() } }
                small(R.drawable.ic_tune, "Options") { recordSheet(a, p) }
            }, ui.lp(-2, -2))
        }, ui.lp(-1, -2, 0f, 14, 8, 14))

        val g = ui.group(now, "Quick start")
        ui.row(g, "Catch a crash", "Opens an app and records until it crashes", ui.badge(R.drawable.ic_crash, ui.accent), ui.go()) { pickApp(a, null) { x -> startRecording(a, Plan(listOf(x), stopOnCrash = true, launch = true), false) } }
        val r = ui.row(g, "Save the last 5 minutes", LAST, ui.badge(R.drawable.ic_past, ui.accent), ui.go()) { v -> last(v) }
        r.findViewWithTag<TextView>("sub").setSingleLine()
        ui.row(g, "One minute of everything", "Stops by itself", ui.badge(R.drawable.ic_timer, ui.accent), ui.go()) { startRecording(a, Plan(minutes = 1), false) }
    }

    private fun last(row: View) {
        if (Prefs.access == Access.NONE) { a.push(SetupPage(a)); return }
        if (saving) return
        saving = true; row.setSub("Reading the log…")
        work({ runCatching { Recorder.past(5).let { if (it.isEmpty()) null else Recorder.save(it, "Last 5 minutes") } } }) { r ->
            saving = false; row.setSub(LAST)
            r.onFailure { toast(it.message ?: "Could not read the log") }.onSuccess { f -> if (f == null) toast("Nothing was logged in that time") else if (on) { saved(); a.push(RecordingPage(a, f)) } else toast("Saved to recordings") }
        }
    }

    private fun running() {
        val color = if (Recorder.paused) ui.dim else ui.red
        val g = ui.column(0, 16, 0, 10).apply { background = ui.round(ui.card, 22); clipToOutline = true }
        now.addView(g, ui.lp(-1, -2, 0f, 14, 8, 14))
        val pkg = Recorder.plan.apps.firstOrNull()
        val dot = View(a).apply { background = ui.round(color, 5) }
        g.addView(ui.line(18, 0, 18, 0).apply {
            addView(dot, ui.lp(10, 10, 0f, 0, 0, 10))
            addView(ui.label(if (Recorder.paused) "Paused" else "Recording", 13, color, true), ui.lp(0, -2, 1f))
            if (pkg != null) addView(appIcon(a, pkg), ui.lp(22, 22, 0f, 0, 0, 8))
            addView(ui.label(Recorder.plan.label, 13, ui.dim).apply { isSingleLine = true; maxWidth = ui.dp(170); ellipsize = TextUtils.TruncateAt.END })
        })
        if (!Recorder.paused) pulse = android.animation.ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, .25f).apply { duration = 800; repeatMode = android.animation.ValueAnimator.REVERSE; repeatCount = -1; start() }
        val time = ui.label("", 46).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL); fontFeatureSettings = "tnum"; includeFontPadding = false; gravity = Gravity.CENTER; setPadding(0, ui.dp(14), 0, ui.dp(10)) }
        g.addView(time, LinearLayout.LayoutParams(-1, -2))
        val wave = Wave(ui); g.addView(wave, ui.lp(-1, 44, 0f, 18, 0, 18))
        val numbers = ArrayList<TextView>()
        g.addView(ui.line(10, 12, 10, 4).apply { listOf("Lines", "Errors", "Marks", "Size").forEach { s -> addView(ui.column().apply {
            gravity = Gravity.CENTER_HORIZONTAL; numbers += ui.label("0", 16, ui.text, true).apply { fontFeatureSettings = "tnum" }.also { addView(it, ui.lp(-2, -2)) }; addView(ui.label(s, 12, ui.dim), ui.lp(-2, -2)) }, ui.lp(0, -2, 1f)) } })
        val news = ui.label("", 11, ui.dim).apply { typeface = Typeface.MONOSPACE; setLines(3); setHorizontallyScrolling(true); background = ui.round(ui.field, 12); setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9)) }
        g.addView(news, ui.lp(-1, -2, 0f, 14, 8, 14, 10))
        g.addView(ui.line(10, 0, 10, 0).apply {
            fun act(icon: Int, name: String, main: Boolean = false, hold: (() -> Unit)? = null, f: () -> Unit) = addView(ui.column(2, 4, 2, 4).apply {
                gravity = Gravity.CENTER_HORIZONTAL; contentDescription = name; dip(.92f); setOnClickListener { it.tick(); f() }; if (hold != null) setOnLongClickListener { hold(); true }
                addView(ui.icon(icon, if (main) 0xFFFFFFFF.toInt() else ui.text).apply { val p = ui.dp(if (main) 15 else 13); setPadding(p, p, p, p); background = ui.ripple(ui.round(if (main) ui.red else ui.field, 27)); isDuplicateParentStateEnabled = true }, ui.lp(if (main) 54 else 48, if (main) 54 else 48))
                addView(ui.label(name, 12, ui.dim).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(5), 0, 0) })
            }, ui.lp(0, -2, 1f))
            if (Recorder.paused) act(R.drawable.ic_play, "Resume") { Recorder.pause(false); fill() } else act(R.drawable.ic_pause, "Pause") { Recorder.pause(true); fill() }
            act(R.drawable.ic_flag, "Mark", hold = { ui.prompt("Add a mark", "What just happened?", "", about = "It is saved with the time, so you can jump to it later.") { Recorder.mark(it) } }) { Recorder.mark(); update?.invoke(); toast("Marked. Hold the button to give it a name.") }
            act(R.drawable.ic_floating, "Float") { if (Floating.allowed) { if (Floating.isShown) Floating.hide() else Floating.show(a) } else { toast("Allow Sift to show over other apps"); Floating.ask(a) } }
            act(R.drawable.ic_stop, "Stop", true) { Recorder.stop()?.let { f -> fill(); a.push(RecordingPage(a, f)) } }
        })
        update = {
            Recorder.run {
                time.text = length(took)
                numbers[0].text = "%,d".format(count); numbers[1].text = "%,d".format(errors); numbers[1].setTextColor(if (errors > 0) ui.red else ui.text); numbers[2].text = "$marks"; numbers[3].text = size(size)
                news.text = problem.ifEmpty { recent().takeLast(3).joinToString("\n") { l -> (if (l.tag == MARK) "" else l.tag + ": ") + l.msg.replace('\n', ' ').take(120) }.ifEmpty { if (paused) "Paused" else "Waiting for the first line…" } }
            }
            wave.invalidate()
        }
        update!!()
        main.postDelayed(tick, 500)
    }

    private fun saved() {
        body.removeAllViews()
        val all = Recorder.list()
        if (all.isEmpty()) { if (Recorder.file == null) body.addView(ui.label("Recordings are kept here. They go on when you leave Sift.", 13, ui.dim).apply { gravity = Gravity.CENTER; setPadding(ui.dp(28), ui.dp(20), ui.dp(28), 0) }, LinearLayout.LayoutParams(-1, -2)); return }
        val g = ui.group(body, "Saved · ${size(all.sumOf { it.length() })}")
        all.forEach { f ->
            val m = Recorder.meta(f)
            val about = SpannableStringBuilder(if (m == null) "${Clock.near(f.lastModified())} · ${size(f.length())}" else "${Clock.near(m.since)} · ${length(m.took)} · ${size(f.length())}")
            // Colour only for what went wrong.
            fun add(s: String, c: Int) { about.append(if ('\n' in about) " · " else "\n"); val i = about.length; about.append(s); about.setSpan(ForegroundColorSpan(c), i, about.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            if (m != null) { if (m.crashes > 0) add(plural(m.crashes, "crash", "crashes"), ui.red); if (m.errors > 0) add(plural(m.errors, "error"), ui.amber); if (m.marks > 0) add(plural(m.marks, "mark"), ui.accent); if ('\n' !in about) add("No errors", ui.dim) }
            ui.row(g, Recorder.title(f), about, m?.apps?.firstOrNull()?.let { appIcon(a, it) } ?: ui.badge(R.drawable.ic_logs), ui.button(R.drawable.ic_more, "More", ui.dim) { menu(f, m) }) { a.push(RecordingPage(a, f)) }
        }
    }

    private companion object { const val LAST = "Something just happened? Keep it." }
    private fun size(b: Long) = if (b < 1 shl 20) "${b / 1024 + 1} KB" else "%.1f MB".format(b / 1048576.0)

    private fun menu(f: File, m: Meta?) = ui.pick(Recorder.title(f), listOf("Share as ZIP", "Save ZIP to a folder", "Save as text file", "Rename", "Delete")) {
        val info = m?.apps?.joinToString("") { p -> Export.appInfo(p) } ?: ""
        when (it) {
            0 -> Export.shareZip(a, f, info)
            1 -> a.create(f.nameWithoutExtension + ".zip", "application/zip") { u -> work({ a.contentResolver.openOutputStream(u)!!.use { o -> Export.zip(o, f, info) } }) { toast("Saved") } }
            2 -> a.create(f.nameWithoutExtension + ".txt", "text/plain") { u -> work({ a.contentResolver.openOutputStream(u)!!.use { o -> f.inputStream().use { i -> i.copyTo(o) } } }) { toast("Saved") } }
            3 -> ui.prompt("Rename", "Name", Recorder.title(f)) { n -> if (!Recorder.rename(f, n)) toast("That name can not be used"); saved() }
            4 -> ui.confirm("Delete this recording?", "It can not be brought back.", "Delete") { Recorder.delete(f); saved() }
        }
    }
}

/** How much was logged in each of the last seconds, newest on the right. Red where errors were. */
class Wave(private val ui: Ui) : View(ui.a) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    init { contentDescription = "Lines a second" }
    override fun onDraw(c: android.graphics.Canvas) {
        val (n, bad) = Recorder.beats(); val slot = width / n.size.toFloat(); val w = slot * .56f
        val most = Math.sqrt(maxOf(20, n.maxOrNull() ?: 0).toDouble()); val mid = height / 2f
        for (i in n.indices) {
            val h = maxOf(w, (height * Math.sqrt(n[i].toDouble()) / most).toFloat()); val x = slot * i + (slot - w) / 2
            p.color = if (n[i] == 0) ui.tint(ui.dim, 0x40) else if (bad[i]) ui.red else ui.tint(ui.accent, if (Recorder.paused) 0x66 else 0xCC)
            c.drawRoundRect(x, mid - h / 2, x + w, mid + h / 2, w / 2, w / 2, p)
        }
    }
}

/** A small window with the newest recorded lines, on top of whatever app is being tested. */
object Floating {
    private var wm = app.getSystemService(WindowManager::class.java)
    private var box: LinearLayout? = null
    private lateinit var title: TextView
    private lateinit var text: TextView
    private lateinit var pause: ImageView
    private lateinit var at: WindowManager.LayoutParams

    val allowed get() = Settings.canDrawOverlays(app)
    val isShown get() = box != null
    fun ask(a: MainActivity) = runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${BuildConfig.APPLICATION_ID}"))) }.onFailure { toast("Allow it in the phone's app settings") }

    private fun dp(v: Int) = (v * app.resources.displayMetrics.density + .5f).toInt()
    private fun icon(res: Int, name: String, color: Int = 0xFFE9EAEC.toInt(), f: () -> Unit) = ImageView(app).apply {
        setImageResource(res); setColorFilter(color); contentDescription = name; setPadding(dp(9), dp(9), dp(9), dp(9)); setOnClickListener { f() }
    }

    @Suppress("ClickableViewAccessibility")
    fun show(on: Context = app) {
        if (box != null || !allowed) return
        // Shown on the screen it was asked from: that may be a second display.
        val d = if (android.os.Build.VERSION.SDK_INT >= 30) runCatching { on.display }.getOrNull() else null
        wm = (if (d == null || android.os.Build.VERSION.SDK_INT < 30) app else app.createDisplayContext(d).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)).getSystemService(WindowManager::class.java)
        val b = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL; clipToOutline = true
            background = GradientDrawable().apply { setColor(0xE617181B.toInt()); cornerRadius = dp(16).toFloat(); setStroke(dp(1), 0x33FFFFFF) }
        }
        title = TextView(app).apply { setTextColor(0xFFE9EAEC.toInt()); textSize = 12f; typeface = MEDIUM; isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(14), 0, dp(4), 0) }
        text = TextView(app).apply { setTextColor(0xFFC9CDD3.toInt()); textSize = 10f; typeface = Typeface.MONOSPACE; setPadding(dp(14), 0, dp(12), dp(10)); minLines = 9; maxLines = 9; setHorizontallyScrolling(true); gravity = Gravity.BOTTOM }
        pause = icon(R.drawable.ic_pause, "Pause") { Recorder.pause(!Recorder.paused); update() }
        val s = LinearLayout.LayoutParams(dp(38), dp(38))
        b.addView(LinearLayout(app).apply { gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(icon(R.drawable.ic_flag, "Mark") { Recorder.mark(); update() }, s); addView(pause, s)
            addView(icon(R.drawable.ic_stop, "Stop recording", 0xFFFF6961.toInt()) { Recorder.stop(); toast("Recording saved"); hide() }, s)
            addView(icon(R.drawable.ic_close, "Hide window") { hide() }, s)
        })
        b.addView(text, LinearLayout.LayoutParams(-1, -2))
        val wide = app.resources.displayMetrics.widthPixels
        at = WindowManager.LayoutParams(minOf(wide - dp(24), dp(380)), -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = dp(12); y = dp(90) }
        // Drag it by the title or the text; a tap on the text folds it away.
        var dx = 0f; var dy = 0f; var moved = false
        val drag = View.OnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = at.x - e.rawX; dy = at.y - e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> { val nx = (e.rawX + dx).toInt(); val ny = (e.rawY + dy).toInt()
                    if (moved || Math.abs(nx - at.x) + Math.abs(ny - at.y) > dp(6)) { moved = true; at.x = nx; at.y = maxOf(0, ny); box?.let { wm.updateViewLayout(it, at) } } }
                MotionEvent.ACTION_UP -> if (!moved) { text.visibility = if (text.visibility == View.VISIBLE) View.GONE else View.VISIBLE; v.performClick(); update() }
            }
            true
        }
        title.setOnTouchListener(drag); text.setOnTouchListener(drag)
        runCatching { wm.addView(b, at); box = b; update() }.onFailure { toast("The phone did not allow the window") }
    }

    fun hide() { box?.let { runCatching { wm.removeView(it) } }; box = null }

    /** Called by the recorder, at most twice a second. */
    fun update() {
        if (box == null) return
        if (Recorder.file == null) { hide(); return }
        title.text = Recorder.problem.ifEmpty { (if (Recorder.paused) "Paused" else length(Recorder.took)) + "  ·  ${plural(Recorder.count, "line")}" + if (Recorder.errors > 0) "  ·  ${plural(Recorder.errors, "error")}" else "" }
        pause.setImageResource(if (Recorder.paused) R.drawable.ic_play else R.drawable.ic_pause)
        if (text.visibility != View.VISIBLE) return
        val l = Recorder.recent().takeLast(9)
        text.text = if (l.isEmpty()) Recorder.problem.ifEmpty { "Waiting for ${Recorder.plan.label}…" } else android.text.SpannableStringBuilder().apply {
            l.forEachIndexed { i, x ->
                if (i > 0) append('\n')
                val s = length
                append(Levels.letter(x.prio)).append(' ').append(x.tag.take(16)).append(": ").append(x.msg.replace('\n', ' ').take(90))
                if (x.prio >= 5) setSpan(android.text.style.ForegroundColorSpan(if (x.prio == 5) 0xFFFFB340.toInt() else 0xFFFF6961.toInt()), s, length, 0)
            }
        }
    }
}

/** Quick settings: start the last kind of recording, or stop. */
class RecordTile : TileService() {
    override fun onStartListening() = draw()

    private fun draw() {
        val t = qsTile ?: return
        val on = Recorder.file != null
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = if (on) "Stop recording" else "Record logs"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (on) Recorder.plan.label else Plan.last.label
        t.updateTile()
    }

    override fun onClick() {
        if (Recorder.file != null) { Recorder.stop(); toast("Recording saved") }
        // Without root or Shizuku, Android gives logs only to an app that is on screen.
        else if (Prefs.access == Access.NONE || Prefs.access == Access.DIRECT) {
            val i = Intent(this, MainActivity::class.java).setAction("record").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 9, i, android.app.PendingIntent.FLAG_IMMUTABLE))
            else @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") startActivityAndCollapse(i)
        } else { Recorder.start(Plan.last.copy(launch = false)); if (Plan.last.floating) Floating.show() }
        draw()
    }
}

/** Who fills the log? Often the app that keeps the phone awake. */
class BusyPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    private class App(val uid: Int) { var n = 0; var bad = 0; val tags = HashMap<String, Int>() }

    override fun build() = scroll("What's busy", "Counting the last 10 minutes…", actions = listOf(ui.button(R.drawable.ic_past, "Count again") { loading(); count() })) { body = ui.column(); it.addView(body); loading() }
    private fun loading() { body.removeAllViews(); drawn = false; ui.group(body).addView(Loading(ui, Loading.Kind.ROWS, 9)) }
    private var drawn = false
    private var on = false
    private var tries = 0
    override fun shown() { view.findViewWithTag<View>("sub").setOnClickListener { if (Live.state is Live.State.Failed) Live.restart(false) }; on = true; tries = 0; if (Prefs.access != Access.NONE) Live.hold("busy"); main.postDelayed(::count, if (Live.total > 0) 300 else 1500) }
    override fun hidden() { on = false; Live.release("busy") }

    private fun count() = Live.snapshot(false) { all ->
        if (!on) return@snapshot
        // The oldest lines come first: count once the log has caught up with now.
        val now = System.currentTimeMillis()
        if (all.subList(maxOf(0, all.size - 2000), all.size).none { it.buffer != Buffers.KERNEL && it.time > now - 5000 } && (all.isEmpty() || tries++ < 10)) {
            val s = Live.state
            view.setSub(if (s is Live.State.Failed) s.why else "Counting the last 10 minutes…")
            if (s is Live.State.Failed) body.removeAllViews() else if (body.childCount == 0) loading()
            main.postDelayed(::count, 1000); return@snapshot
        }
        work({
            val from = System.currentTimeMillis() - 600_000
            val m = HashMap<Int, App>(); var n = 0; var first = Long.MAX_VALUE
            for (l in all) if (l.time >= from && l.buffer != Buffers.KERNEL) { n++; first = minOf(first, l.time); m.getOrPut(l.uid) { App(l.uid) }.apply { this.n++; if (l.prio >= 6) bad++; tags.merge(l.tag, 1, Int::plus) } }
            Triple(m.values.sortedByDescending { it.n }.take(20), n, maxOf(1.0, (System.currentTimeMillis() - first) / 60_000.0))
        }) { (l, n, minutes) -> draw(l, n, minutes) }
    }

    private fun draw(l: List<App>, n: Int, minutes: Double) {
        body.removeAllViews()
        view.setSub(if (n == 0) "Nothing was logged in the last 10 minutes" else "%,d lines, about %,d a minute".format(n, (n / minutes).toInt()))
        if (n == 0) return
        if (!drawn) body.appear()
        drawn = true
        val g = ui.group(body)
        l.forEach { x ->
            val pkg = Names.packages(x.uid).singleOrNull()
            val name = if (pkg != null) Names.label(pkg) else Names.of(x.uid)
            val r = ui.row(g, name, plural(x.n, "line") + (if (x.bad > 0) " · ${plural(x.bad, "error")}" else ""), if (pkg != null) appIcon(a, pkg) else ui.badge(R.drawable.ic_chip), ui.label("${maxOf(1, x.n * 100L / n)}%", 14, ui.dim).apply { gravity = Gravity.END; layoutParams = ui.lp(38, -2) }) { open(x, pkg, name) }
            (r.getChildAt(1) as ViewGroup).addView(LinearLayout(a).apply {
                background = ui.round(ui.field, 2)
                addView(View(a).apply { background = ui.round(ui.accent, 2) }, LinearLayout.LayoutParams(0, -1, x.n.toFloat())); addView(View(a), LinearLayout.LayoutParams(0, -1, (l[0].n - x.n).toFloat()))
            }, ui.lp(-1, 4, 0f, 0, 7))
        }
    }

    private fun open(x: App, pkg: String?, name: String) {
        val tags = x.tags.entries.sortedByDescending { it.value }.take(4)
        ui.sheet(name) { p, d ->
            val t = ui.group(p, "Writes the most")
            tags.forEach { (k, v) -> ui.row(t, k.ifEmpty { "(no tag)" }, null, end = ui.label("%,d".format(v), 14, ui.dim)) }
            val g = ui.group(p)
            fun add(including: Boolean) { Filters.put(Filter(System.nanoTime(), if (including) name else "Hide $name", including = including, pkg = pkg ?: "", uid = if (pkg == null) "${x.uid}" else "")); d.dismiss(); a.openLogs() }
            ui.row(g, "Show only this in Logs", null, ui.icon(R.drawable.ic_filter, ui.accent)) { add(true) }
            ui.row(g, "Hide this from Logs", null, ui.icon(R.drawable.ic_mute, ui.accent)) { add(false) }
            if (pkg != null) {
                ui.row(g, "Record it", null, ui.icon(R.drawable.ic_record, ui.accent)) { d.dismiss(); recordSheet(a, Plan(listOf(pkg))) }
                ui.row(g, "App info", null, ui.icon(R.drawable.ic_launch, ui.accent)) { d.dismiss(); appInfo(a, pkg) }
            }
        }
    }
}

fun appInfo(a: MainActivity, pkg: String) = runCatching { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }.onFailure { toast("Not installed") }

/** Everything about one line. */
fun lineSheet(a: MainActivity, l: LogLine, live: Boolean, around: (() -> Unit)?) {
    val ui = a.ui
    val pkg = Names.packages(l.uid).singleOrNull()
    val kernel = l.buffer == Buffers.KERNEL
    val name = if (kernel) "Kernel" else if (pkg != null) Names.label(pkg) else Names.of(l.uid)
    ui.sheet(null) { p, d ->
        ui.row(p, name, pkg ?: if (kernel) "Linux itself" else "Part of Android", (if (pkg != null) appIcon(a, pkg) else ui.badge(R.drawable.ic_chip)),
            ui.label(Levels.NAMES[l.prio.coerceIn(2, 7) - 2], 13, ui.level(l.prio), true)).setPadding(ui.dp(24), ui.dp(4), ui.dp(24), ui.dp(8))
        p.addView(ui.label(l.msg.take(20_000), 13).apply { typeface = Typeface.MONOSPACE; background = ui.round(ui.card, 14); setTextIsSelectable(true); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14)) }, ui.lp(-1, -2, 0f, 14, 4, 14, 0))
        fun fact(k: String, v: String) = p.addView(ui.line(28, 5, 28, 5).apply {
            addView(ui.label(k, 13, ui.dim), ui.lp(84, -2)); addView(ui.label(v, 13).apply { setTextIsSelectable(true) }, ui.lp(0, -2, 1f)) })
        p.addView(View(a), ui.lp(1, 8))
        fact("Time", Clock.full(l.time)); fact("Tag", l.tag.ifEmpty { "None" })
        if (!kernel) fact("Process", "${l.pid}, thread ${l.tid}, user id ${l.uid}")
        if (live) fact("Source", Buffers.name(l.buffer))
        p.addView(ui.line(8, 8, 8, 0).apply {
            fun act(icon: Int, s: String, f: () -> Unit) = addView(ui.column(2, 10, 2, 10).apply {
                gravity = Gravity.CENTER_HORIZONTAL; background = ui.ripple(null, 14); contentDescription = s; setOnClickListener { d.dismiss(); f() }
                addView(ui.icon(icon, ui.accent, 22)); addView(ui.label(s, 12, ui.dim).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(5), 0, 0) })
            }, ui.lp(0, -2, 1f))
            act(R.drawable.ic_copy, "Copy") { ui.copy(l.export()) }
            act(R.drawable.ic_ai, "Explain") { a.push(AiPage(a, listOf(l), "What does this log line mean? Should I worry about it?", "One line from ${l.tag}")) }
            if (around != null) act(R.drawable.ic_logs, "Around it", around)
            act(R.drawable.ic_filter, "Filter") {
                val items = arrayListOf<Pair<String, Filter>>("Show only this tag" to Filter(System.nanoTime(), l.tag, tag = l.tag), "Hide this tag" to Filter(System.nanoTime(), "Hide ${l.tag}", including = false, tag = l.tag),
                    "Hide messages like this" to alike(l))
                if (pkg != null) { items += "Show only $name" to Filter(System.nanoTime(), name, pkg = pkg); items += "Hide $name" to Filter(System.nanoTime(), "Hide $name", including = false, pkg = pkg) }
                ui.pick("Filter", items.map { it.first }) { i -> Filters.put(items[i].second); toast("Filter added"); a.openLogs() }
            }
            if (pkg != null) act(R.drawable.ic_record, "Record") { recordSheet(a, Plan(listOf(pkg))) }
        })
    }
}
