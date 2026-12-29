package com.lazyexec.sift.settings

import android.content.Intent
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.lazyexec.sift.BuildConfig
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.ai.Ai
import com.lazyexec.sift.ai.AiSettingsPage
import com.lazyexec.sift.ai.Answers
import com.lazyexec.sift.app
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.str
import com.lazyexec.sift.crash.CrashType
import com.lazyexec.sift.crash.Crashes
import com.lazyexec.sift.crash.WatchService
import com.lazyexec.sift.logs.Buffers
import com.lazyexec.sift.logs.Filters
import com.lazyexec.sift.logs.FiltersPage
import com.lazyexec.sift.logs.LogsPage
import com.lazyexec.sift.prefs
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.record.Recorder
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.Ui
import com.lazyexec.sift.ui.dip
import com.lazyexec.sift.ui.pickApp
import com.lazyexec.sift.ui.tick
import com.lazyexec.sift.work

class SettingsPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout

    override fun build() =
        scroll(str(R.string.home_settings)) {
            body = ui.column()
            it.addView(body)
        }

    override fun shown() {
        view
        fill()
    }

    /** Xiaomi's own switch, off for every new app. */
    private val autostart =
        Intent()
            .setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            .takeIf { a.packageManager.resolveActivity(it, 0) != null }

    private fun choice(
        g: ViewGroup,
        title: String,
        key: String,
        default: Int,
        values: List<Int>,
        show: (Int) -> String,
        then: () -> Unit = {},
    ) {
        val now = prefs.getInt(key, default)
        ui.row(g, title, null, end = ui.go(show(now))) {
            ui.pick(title, values.map(show), values.indexOf(now)) {
                prefs.edit().putInt(key, values[it]).apply()
                then()
                fill()
            }
        }
    }

    private fun fill() {
        body.removeAllViews()
        val g = ui.group(body, str(R.string.settings_reading))
        ui.row(
            g,
            str(R.string.settings_access),
            null,
            ui.icon(R.drawable.ic_logs, ui.accent),
            ui.go(Prefs.access.label),
        ) {
            a.push(SetupPage(a))
        }
        ui.row(
            g,
            str(R.string.ai_title),
            null,
            ui.icon(R.drawable.ic_ai, ui.accent),
            ui.go(if (Ai.ready()) Ai.provider.label else str(R.string.not_set_up)),
        ) {
            a.push(AiSettingsPage(a))
        }
        ui.row(
            g,
            str(R.string.sources),
            Prefs.buffers.sorted().joinToString { Buffers.name(it) },
            ui.icon(R.drawable.ic_sources, ui.accent),
            ui.go(),
        ) {
            LogsPage.sources(a) { fill() }
        }
        ui.row(
            g,
            str(R.string.filters),
            null,
            ui.icon(R.drawable.ic_filter, ui.accent),
            ui.go(Filters.all().size.let { if (it == 0) str(R.string.none) else num(it) }),
        ) {
            a.push(FiltersPage(a))
        }

        val c = ui.group(body, str(R.string.settings_watch))
        ui.toggle(c, str(R.string.settings_watch_background), str(R.string.settings_watch_about), Prefs.watch) {
            if (it && Prefs.access == Access.NONE) {
                a.push(SetupPage(a))
            } else {
                Prefs.watch = it
                if (it) {
                    a.askNotifications()
                    WatchService.start(a)
                } else WatchService.refresh(a)
            }
        }
        if (autostart != null)
            ui.row(
                c,
                str(R.string.settings_autostart),
                str(R.string.settings_autostart_about),
                end = ui.go(),
            ) {
                runCatching { a.startActivity(autostart) }.onFailure { toast(str(R.string.settings_autostart_failed)) }
            }
        CrashType.entries.forEach { t ->
            val plural =
                when (t) {
                    CrashType.JAVA -> str(R.string.crashes_java)
                    CrashType.NATIVE -> str(R.string.crashes_native)
                    CrashType.ANR -> str(R.string.crashes_anr)
                }
            val now = if (!Prefs.collects(t)) 2 else if (Prefs.notifies(t)) 0 else 1
            val names = listOf(str(R.string.settings_notify), str(R.string.settings_quiet), str(R.string.ignore))
            ui.row(c, plural, null, end = ui.go(names[now])) {
                ui.pick(plural, names, now) { i ->
                    prefs.edit().putBoolean("collect_${t.name}", i != 2).putBoolean("notify_${t.name}", i == 0).apply()
                    WatchService.restart()
                    fill()
                }
            }
        }
        ui.row(
            c,
            str(R.string.settings_ignored),
            null,
            end = ui.go(if (Prefs.muted.isEmpty()) str(R.string.none) else num(Prefs.muted.size)),
        ) {
            val l = Prefs.muted.sorted()
            ui.pick(
                str(R.string.settings_ignored),
                l.map(Names::label) + str(R.string.settings_ignored_add),
                subs = l.map { str(R.string.settings_ignored_tap, it) } + "",
            ) { i ->
                if (i < l.size) {
                    Prefs.muted = Prefs.muted - l[i]
                    fill()
                } else
                    pickApp(a, null) {
                        Prefs.muted = Prefs.muted + it
                        fill()
                    }
            }
        }

        val d = ui.group(body, str(R.string.settings_list))
        // A sample line shows what each choice does, without going back and forth to Logs.
        val sample = ui.column(16, 14, 16, 12)
        d.addView(sample, LinearLayout.LayoutParams(-1, -2))
        val parts =
            listOf(
                "time" to str(R.string.line_time),
                "date" to str(R.string.settings_date),
                "app" to str(R.string.filter_app),
                "tag" to str(R.string.line_tag),
                "ids" to str(R.string.line_process),
            )
        fun sample() {
            sample.removeAllViews()
            val h =
                listOfNotNull(
                        "I",
                        "12-29".takeIf { Prefs.shows("date") },
                        "15:04:09.120".takeIf { Prefs.shows("time") },
                        "com.example.app".takeIf { Prefs.shows("app") },
                        "812:840".takeIf { Prefs.shows("ids") },
                        "Player".takeIf { Prefs.shows("tag") },
                    )
                    .joinToString("  ")
            sample.addView(
                ui.label(h, 11, ui.dim).apply {
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
            )
            sample.addView(
                ui.label(
                        "Playback started after 240 ms, the buffer holds 12 seconds of audio and 8 seconds of video, next check in 5 seconds",
                        Prefs.textSize,
                    )
                    .apply {
                        typeface = Typeface.MONOSPACE
                        setPadding(0, ui.dp(2), 0, 0)
                        if (!Prefs.wrap) {
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        }
                    }
            )
        }
        sample()
        val shown = ui.column()
        d.addView(shown, ui.lp(-1, -2, 0f, 0, 0, 0, 8))
        fun chips() {
            shown.removeAllViews()
            shown.addView(
                ui.chips(
                    *parts
                        .map { (k, name) ->
                            ui.chip(name, Prefs.shows(k)) { v ->
                                    v.tick()
                                    prefs.edit().putBoolean("show_$k", !Prefs.shows(k)).apply()
                                    sample()
                                    chips()
                                }
                                .also { if (!Prefs.shows(k)) it.background = ui.ripple(ui.round(ui.field, 18)) }
                        }
                        .toTypedArray()
                )
            )
        }
        chips()
        ui.row(
            d,
            str(R.string.settings_text_size),
            null,
            end =
                ui.line().apply {
                    val n =
                        ui.label(num(Prefs.textSize), 15, ui.text, true).apply {
                            gravity = Gravity.CENTER
                            fontFeatureSettings = "tnum"
                        }
                    fun step(s: String, about: String, by: Int) =
                        ui.label(s, 19, ui.text).apply {
                            gravity = Gravity.CENTER
                            contentDescription = about
                            background = ui.ripple(ui.round(ui.field, 18))
                            dip(.9f)
                            setOnClickListener {
                                it.tick()
                                prefs.edit().putInt("text_size", (Prefs.textSize + by).coerceIn(9, 18)).apply()
                                n.text = num(Prefs.textSize)
                                sample()
                            }
                        }
                    addView(step("−", str(R.string.settings_smaller), -1), ui.lp(36, 36))
                    addView(n, ui.lp(38, -2))
                    addView(step("+", str(R.string.settings_larger), 1), ui.lp(36, 36))
                },
        )
        ui.pref(d, str(R.string.settings_wrap), str(R.string.settings_wrap_about), "expanded", true) { sample() }
        ui.pref(d, str(R.string.settings_fold), str(R.string.settings_fold_about), "fold", true)
        choice(d, str(R.string.settings_keep), "keep", 50_000, listOf(10_000, 25_000, 50_000, 100_000), { num(it) })

        val l = ui.group(body, str(R.string.settings_look))
        val themes = listOf("system", "light", "dark")
        val t = themes.indexOf(prefs.getString("theme", "system")).coerceAtLeast(0)
        l.addView(
            ui.line(4, 4, 4, 4).apply {
                background = ui.round(ui.field, 18)
                listOf(str(R.string.theme_phone), str(R.string.theme_light), str(R.string.theme_dark)).forEachIndexed {
                    i,
                    s ->
                    addView(
                        ui.label(s, 14, if (i == t) ui.text else ui.dim, i == t).apply {
                            gravity = Gravity.CENTER
                            minHeight = ui.dp(36)
                            isSelected = i == t
                            contentDescription = if (i == 0) str(R.string.theme_same) else str(R.string.theme_is, s)
                            background =
                                ui.ripple(
                                    if (i == t) ui.round(if (ui.dark) ui.tint(ui.text, 0x2B) else ui.card, 14)
                                    else null,
                                    14,
                                )
                            setOnClickListener {
                                if (i != t) {
                                    it.tick()
                                    prefs.edit().putString("theme", themes[i]).apply()
                                    a.recreate()
                                }
                            }
                        },
                        ui.lp(0, -2, 1f),
                    )
                }
            },
            ui.lp(-1, -2, 0f, 14, 14, 14, 4),
        )
        l.addView(
            ui.line(9, 8, 9, 8).apply {
                val now = prefs.getInt("colour", 0).coerceIn(Ui.ACCENTS.indices)
                Ui.ACCENTS.forEachIndexed { i, (light, dark) ->
                    val c = if (ui.dark) dark else light
                    addView(
                        FrameLayout(a).apply {
                            contentDescription = str(R.string.colour_is, str(Ui.ACCENT_NAMES[i]))
                            isSelected = i == now
                            dip(.9f)
                            setOnClickListener {
                                if (i != now) {
                                    it.tick()
                                    prefs.edit().putInt("colour", i).apply()
                                    a.recreate()
                                }
                            }
                            if (i == now)
                                addView(
                                    View(a).apply {
                                        background =
                                            android.graphics.drawable.GradientDrawable().apply {
                                                shape = android.graphics.drawable.GradientDrawable.OVAL
                                                setStroke(ui.dp(2), c)
                                            }
                                    },
                                    FrameLayout.LayoutParams(ui.dp(40), ui.dp(40), Gravity.CENTER),
                                )
                            addView(
                                View(a).apply { background = ui.round(c, 15) },
                                FrameLayout.LayoutParams(ui.dp(30), ui.dp(30), Gravity.CENTER),
                            )
                        },
                        ui.lp(0, 46, 1f),
                    )
                }
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        if (ui.dark)
            ui.pref(l, str(R.string.settings_black), str(R.string.settings_black_about), "true_black", true) {
                a.recreate()
            }

        val s = ui.group(body, str(R.string.settings_saved))
        fun store(icon: Int, name: String, dir: String, ask: Int, clear: () -> Unit) {
            val r = ui.row(s, name, null, ui.icon(icon, ui.accent), ui.go("…"))
            work({
                java.io.File(app.filesDir, dir).walk().filter { it.isFile && it != Recorder.file }.sumOf { it.length() }
            }) { b ->
                r.findViewWithTag<TextView>("value").text =
                    if (b == 0L) str(R.string.empty) else android.text.format.Formatter.formatShortFileSize(a, b)
                if (b > 0) {
                    r.background = ui.ripple()
                    r.setOnClickListener {
                        ui.confirm(str(ask), str(R.string.delete_final_all), str(R.string.delete)) {
                            work(clear) { fill() }
                        }
                    }
                }
            }
        }
        store(R.drawable.ic_record, str(R.string.recordings), "recordings", R.string.delete_recordings) {
            Recorder.list().forEach(Recorder::delete)
        }
        store(R.drawable.ic_crash, str(R.string.settings_crash_reports), "crashes", R.string.delete_crash_reports) {
            Crashes.remove(Crashes.all().map { it.id }.toSet())
        }
        store(R.drawable.ic_chat, str(R.string.settings_answers), "answers", R.string.delete_answers) {
            Answers.ids().forEach(Answers::remove)
        }

        body.addView(
            ui.label(
                    str(R.string.settings_about, BuildConfig.VERSION_NAME),
                    13,
                    ui.dim,
                )
                .apply { setPadding(ui.dp(28), ui.dp(20), ui.dp(28), 0) }
        )
    }
}
