package com.lazyexec.sift

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import rikka.shizuku.Shizuku

fun crashRow(a: MainActivity, g: ViewGroup, c: Crash) = a.ui.row(g, Names.label(c.pkg), "${Clock.near(c.time)}\n${c.line}",
    start = appIcon(a, c.pkg)) { _ -> a.push(CrashPage(a, c)) }

fun appIcon(a: MainActivity, pkg: String) = ImageView(a).apply { layoutParams = a.ui.lp(38, 38); Names.icon(pkg)?.let(::setImageDrawable) ?: run { setImageResource(R.drawable.ic_crash); setColorFilter(a.ui.dim) } }

/** Root, Shizuku or a computer: whichever the phone has. */
class SetupPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    private var busy = ""
    private val shizuku = Shizuku.OnRequestPermissionResultListener { _, r -> main.post { if (r == PackageManager.PERMISSION_GRANTED) use(Access.SHIZUKU) else { busy = ""; toast("Shizuku said no"); fill() } } }

    override fun build() = scroll("Log access", "Android hides system logs from normal apps. Pick one way to unlock them.") { body = ui.column(); it.addView(body) }
    override fun shown() {
        view; Shizuku.addRequestPermissionResultListener(shizuku)
        // Shizuku answers while its own dialog still covers us, when nobody is listening.
        if (busy == Access.SHIZUKU.name) { busy = ""; if (Launcher.shizukuGranted) return use(Access.SHIZUKU) }
        fill()
    }
    override fun hidden() { Shizuku.removeRequestPermissionResultListener(shizuku) }

    private fun fill() {
        body.removeAllViews()
        val now = Prefs.access
        fun way(x: Access, icon: Int, name: String, about: String, act: () -> Unit) {
            val on = now == x
            ui.row(ui.group(body), name, if (busy == x.name) "Checking…" else about, ui.icon(icon, if (on) ui.accent else ui.dim), if (busy == x.name) ui.spinner() else if (on) ui.label("In use", 13, ui.accent, true) else ui.go()) { act() }
        }
        way(Access.ROOT, R.drawable.ic_root, "Root", "Everything, including live kernel logs (dmesg). Survives a restart.") { use(Access.ROOT) }
        way(Access.SHIZUKU, R.drawable.ic_shizuku, "Shizuku", when {
            !Launcher.shizukuInstalled -> "No root needed. Get the free Shizuku app first."
            !Launcher.shizukuRunning -> "Installed, but not started. Tap to open it."
            else -> "No root needed. Start Shizuku again after each phone restart."
        }) {
            when {
                Launcher.shizukuGranted -> use(Access.SHIZUKU)
                Launcher.shizukuRunning -> { busy = Access.SHIZUKU.name; fill(); runCatching { Shizuku.requestPermission(7) }.onFailure { busy = ""; toast("This Shizuku version is too old"); fill() } }
                Launcher.shizukuInstalled -> a.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(a::startActivity) ?: toast("Open Shizuku and start it")
                else -> web("https://shizuku.rikka.app/download/")
            }
        }
        way(Access.DIRECT, R.drawable.ic_usb, "One command from a computer", if (Launcher.hasReadLogs) "The permission is there. Tap to use it." else "No root and no extra app. Run it once.") { if (Launcher.hasReadLogs) use(Access.DIRECT) else adb() }
        body.addView(ui.label("Without root, Android does not let any app follow the kernel log. On Android 13 and newer the computer way also makes Android ask you to allow log access each time.", 13, ui.dim).apply { setPadding(ui.dp(28), ui.dp(16), ui.dp(28), 0) })

        val w = ui.group(body, "In the background")
        ui.toggle(w, "Watch for crashes", "Sleeps until something crashes, so it hardly uses battery", Prefs.watch) {
            if (it && Prefs.access == Access.NONE) { toast("Choose an access method first"); main.postDelayed(::fill, 250) }
            else { Prefs.watch = it; if (it) { a.askNotifications(); WatchService.start(a) } else WatchService.refresh(a) }
        }
    }

    private fun web(url: String) { try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: ActivityNotFoundException) { toast(url) } }

    private fun adb() {
        val cmd = "adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.READ_LOGS"
        ui.sheet("Run this once") { p, d ->
            p.addView(ui.label("Turn on USB debugging, connect the phone to a computer that has adb, and run:", 15, ui.dim).apply { setPadding(ui.dp(28), ui.dp(4), ui.dp(28), ui.dp(12)) })
            p.addView(ui.label(cmd, 13).apply { typeface = Typeface.MONOSPACE; background = ui.round(ui.field, 14); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14)); setTextIsSelectable(true) }, ui.lp(-1, -2, 0f, 16, 0, 16, 10))
            p.addView(ui.label("Android closes Sift when the permission arrives. Just open it again.", 13, ui.dim).apply { setPadding(ui.dp(28), 0, ui.dp(28), ui.dp(14)) })
            p.addView(ui.line(16, 0, 16, 0).apply { addView(ui.pill("Copy", false) { ui.copy(cmd) }, ui.lp(0, 48, 1f, 0, 0, 5)); addView(ui.pill("Check") { d.dismiss(); if (Launcher.hasReadLogs) use(Access.DIRECT) else toast("Not granted yet") }, ui.lp(0, 48, 1f, 5)) })
        }
    }

    /** KernelSU and APatch never ask: they hide root until the app is switched on by hand. */
    private fun noRoot() = ui.sheet("Root was not granted") { p, d ->
        p.addView(ui.label("KernelSU or APatch: these do not ask. Open the manager, go to Superuser, find Sift and switch it on.\n\n" +
            "Magisk: open Superuser and switch Sift on. If it is not in the list, tap Try again and choose Grant.\n\n" +
            "No root on this phone? Use Shizuku or the computer way instead.", 15, ui.dim).apply { setPadding(ui.dp(28), ui.dp(4), ui.dp(28), ui.dp(16)) })
        p.addView(ui.line(16, 0, 16, 0).apply { addView(ui.pill("Close", false) { d.dismiss() }, ui.lp(0, 48, 1f, 0, 0, 5)); addView(ui.pill("Try again") { d.dismiss(); use(Access.ROOT) }, ui.lp(0, 48, 1f, 5)) })
    }

    private fun use(x: Access) {
        busy = x.name; fill()
        work({ runCatching { Launcher.probe(x) } }) { r ->
            busy = ""
            val got = r.getOrNull()
            if (got?.get("logd") == "1") {
                val fresh = Prefs.access != x
                Prefs.access = x
                if (x == Access.ROOT && fresh) Prefs.buffers = Prefs.buffers + Buffers.KERNEL
                if (x != Access.ROOT) Prefs.buffers = (Prefs.buffers - Buffers.KERNEL).ifEmpty { setOf(0, 3, 4) }
                if (!prefs.contains("watch")) { Prefs.watch = true; a.askNotifications() }
                WatchService.restart(); Live.restart(true)
                toast("Ready")
            } else if (x == Access.ROOT) noRoot() else toast(r.exceptionOrNull()?.message ?: "It did not work. Try again.")
            fill()
        }
    }
}

class CrashesPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    private var query = ""
    private var sort = 0
    private val field by lazy { ui.input("Search apps or errors").apply { isSingleLine = true; visibility = View.GONE; onText { q -> query = q.trim(); if (::body.isInitialized) fill() } } }
    override fun build() = scroll("Crashes", null, true, listOf(ui.button(R.drawable.ic_search, "Search") { a.toggleSearch(field) { query = "" } }, ui.button(R.drawable.ic_sort, "Sort") { ui.pick("Sort by", listOf("Newest", "Most crashes", "Name"), sort) { sort = it; fill() } },
        ui.button(R.drawable.ic_trash, "Clear all") { if (Crashes.all().isNotEmpty()) ui.confirm("Clear all crashes?", "Their reports are deleted from this phone.", "Clear") { Crashes.remove(Crashes.all().map { it.id }.toSet()) } })) {
        it.addView(field, ui.lp(-1, -2, 0f, 14, 2, 14, 0))
        body = ui.column(); it.addView(body)
    }
    override fun shown() { view; Crashes.onChange = ::fill; fill() }
    override fun hidden() { Crashes.onChange = null }

    private fun fill() {
        body.removeAllViews()
        var groups = Crashes.all().filter { query.isEmpty() || it.pkg.contains(query, true) || it.title.contains(query, true) || Names.label(it.pkg).contains(query, true) }.groupBy { it.pkg }.values.toList()
        groups = when (sort) { 1 -> groups.sortedByDescending { it.size }; 2 -> groups.sortedBy { Names.label(it[0].pkg).lowercase() }; else -> groups }
        if (groups.isEmpty()) {
            body.addView(ui.nothing(if (query.isEmpty()) R.drawable.ic_crash else R.drawable.ic_search, if (query.isNotEmpty()) "Nothing matches" else if (Prefs.watch) "No crashes yet. Good." else "Crash watch is off.\nTurn it on from Home.")); return
        }
        val g = ui.group(body)
        groups.take(200).forEach { crashGroup(a, g, it) }
    }
}

fun crashIcon(t: CrashType) = when (t) { CrashType.JAVA -> R.drawable.ic_crash; CrashType.NATIVE -> R.drawable.ic_chip; CrashType.ANR -> R.drawable.ic_freeze }

class AppCrashesPage(a: MainActivity, private val pkg: String) : Page(a) {
    private lateinit var body: LinearLayout
    private val opened = HashSet<String>()
    override fun build() = scroll(Names.label(pkg), actions = listOf(ui.button(R.drawable.ic_trash, "Delete these") {
        ui.confirm("Delete all crashes of this app?", "Their reports are deleted from this phone.", "Delete") { Crashes.onChange = null; Crashes.remove(mine().map { it.id }.toSet()); a.pop() } })) { body = ui.column(); it.addView(body) }
    override fun shown() { view; Crashes.onChange = ::fill; fill() }
    override fun hidden() { Crashes.onChange = null }
    private fun mine() = Crashes.all().filter { it.pkg == pkg }

    private fun fill() {
        body.removeAllViews()
        val all = mine()
        if (all.isEmpty()) { body.addView(ui.nothing(R.drawable.ic_ok, "No crashes left here.")); return }
        val (starts, names, per) = lastWeek(all)
        val info = runCatching { a.packageManager.getPackageInfo(pkg, 0) }.getOrNull()
        val card = ui.group(body)
        ui.row(card, if (all.size == 1) "1 crash" else "${all.size} crashes", "Last one ${Clock.near(all[0].time).replaceFirstChar { it.lowercase() }}\n" + (info?.let { "Version ${it.versionName}" } ?: "Not installed"), appIcon(a, pkg))
        if (all[0].time >= starts[0]) card.addView(Bars(ui, per, names, ui.red), ui.lp(-1, 84, 0f, 16, 2, 16, 12))

        val muted = pkg in Prefs.muted; val open = a.packageManager.getLaunchIntentForPackage(pkg)
        body.addView(ui.line(14, 10, 14, 0).apply {
            fun act(res: Int, name: String, on: Boolean = false, f: () -> Unit) = tile(ui, this, res, name, on, f)
            if (open != null) act(R.drawable.ic_launch, "Open") { a.startActivity(open) }
            if (info != null) act(R.drawable.ic_record, "Record") { recordSheet(a, Plan(listOf(pkg), stopOnCrash = true, launch = true)) }
            act(R.drawable.ic_mute, if (muted) "Ignored" else "Ignore", muted) { Prefs.muted = if (muted) Prefs.muted - pkg else Prefs.muted + pkg; toast(if (muted) "Watching this app again" else "New crashes of this app are ignored"); fill() }
            if (info != null) act(R.drawable.ic_app, "App info") { appInfo(a, pkg) }
        })

        // The same problem again and again is one row; a tap shows every time it happened.
        val g = ui.group(body, "What went wrong")
        all.groupBy { "${it.type}|${it.problem.key}" }.entries.take(100).forEach { (key, l) ->
            val c = l[0]; val on = key in opened
            val end = if (l.size == 1) ui.go() else ui.line().apply { addView(countBadge(ui, l.size, "×${l.size}")); addView(ui.icon(R.drawable.ic_go, ui.dim, 16).apply { rotation = if (on) -90f else 90f }, ui.lp(16, 16, 0f, 6)) }
            ui.row(g, c.problem.name, "${c.problem.why.take(160)}\n${Clock.near(c.time)}", ui.badge(crashIcon(c.type), if (c.type == CrashType.ANR) ui.amber else ui.red), end) {
                if (l.size == 1) a.push(CrashPage(a, c)) else { if (!opened.remove(key)) opened += key; fill() }
            }
            if (on) l.take(50).forEach { x -> g.addView(ui.line(68, 0, 16, 0).apply {
                minimumHeight = ui.dp(44); background = ui.ripple(); setOnClickListener { a.push(CrashPage(a, x)) }
                addView(ui.label(Clock.near(x.time), 14), ui.lp(0, -2, 1f)); addView(ui.icon(R.drawable.ic_go, ui.dim, 16))
            }, LinearLayout.LayoutParams(-1, -2)) }
        }
        body.addView(ui.label(pkg, 12, ui.dim).apply { gravity = Gravity.CENTER; setPadding(ui.dp(28), ui.dp(16), ui.dp(28), ui.dp(4)); setOnClickListener { ui.copy(pkg) } }, LinearLayout.LayoutParams(-1, -2))
    }
}

/** A small button with its name below, sharing the row with the others. */
fun tile(ui: Ui, row: LinearLayout, res: Int, name: String, on: Boolean = false, f: () -> Unit) = row.addView(ui.column(4, 11, 4, 10).apply {
    gravity = Gravity.CENTER_HORIZONTAL; background = ui.ripple(ui.round(if (on) ui.accent else ui.card, 16), 16); isSelected = on; dip()
    addView(ui.icon(res, if (on) ui.onAccent else ui.text, 22)); addView(ui.label(name, 12, if (on) ui.onAccent else ui.dim).apply { isSingleLine = true; setPadding(0, ui.dp(5), 0, 0) }, ui.lp(-2, -2))
    setOnClickListener { f() }
}, ui.lp(0, -2, 1f, if (row.childCount == 0) 0 else 8))

class CrashPage(a: MainActivity, private val c: Crash) : Page(a) {
    private var text = ""
    private var short: Trace? = null
    private var full = false
    private val rows = ArrayList<TraceRow>()
    private val top by lazy { ui.column() }
    private val list = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = rows.size + 1
        override fun getItemViewType(i: Int) = if (i == 0) 0 else 1
        override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
            val v = if (t == 0) top else ui.label("", Prefs.textSize).apply { typeface = Typeface.MONOSPACE; breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE; hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE }
            v.layoutParams = RecyclerView.LayoutParams(-1, -2).apply { if (t == 1) { leftMargin = ui.dp(14); rightMargin = ui.dp(14) } }
            return object : RecyclerView.ViewHolder(v) {}
        }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) { if (i > 0) bind(h.itemView as TextView, i - 1) }
    }

    private fun bind(v: TextView, i: Int) {
        val r = rows[i]; val fold = r.kind == TraceRow.Kind.FOLD; val first = i == 0; val last = i == rows.size - 1
        val s = (if (fold) "Show ${r.text}" else if (full) r.text else r.text.removePrefix("at ")).take(4_000)
        // Rows of code hang in a little, so where one ends and the next starts stays clear when they wrap.
        v.text = if (fold) s else SpannableStringBuilder(s).apply { setSpan(android.text.style.LeadingMarginSpan.Standard(0, ui.dp(if (r.kind == TraceRow.Kind.HEAD) 0 else 14)), 0, length, Spanned.SPAN_INCLUSIVE_INCLUSIVE) }
        v.setTextColor(when (r.kind) { TraceRow.Kind.HEAD -> ui.red; TraceRow.Kind.OWN -> ui.text; TraceRow.Kind.FOLD -> ui.accent; TraceRow.Kind.PLAIN -> if (c.type == CrashType.ANR || full) ui.text else ui.dim })
        v.typeface = if (r.kind == TraceRow.Kind.HEAD || r.kind == TraceRow.Kind.OWN) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.MONOSPACE
        val y = if (fold) 9 else 4
        v.setPadding(ui.dp(16), ui.dp(if (first) 14 else y), ui.dp(16), ui.dp(if (last) 14 else y))
        val k = ui.dp(18).toFloat(); val t = if (first) k else 0f; val b = if (last) k else 0f
        v.background = ui.ripple(ui.round(ui.card, 0).corners(t, t, b, b))
        v.setOnClickListener(if (!fold) null else View.OnClickListener {
            val at = rows.indexOf(r); if (at < 0) return@OnClickListener
            rows.removeAt(at); rows.addAll(at, r.more.map { TraceRow(TraceRow.Kind.PLAIN, it.trim()) }); list.notifyDataSetChanged()
        })
        v.isClickable = fold
        v.setOnLongClickListener { ui.copy(if (fold) r.more.joinToString("\n") else r.text); true }
    }

    override fun build(): View {
        val col = ui.column(); col.setBackgroundColor(ui.bg)
        col.addView(header(Names.label(c.pkg), actions = listOf(
            ui.button(R.drawable.ic_copy, "Copy") { ui.copy(text) },
            ui.button(R.drawable.ic_share, "Share") { ui.pick("Share", listOf("As text", "As ZIP with app and phone details")) { if (it == 0) Export.shareText(a, "${c.pkg}-crash.txt", text) else Export.shareZip(a, c.file, Export.appInfo(c.pkg), c.before) } },
            ui.button(R.drawable.ic_more, "More") { menu() })))
        val r = RecyclerView(a).apply { layoutManager = LinearLayoutManager(a); adapter = list; itemAnimator = null; clipToPadding = false; a.insets(this) { _, b -> setPadding(0, 0, 0, b + ui.dp(24)) } }
        col.addView(r, LinearLayout.LayoutParams(-1, 0, 1f))
        a.insets(col) { t, _ -> col.setPadding(0, t, 0, 0) }
        head()
        work({ val s = c.file.readText(); s to trace(c.type, c.pkg, s) }) { (s, t) -> text = s; short = t; head(); show() }
        return col
    }

    private fun show() {
        rows.clear()
        if (full) text.lines().mapTo(rows) { TraceRow(TraceRow.Kind.PLAIN, it.replace("\t", "")) } else short?.let { rows += it.rows }
        list.notifyDataSetChanged()
    }

    /** What happened, in words, before the report itself. */
    private fun head() {
        top.removeAllViews()
        val card = ui.group(top)
        val color = if (c.type == CrashType.ANR) ui.amber else ui.red
        ui.row(card, c.problem.name, c.problem.why.take(300), ui.badge(crashIcon(c.type), color))
        meaning(c.type, c.title)?.let { card.addView(ui.label(it, 14).apply { setLineSpacing(0f, 1.1f); background = ui.round(ui.tint(color, 0x14), 12); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10)) }, ui.lp(-1, -2, 0f, 12, 2, 12, 8)) }
        fun fact(k: String, v: String, f: (() -> Unit)? = null) = card.addView(ui.line(16, 6, 16, 6).apply {
            addView(ui.label(k, 13, ui.dim), ui.lp(84, -2)); addView(ui.label(v, 13, if (f == null) ui.text else ui.accent).apply { if (f != null) paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG }, ui.lp(0, -2, 1f)); if (f != null) { background = ui.ripple(); setOnClickListener { f() } } })
        fact("When", Clock.near(c.time) + Clock.time(c.time).substring(5, 8))
        short?.where?.let { fact("Where", it) }
        short?.thread?.let { fact("Thread", if (it == "main") "main, the one that draws the screen" else it) }
        val same = Crashes.all().count { it.pkg == c.pkg && it.type == c.type && it.problem.key == c.problem.key }
        if (same > 1) fact("Happened", "$same times")
        card.addView(View(a), ui.lp(1, 8))

        top.addView(ui.line(14, 10, 14, 0).apply {
            tile(ui, this, R.drawable.ic_ai, "Explain", true, ::explain)
            if (c.before.exists()) tile(ui, this, R.drawable.ic_past, "Before it") { a.push(RecordingPage(a, "Before the crash", null) { RecordingPage.load(c.before) }) }
            a.packageManager.getLaunchIntentForPackage(c.pkg)?.let { i ->
                tile(ui, this, R.drawable.ic_record, "Record") { recordSheet(a, Plan(listOf(c.pkg), stopOnCrash = true, launch = true)) }
                tile(ui, this, R.drawable.ic_launch, "Open") { a.startActivity(i) }
            }
        })
        top.addView(ui.line(28, 16, 18, 4).apply {
            addView(ui.label("Report", 13, ui.dim), ui.lp(0, -2, 1f))
            if (short?.rows?.any { it.kind == TraceRow.Kind.FOLD } == true) addView(ui.label(if (full) "Shorten" else "Show all", 13, ui.accent, true).apply {
                gravity = Gravity.CENTER; minHeight = ui.dp(36); setPadding(ui.dp(10), 0, ui.dp(10), 0); background = ui.ripple(null, 18); setOnClickListener { full = !full; head(); show() } })
        })
    }

    private fun explain() {
        if (!Ai.ready()) a.push(AiSettingsPage(a)) else work({ if (c.before.exists()) RecordingPage.load(c.before).takeLast(300) else emptyList() }) { b -> a.push(AiPage(a, b + text.lines().mapIndexed { i, s -> LogLine(-1L - i, c.time, Buffers.CRASH, 6, 0, 0, 0, if (c.type == CrashType.JAVA) "AndroidRuntime" else "crash", s) },
            "Why did ${Names.label(c.pkg)} (${c.pkg}) crash, and what can I do about it?", "${Names.label(c.pkg)} crash")) }
    }

    private fun menu() {
        val muted = c.pkg in Prefs.muted
        ui.pick(Names.label(c.pkg), listOf(if (muted) "Watch this app again" else "Ignore this app from now on", "App info", "Delete")) {
            when (it) {
                0 -> { Prefs.muted = if (muted) Prefs.muted - c.pkg else Prefs.muted + c.pkg; toast(if (muted) "Watching again" else "Ignored") }
                1 -> appInfo(a, c.pkg)
                2 -> { Crashes.remove(setOf(c.id)); a.pop() }
            }
        }
    }
}

class TextPage(a: MainActivity, private val title: String, private val sub: String, private val text: String) : Page(a) {
    override fun build(): View {
        val lines = text.lines()
        val col = ui.column(); col.setBackgroundColor(ui.bg)
        col.addView(header(title, sub))
        col.addView(RecyclerView(a).apply {
            layoutManager = LinearLayoutManager(a); clipToPadding = false; a.insets(this) { _, b -> setPadding(0, ui.dp(8), 0, b + ui.dp(12)) }
            adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = lines.size
                override fun onCreateViewHolder(p: ViewGroup, t: Int) = object : RecyclerView.ViewHolder(ui.label("", 12).apply { typeface = Typeface.MONOSPACE; setPadding(ui.dp(18), ui.dp(3), ui.dp(18), ui.dp(3)); layoutParams = RecyclerView.LayoutParams(-1, -2) }) {}
                override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) { (h.itemView as TextView).text = lines[i] }
            }
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        a.insets(col) { t, _ -> col.setPadding(0, t, 0, 0) }
        return col
    }
}

class SettingsPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    override fun build() = scroll("Settings") { body = ui.column(); it.addView(body) }
    override fun shown() { view; fill() }

    /** Xiaomi's own switch, off for every new app. */
    private val autostart = Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        .takeIf { a.packageManager.resolveActivity(it, 0) != null }

    private fun choice(g: ViewGroup, title: String, key: String, default: Int, values: List<Int>, show: (Int) -> String, then: () -> Unit = {}) {
        val now = prefs.getInt(key, default)
        ui.row(g, title, null, end = ui.go(show(now))) { ui.pick(title, values.map(show), values.indexOf(now)) { prefs.edit().putInt(key, values[it]).apply(); then(); fill() } }
    }

    private fun fill() {
        body.removeAllViews()
        val g = ui.group(body, "Reading")
        ui.row(g, "Log access", null, ui.icon(R.drawable.ic_logs, ui.accent), ui.go(Prefs.access.label)) { a.push(SetupPage(a)) }
        ui.row(g, "AI", null, ui.icon(R.drawable.ic_ai, ui.accent), ui.go(if (Ai.ready()) Ai.provider.label else "Not set up")) { a.push(AiSettingsPage(a)) }
        ui.row(g, "Sources", Prefs.buffers.sorted().joinToString { Buffers.name(it) }, ui.icon(R.drawable.ic_sources, ui.accent), ui.go()) { LogsPage.sources(a) { fill() } }
        ui.row(g, "Filters", null, ui.icon(R.drawable.ic_filter, ui.accent), ui.go(Filters.all().size.let { if (it == 0) "None" else "$it" })) { a.push(FiltersPage(a)) }

        val c = ui.group(body, "Crash watch")
        ui.toggle(c, "Watch in the background", "Also starts after a phone restart", Prefs.watch) { if (it && Prefs.access == Access.NONE) { a.push(SetupPage(a)) } else { Prefs.watch = it; if (it) { a.askNotifications(); WatchService.start(a) } else WatchService.refresh(a) } }
        if (autostart != null) ui.row(c, "Allow autostart", "This phone stops Sift from coming back by itself until you allow it", end = ui.go()) {
            runCatching { a.startActivity(autostart) }.onFailure { toast("Allow autostart for Sift in the phone's settings") }
        }
        CrashType.entries.forEach { t ->
            val plural = when (t) { CrashType.JAVA -> "Java crashes"; CrashType.NATIVE -> "Native crashes"; CrashType.ANR -> "Apps not responding" }
            val now = if (!Prefs.collects(t)) 2 else if (Prefs.notifies(t)) 0 else 1
            val names = listOf("Save and notify", "Save quietly", "Ignore")
            ui.row(c, plural, null, end = ui.go(names[now])) { ui.pick(plural, names, now) { i -> prefs.edit().putBoolean("collect_${t.name}", i != 2).putBoolean("notify_${t.name}", i == 0).apply(); WatchService.restart(); fill() } }
        }
        ui.row(c, "Ignored apps", null, end = ui.go(if (Prefs.muted.isEmpty()) "None" else "${Prefs.muted.size}")) {
            val l = Prefs.muted.sorted()
            ui.pick("Ignored apps", l.map(Names::label) + "Add an app…", subs = l.map { "$it, tap to watch again" } + "") { i -> if (i < l.size) { Prefs.muted = Prefs.muted - l[i]; fill() } else pickApp(a, null) { Prefs.muted = Prefs.muted + it; fill() } }
        }

        val d = ui.group(body, "Log list")
        // A sample line shows what each choice does, without going back and forth to Logs.
        val sample = ui.column(16, 14, 16, 12); d.addView(sample, LinearLayout.LayoutParams(-1, -2))
        val parts = listOf("time" to "Time", "date" to "Date", "app" to "App", "tag" to "Tag", "ids" to "Process")
        fun sample() {
            sample.removeAllViews()
            val h = listOfNotNull("I", "12-29".takeIf { Prefs.shows("date") }, "15:04:09.120".takeIf { Prefs.shows("time") }, "com.example.app".takeIf { Prefs.shows("app") }, "812:840".takeIf { Prefs.shows("ids") }, "Player".takeIf { Prefs.shows("tag") }).joinToString("  ")
            sample.addView(ui.label(h, 11, ui.dim).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
            sample.addView(ui.label("Playback started after 240 ms, the buffer holds 12 seconds of audio and 8 seconds of video, next check in 5 seconds", Prefs.textSize).apply {
                typeface = Typeface.MONOSPACE; setPadding(0, ui.dp(2), 0, 0); if (!Prefs.wrap) { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END } })
        }
        sample()
        val shown = ui.column(); d.addView(shown, ui.lp(-1, -2, 0f, 0, 0, 0, 8))
        fun chips() {
            shown.removeAllViews()
            shown.addView(ui.chips(*parts.map { (k, name) -> ui.chip(name, Prefs.shows(k)) { v -> v.tick(); prefs.edit().putBoolean("show_$k", !Prefs.shows(k)).apply(); sample(); chips() }.also { if (!Prefs.shows(k)) it.background = ui.ripple(ui.round(ui.field, 18)) } }.toTypedArray()))
        }
        chips()
        ui.row(d, "Text size", null, end = ui.line().apply {
            val n = ui.label("${Prefs.textSize}", 15, ui.text, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }
            fun step(s: String, about: String, by: Int) = ui.label(s, 19, ui.text).apply { gravity = Gravity.CENTER; contentDescription = about; background = ui.ripple(ui.round(ui.field, 18)); dip(.9f)
                setOnClickListener { it.tick(); prefs.edit().putInt("text_size", (Prefs.textSize + by).coerceIn(9, 18)).apply(); n.text = "${Prefs.textSize}"; sample() } }
            addView(step("−", "Smaller", -1), ui.lp(36, 36)); addView(n, ui.lp(38, -2)); addView(step("+", "Larger", 1), ui.lp(36, 36))
        })
        ui.pref(d, "Wrap long lines", "Off shows two rows of each", "expanded", true) { sample() }
        ui.pref(d, "Fold repeating lines", "One row with a count. Saving still keeps them all.", "fold", true)
        choice(d, "Lines to keep", "keep", 50_000, listOf(10_000, 25_000, 50_000, 100_000), { "%,d".format(it) })

        val l = ui.group(body, "Look")
        val themes = listOf("system", "light", "dark"); val t = themes.indexOf(prefs.getString("theme", "system")).coerceAtLeast(0)
        l.addView(ui.line(4, 4, 4, 4).apply {
            background = ui.round(ui.field, 18)
            listOf("Phone", "Light", "Dark").forEachIndexed { i, s -> addView(ui.label(s, 14, if (i == t) ui.text else ui.dim, i == t).apply {
                gravity = Gravity.CENTER; minHeight = ui.dp(36); isSelected = i == t; contentDescription = if (i == 0) "Theme: same as phone" else "Theme: $s"
                background = ui.ripple(if (i == t) ui.round(if (ui.dark) ui.tint(ui.text, 0x2B) else ui.card, 14) else null, 14)
                setOnClickListener { if (i != t) { it.tick(); prefs.edit().putString("theme", themes[i]).apply(); a.recreate() } }
            }, ui.lp(0, -2, 1f)) }
        }, ui.lp(-1, -2, 0f, 14, 14, 14, 4))
        l.addView(ui.line(9, 8, 9, 8).apply {
            val now = prefs.getInt("colour", 0).coerceIn(Ui.ACCENTS.indices)
            Ui.ACCENTS.forEachIndexed { i, (light, dark) ->
                val c = if (ui.dark) dark else light
                addView(FrameLayout(a).apply {
                    contentDescription = "Colour: ${Ui.ACCENT_NAMES[i]}"; isSelected = i == now; dip(.9f); setOnClickListener { if (i != now) { it.tick(); prefs.edit().putInt("colour", i).apply(); a.recreate() } }
                    if (i == now) addView(View(a).apply { background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setStroke(ui.dp(2), c) } }, FrameLayout.LayoutParams(ui.dp(40), ui.dp(40), Gravity.CENTER))
                    addView(View(a).apply { background = ui.round(c, 15) }, FrameLayout.LayoutParams(ui.dp(30), ui.dp(30), Gravity.CENTER))
                }, ui.lp(0, 46, 1f))
            }
        }, LinearLayout.LayoutParams(-1, -2))
        if (ui.dark) ui.pref(l, "True black", "Saves battery on OLED screens", "true_black", true) { a.recreate() }

        val s = ui.group(body, "Saved on this phone")
        fun store(icon: Int, name: String, dir: String, what: String, clear: () -> Unit) {
            val r = ui.row(s, name, null, ui.icon(icon, ui.accent), ui.go("…"))
            work({ java.io.File(app.filesDir, dir).walk().filter { it.isFile && it != Recorder.file }.sumOf { it.length() } }) { b ->
                r.findViewWithTag<TextView>("value").text = if (b == 0L) "Empty" else android.text.format.Formatter.formatShortFileSize(a, b)
                if (b > 0) { r.background = ui.ripple(); r.setOnClickListener { ui.confirm("Delete all $what?", "They can not be brought back.", "Delete") { work(clear) { fill() } } } }
            }
        }
        store(R.drawable.ic_record, "Recordings", "recordings", "recordings") { Recorder.list().forEach(Recorder::delete) }
        store(R.drawable.ic_crash, "Crash reports", "crashes", "crash reports") { Crashes.remove(Crashes.all().map { it.id }.toSet()) }
        store(R.drawable.ic_chat, "AI answers", "answers", "AI answers") { Answers.ids().forEach(Answers::remove) }

        body.addView(ui.label("Sift ${BuildConfig.VERSION_NAME}. No ads, no tracking. The internet is used only when you ask AI.", 13, ui.dim).apply { setPadding(ui.dp(28), ui.dp(20), ui.dp(28), 0) })
    }
}
