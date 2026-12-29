package com.lazyexec.sift.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.widget.LinearLayout
import com.lazyexec.sift.BuildConfig
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.crash.WatchService
import com.lazyexec.sift.logs.Buffers
import com.lazyexec.sift.logs.Live
import com.lazyexec.sift.main
import com.lazyexec.sift.prefs
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.reader.Launcher
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.work
import rikka.shizuku.Shizuku

/** Root, Shizuku or a computer: whichever the phone has. */
class SetupPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    private var busy = ""
    private val shizuku = Shizuku.OnRequestPermissionResultListener { _, r ->
        main.post {
            if (r == PackageManager.PERMISSION_GRANTED) use(Access.SHIZUKU)
            else {
                busy = ""
                toast("Shizuku said no")
                fill()
            }
        }
    }

    override fun build() =
        scroll("Log access", "Android hides system logs from normal apps. Pick one way to unlock them.") {
            body = ui.column()
            it.addView(body)
        }

    override fun shown() {
        view
        Shizuku.addRequestPermissionResultListener(shizuku)
        // Shizuku answers while its own dialog still covers us, when nobody is listening.
        if (busy == Access.SHIZUKU.name) {
            busy = ""
            if (Launcher.shizukuGranted) return use(Access.SHIZUKU)
        }
        fill()
    }

    override fun hidden() {
        Shizuku.removeRequestPermissionResultListener(shizuku)
    }

    private fun fill() {
        body.removeAllViews()
        val now = Prefs.access
        fun way(x: Access, icon: Int, name: String, about: String, act: () -> Unit) {
            val on = now == x
            ui.row(
                ui.group(body),
                name,
                if (busy == x.name) "Checking…" else about,
                ui.icon(icon, if (on) ui.accent else ui.dim),
                if (busy == x.name) ui.spinner() else if (on) ui.label("In use", 13, ui.accent, true) else ui.go(),
            ) {
                act()
            }
        }
        way(
            Access.ROOT,
            R.drawable.ic_root,
            "Root",
            "Everything, including live kernel logs (dmesg). Survives a restart.",
        ) {
            use(Access.ROOT)
        }
        way(
            Access.SHIZUKU,
            R.drawable.ic_shizuku,
            "Shizuku",
            when {
                !Launcher.shizukuInstalled -> "No root needed. Get the free Shizuku app first."
                !Launcher.shizukuRunning -> "Installed, but not started. Tap to open it."
                else -> "No root needed. Start Shizuku again after each phone restart."
            },
        ) {
            when {
                Launcher.shizukuGranted -> use(Access.SHIZUKU)
                Launcher.shizukuRunning -> {
                    busy = Access.SHIZUKU.name
                    fill()
                    runCatching { Shizuku.requestPermission(7) }
                        .onFailure {
                            busy = ""
                            toast("This Shizuku version is too old")
                            fill()
                        }
                }
                Launcher.shizukuInstalled ->
                    a.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(a::startActivity)
                        ?: toast("Open Shizuku and start it")
                else -> web("https://shizuku.rikka.app/download/")
            }
        }
        way(
            Access.DIRECT,
            R.drawable.ic_usb,
            "One command from a computer",
            if (Launcher.hasReadLogs) "The permission is there. Tap to use it."
            else "No root and no extra app. Run it once.",
        ) {
            if (Launcher.hasReadLogs) use(Access.DIRECT) else adb()
        }
        body.addView(
            ui.label(
                    "Without root, Android does not let any app follow the kernel log. On Android 13 and newer the computer way also makes Android ask you to allow log access each time.",
                    13,
                    ui.dim,
                )
                .apply { setPadding(ui.dp(28), ui.dp(16), ui.dp(28), 0) }
        )

        val w = ui.group(body, "In the background")
        ui.toggle(w, "Watch for crashes", "Sleeps until something crashes, so it hardly uses battery", Prefs.watch) {
            if (it && Prefs.access == Access.NONE) {
                toast("Choose an access method first")
                main.postDelayed(::fill, 250)
            } else {
                Prefs.watch = it
                if (it) {
                    a.askNotifications()
                    WatchService.start(a)
                } else WatchService.refresh(a)
            }
        }
    }

    private fun web(url: String) {
        try {
            a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            toast(url)
        }
    }

    private fun adb() {
        val cmd = "adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.READ_LOGS"
        ui.sheet("Run this once") { p, d ->
            p.addView(
                ui.label("Turn on USB debugging, connect the phone to a computer that has adb, and run:", 15, ui.dim)
                    .apply { setPadding(ui.dp(28), ui.dp(4), ui.dp(28), ui.dp(12)) }
            )
            p.addView(
                ui.label(cmd, 13).apply {
                    typeface = Typeface.MONOSPACE
                    background = ui.round(ui.field, 14)
                    setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
                    setTextIsSelectable(true)
                },
                ui.lp(-1, -2, 0f, 16, 0, 16, 10),
            )
            p.addView(
                ui.label("Android closes Sift when the permission arrives. Just open it again.", 13, ui.dim).apply {
                    setPadding(ui.dp(28), 0, ui.dp(28), ui.dp(14))
                }
            )
            p.addView(
                ui.line(16, 0, 16, 0).apply {
                    addView(ui.pill("Copy", false) { ui.copy(cmd) }, ui.lp(0, 48, 1f, 0, 0, 5))
                    addView(
                        ui.pill("Check") {
                            d.dismiss()
                            if (Launcher.hasReadLogs) use(Access.DIRECT) else toast("Not granted yet")
                        },
                        ui.lp(0, 48, 1f, 5),
                    )
                }
            )
        }
    }

    /** KernelSU and APatch never ask: they hide root until the app is switched on by hand. */
    private fun noRoot() =
        ui.sheet("Root was not granted") { p, d ->
            p.addView(
                ui.label(
                        "KernelSU or APatch: these do not ask. Open the manager, go to Superuser, find Sift and switch it on.\n\n" +
                            "Magisk: open Superuser and switch Sift on. If it is not in the list, tap Try again and choose Grant.\n\n" +
                            "No root on this phone? Use Shizuku or the computer way instead.",
                        15,
                        ui.dim,
                    )
                    .apply { setPadding(ui.dp(28), ui.dp(4), ui.dp(28), ui.dp(16)) }
            )
            p.addView(
                ui.line(16, 0, 16, 0).apply {
                    addView(ui.pill("Close", false) { d.dismiss() }, ui.lp(0, 48, 1f, 0, 0, 5))
                    addView(
                        ui.pill("Try again") {
                            d.dismiss()
                            use(Access.ROOT)
                        },
                        ui.lp(0, 48, 1f, 5),
                    )
                }
            )
        }

    private fun use(x: Access) {
        busy = x.name
        fill()
        work({ runCatching { Launcher.probe(x) } }) { r ->
            busy = ""
            val got = r.getOrNull()
            if (got?.get("logd") == "1") {
                val fresh = Prefs.access != x
                Prefs.access = x
                if (x == Access.ROOT && fresh) Prefs.buffers = Prefs.buffers + Buffers.KERNEL
                if (x != Access.ROOT) Prefs.buffers = (Prefs.buffers - Buffers.KERNEL).ifEmpty { setOf(0, 3, 4) }
                if (!prefs.contains("watch")) {
                    Prefs.watch = true
                    a.askNotifications()
                }
                WatchService.restart()
                Live.restart(true)
                toast("Ready")
            } else if (x == Access.ROOT) noRoot()
            else toast(r.exceptionOrNull()?.message ?: "It did not work. Try again.")
            fill()
        }
    }
}
