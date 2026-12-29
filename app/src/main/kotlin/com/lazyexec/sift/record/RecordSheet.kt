package com.lazyexec.sift.record

import android.content.Intent
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.str
import com.lazyexec.sift.logs.Filters
import com.lazyexec.sift.logs.Levels
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.settings.SetupPage
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.appIcon
import com.lazyexec.sift.ui.pickApp

/** Shows what is about to be recorded, and starts it. */
fun recordSheet(a: MainActivity, first: Plan = Plan.last) {
    if (Prefs.access == Access.NONE) {
        a.push(SetupPage(a))
        return
    }
    if (Recorder.file != null) {
        toast(str(R.string.sheet_already))
        return
    }
    val ui = a.ui
    var p = first
    ui.sheet(str(R.string.new_recording)) { box, d ->
        fun fill() {
            box.removeAllViews()
            val g = ui.group(box)
            p.apps.forEach { pkg ->
                ui.row(
                    g,
                    Names.label(pkg),
                    pkg,
                    appIcon(a, pkg),
                    ui.button(R.drawable.ic_close, str(R.string.remove)) {
                        p = p.copy(apps = p.apps - pkg)
                        fill()
                    },
                )
            }
            ui.row(
                g,
                if (p.apps.isEmpty()) str(R.string.pick_app) else str(R.string.sheet_add_app),
                if (p.apps.isEmpty()) str(R.string.sheet_now_everything) else null,
                ui.icon(if (p.apps.isEmpty()) R.drawable.ic_app else R.drawable.ic_plus, ui.accent),
                ui.go(),
            ) {
                pickApp(a, null) {
                    p = p.copy(apps = (p.apps + it).distinct())
                    fill()
                }
            }
            val o = ui.group(box)
            fun choice(
                icon: Int,
                title: String,
                values: List<Int>,
                now: Int,
                name: (Int) -> String,
                set: (Int) -> Unit,
            ) =
                ui.row(o, title, null, ui.icon(icon, ui.dim), ui.go(name(now))) {
                    ui.pick(title, values.map(name), values.indexOf(now)) {
                        set(values[it])
                        fill()
                    }
                }
            choice(
                R.drawable.ic_level,
                str(R.string.level),
                (2..7).toList(),
                p.minPrio,
                Levels::up,
            ) {
                p = p.copy(minPrio = it)
            }
            choice(
                R.drawable.ic_past,
                str(R.string.sheet_from),
                listOf(0, 1, 5, 15, 30),
                p.back,
                { if (it == 0) str(R.string.sheet_now) else many(R.plurals.minutes_ago, it) },
            ) {
                p = p.copy(back = it)
            }
            choice(
                R.drawable.ic_timer,
                str(R.string.sheet_after),
                listOf(0, 1, 5, 15, 30, 60),
                p.minutes,
                { if (it == 0) str(R.string.sheet_when_i_stop) else many(R.plurals.minutes, it) },
            ) {
                p = p.copy(minutes = it)
            }
            val t = ui.group(box)
            if (p.apps.isNotEmpty()) {
                ui.toggle(t, str(R.string.sheet_open), str(R.string.sheet_open_about), p.launch) {
                    p = p.copy(launch = it)
                }
                ui.toggle(t, str(R.string.sheet_crash), str(R.string.sheet_crash_about), p.stopOnCrash) {
                    p = p.copy(stopOnCrash = it)
                }
            }
            ui.toggle(
                t,
                str(R.string.plan_floating),
                str(R.string.sheet_floating_about),
                p.floating && Floating.allowed,
            ) {
                p = p.copy(floating = it)
                if (it && !Floating.allowed) {
                    toast(str(R.string.allow_overlay))
                    Floating.ask(a)
                }
            }
            if (Filters.all().any { it.enabled && !it.isEmpty })
                ui.toggle(t, str(R.string.sheet_filters), null, p.filters) { p = p.copy(filters = it) }
            box.addView(
                ui.pill(str(R.string.start_recording)) {
                    d.dismiss()
                    startRecording(a, p)
                },
                ui.lp(-1, 48, 0f, 14, 16, 14, 0),
            )
        }
        fill()
    }
}

fun startRecording(a: MainActivity, p: Plan, remember: Boolean = true) {
    if (Prefs.access == Access.NONE) {
        a.push(SetupPage(a))
        return
    }
    if (Recorder.file != null) {
        toast(str(R.string.sheet_already))
        return
    }
    a.askNotifications()
    Recorder.start(if (p.apps.isEmpty()) p.copy(launch = false, stopOnCrash = false) else p, remember)
    if (p.floating) Floating.show(a)
    if (p.launch && p.apps.isNotEmpty())
        a.packageManager.getLaunchIntentForPackage(p.apps[0])?.let {
            a.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } ?: toast(str(R.string.sheet_open_yourself))
}
