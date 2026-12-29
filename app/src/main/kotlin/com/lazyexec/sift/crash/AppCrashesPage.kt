package com.lazyexec.sift.crash

import android.view.Gravity
import android.widget.LinearLayout
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.record.Plan
import com.lazyexec.sift.record.recordSheet
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.Bars
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.appIcon
import com.lazyexec.sift.ui.appInfo
import com.lazyexec.sift.ui.tile

class AppCrashesPage(a: MainActivity, private val pkg: String) : Page(a) {
    private lateinit var body: LinearLayout
    private val opened = HashSet<String>()

    override fun build() =
        scroll(
            Names.label(pkg),
            actions =
                listOf(
                    ui.button(R.drawable.ic_trash, "Delete these") {
                        ui.confirm(
                            "Delete all crashes of this app?",
                            "Their reports are deleted from this phone.",
                            "Delete",
                        ) {
                            Crashes.onChange = null
                            Crashes.remove(mine().map { it.id }.toSet())
                            a.pop()
                        }
                    }
                ),
        ) {
            body = ui.column()
            it.addView(body)
        }

    override fun shown() {
        view
        Crashes.onChange = ::fill
        fill()
    }

    override fun hidden() {
        Crashes.onChange = null
    }

    private fun mine() = Crashes.all().filter { it.pkg == pkg }

    private fun fill() {
        body.removeAllViews()
        val all = mine()
        if (all.isEmpty()) {
            body.addView(ui.nothing(R.drawable.ic_ok, "No crashes left here."))
            return
        }
        val (starts, names, per) = lastWeek(all)
        val info = runCatching { a.packageManager.getPackageInfo(pkg, 0) }.getOrNull()
        val card = ui.group(body)
        ui.row(
            card,
            if (all.size == 1) "1 crash" else "${all.size} crashes",
            "Last one ${Clock.near(all[0].time).replaceFirstChar { it.lowercase() }}\n" +
                (info?.let { "Version ${it.versionName}" } ?: "Not installed"),
            appIcon(a, pkg),
        )
        if (all[0].time >= starts[0]) card.addView(Bars(ui, per, names, ui.red), ui.lp(-1, 84, 0f, 16, 2, 16, 12))

        val muted = pkg in Prefs.muted
        val open = a.packageManager.getLaunchIntentForPackage(pkg)
        body.addView(
            ui.line(14, 10, 14, 0).apply {
                fun act(res: Int, name: String, on: Boolean = false, f: () -> Unit) = tile(ui, this, res, name, on, f)
                if (open != null) act(R.drawable.ic_launch, "Open") { a.startActivity(open) }
                if (info != null)
                    act(R.drawable.ic_record, "Record") {
                        recordSheet(a, Plan(listOf(pkg), stopOnCrash = true, launch = true))
                    }
                act(R.drawable.ic_mute, if (muted) "Ignored" else "Ignore", muted) {
                    Prefs.muted = if (muted) Prefs.muted - pkg else Prefs.muted + pkg
                    toast(if (muted) "Watching this app again" else "New crashes of this app are ignored")
                    fill()
                }
                if (info != null) act(R.drawable.ic_app, "App info") { appInfo(a, pkg) }
            }
        )

        // The same problem again and again is one row; a tap shows every time it happened.
        val g = ui.group(body, "What went wrong")
        all.groupBy { "${it.type}|${it.problem.key}" }
            .entries
            .take(100)
            .forEach { (key, l) ->
                val c = l[0]
                val on = key in opened
                val end =
                    if (l.size == 1) ui.go()
                    else
                        ui.line().apply {
                            addView(countBadge(ui, l.size, "×${l.size}"))
                            addView(
                                ui.icon(R.drawable.ic_go, ui.dim, 16).apply { rotation = if (on) -90f else 90f },
                                ui.lp(16, 16, 0f, 6),
                            )
                        }
                ui.row(
                    g,
                    c.problem.name,
                    "${c.problem.why.take(160)}\n${Clock.near(c.time)}",
                    ui.badge(crashIcon(c.type), if (c.type == CrashType.ANR) ui.amber else ui.red),
                    end,
                ) {
                    if (l.size == 1) a.push(CrashPage(a, c))
                    else {
                        if (!opened.remove(key)) opened += key
                        fill()
                    }
                }
                if (on)
                    l.take(50).forEach { x ->
                        g.addView(
                            ui.line(68, 0, 16, 0).apply {
                                minimumHeight = ui.dp(44)
                                background = ui.ripple()
                                setOnClickListener { a.push(CrashPage(a, x)) }
                                addView(ui.label(Clock.near(x.time), 14), ui.lp(0, -2, 1f))
                                addView(ui.icon(R.drawable.ic_go, ui.dim, 16))
                            },
                            LinearLayout.LayoutParams(-1, -2),
                        )
                    }
            }
        body.addView(
            ui.label(pkg, 12, ui.dim).apply {
                gravity = Gravity.CENTER
                setPadding(ui.dp(28), ui.dp(16), ui.dp(28), ui.dp(4))
                setOnClickListener { ui.copy(pkg) }
            },
            LinearLayout.LayoutParams(-1, -2),
        )
    }
}
