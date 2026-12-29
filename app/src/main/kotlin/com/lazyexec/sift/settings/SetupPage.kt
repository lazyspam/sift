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
import com.lazyexec.sift.core.str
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
                toast(str(R.string.setup_shizuku_no))
                fill()
            }
        }
    }

    override fun build() =
        scroll(str(R.string.settings_access), str(R.string.setup_about)) {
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
                if (busy == x.name) str(R.string.setup_checking) else about,
                ui.icon(icon, if (on) ui.accent else ui.dim),
                if (busy == x.name) ui.spinner()
                else if (on) ui.label(str(R.string.setup_in_use), 13, ui.accent, true) else ui.go(),
            ) {
                act()
            }
        }
        way(
            Access.ROOT,
            R.drawable.ic_root,
            str(R.string.access_root),
            str(R.string.setup_root_about),
        ) {
            use(Access.ROOT)
        }
        way(
            Access.SHIZUKU,
            R.drawable.ic_shizuku,
            str(R.string.access_shizuku),
            when {
                !Launcher.shizukuInstalled -> str(R.string.setup_shizuku_get)
                !Launcher.shizukuRunning -> str(R.string.setup_shizuku_start)
                else -> str(R.string.setup_shizuku_about)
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
                            toast(str(R.string.setup_shizuku_old))
                            fill()
                        }
                }
                Launcher.shizukuInstalled ->
                    a.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(a::startActivity)
                        ?: toast(str(R.string.setup_shizuku_open))
                else -> web("https://shizuku.rikka.app/download/")
            }
        }
        way(
            Access.DIRECT,
            R.drawable.ic_usb,
            str(R.string.setup_adb),
            if (Launcher.hasReadLogs) str(R.string.setup_adb_ready) else str(R.string.setup_adb_about),
        ) {
            if (Launcher.hasReadLogs) use(Access.DIRECT) else adb()
        }
        body.addView(
            ui.label(
                    str(R.string.setup_note),
                    13,
                    ui.dim,
                )
                .apply { setPadding(ui.dp(28), ui.dp(16), ui.dp(28), 0) }
        )

        val w = ui.group(body, str(R.string.setup_background))
        ui.toggle(w, str(R.string.setup_watch), str(R.string.setup_watch_about), Prefs.watch) {
            if (it && Prefs.access == Access.NONE) {
                toast(str(R.string.setup_first))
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
        ui.sheet(str(R.string.setup_adb_title)) { p, d ->
            p.addView(
                ui.label(str(R.string.setup_adb_how), 15, ui.dim).apply {
                    setPadding(ui.dp(28), ui.dp(4), ui.dp(28), ui.dp(12))
                }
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
                ui.label(str(R.string.setup_adb_closes), 13, ui.dim).apply {
                    setPadding(ui.dp(28), 0, ui.dp(28), ui.dp(14))
                }
            )
            p.addView(
                ui.line(16, 0, 16, 0).apply {
                    addView(ui.pill(str(R.string.copy), false) { ui.copy(cmd) }, ui.lp(0, 48, 1f, 0, 0, 5))
                    addView(
                        ui.pill(str(R.string.setup_check)) {
                            d.dismiss()
                            if (Launcher.hasReadLogs) use(Access.DIRECT) else toast(str(R.string.setup_not_yet))
                        },
                        ui.lp(0, 48, 1f, 5),
                    )
                }
            )
        }
    }

    /** KernelSU and APatch never ask: they hide root until the app is switched on by hand. */
    private fun noRoot() =
        ui.sheet(str(R.string.setup_root_no)) { p, d ->
            p.addView(
                ui.label(
                        listOf(R.string.setup_root_kernelsu, R.string.setup_root_magisk, R.string.setup_root_other)
                            .joinToString("\n\n") { str(it) },
                        15,
                        ui.dim,
                    )
                    .apply { setPadding(ui.dp(28), ui.dp(4), ui.dp(28), ui.dp(16)) }
            )
            p.addView(
                ui.line(16, 0, 16, 0).apply {
                    addView(ui.pill(str(R.string.close), false) { d.dismiss() }, ui.lp(0, 48, 1f, 0, 0, 5))
                    addView(
                        ui.pill(str(R.string.try_again)) {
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
                toast(str(R.string.setup_ready))
            } else if (x == Access.ROOT) noRoot() else toast(r.exceptionOrNull()?.message ?: str(R.string.setup_failed))
            fill()
        }
    }
}
