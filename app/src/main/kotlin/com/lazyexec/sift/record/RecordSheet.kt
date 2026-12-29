package com.lazyexec.sift.record

import android.content.Intent
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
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
        toast("Already recording")
        return
    }
    val ui = a.ui
    var p = first
    ui.sheet("New recording") { box, d ->
        fun fill() {
            box.removeAllViews()
            val g = ui.group(box)
            p.apps.forEach { pkg ->
                ui.row(
                    g,
                    Names.label(pkg),
                    pkg,
                    appIcon(a, pkg),
                    ui.button(R.drawable.ic_close, "Remove") {
                        p = p.copy(apps = p.apps - pkg)
                        fill()
                    },
                )
            }
            ui.row(
                g,
                if (p.apps.isEmpty()) "Pick an app" else "Add another app",
                if (p.apps.isEmpty()) "Now set to everything on the phone" else null,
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
                "Level",
                (2..7).toList(),
                p.minPrio,
                { if (it == 2) "All" else Levels.NAMES[it - 2] + if (it < 7) " and up" else "" },
            ) {
                p = p.copy(minPrio = it)
            }
            choice(
                R.drawable.ic_past,
                "Start from",
                listOf(0, 1, 5, 15, 30),
                p.back,
                { if (it == 0) "Now" else "$it min ago" },
            ) {
                p = p.copy(back = it)
            }
            choice(
                R.drawable.ic_timer,
                "Stop after",
                listOf(0, 1, 5, 15, 30, 60),
                p.minutes,
                { if (it == 0) "When I stop it" else "$it min" },
            ) {
                p = p.copy(minutes = it)
            }
            val t = ui.group(box)
            if (p.apps.isNotEmpty()) {
                ui.toggle(t, "Open the app", "Goes there right after starting", p.launch) { p = p.copy(launch = it) }
                ui.toggle(t, "Stop when it crashes", "Saves the recording and tells you", p.stopOnCrash) {
                    p = p.copy(stopOnCrash = it)
                }
            }
            ui.toggle(t, "Floating window", "Live lines on top of other apps", p.floating && Floating.allowed) {
                p = p.copy(floating = it)
                if (it && !Floating.allowed) {
                    toast("Allow Sift to show over other apps")
                    Floating.ask(a)
                }
            }
            if (Filters.all().any { it.enabled && !it.isEmpty })
                ui.toggle(t, "Use my filters", null, p.filters) { p = p.copy(filters = it) }
            box.addView(
                ui.pill("Start recording") {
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
        toast("Already recording")
        return
    }
    a.askNotifications()
    Recorder.start(if (p.apps.isEmpty()) p.copy(launch = false, stopOnCrash = false) else p, remember)
    if (p.floating) Floating.show(a)
    if (p.launch && p.apps.isNotEmpty())
        a.packageManager.getLaunchIntentForPackage(p.apps[0])?.let {
            a.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } ?: toast("Open the app yourself")
}
