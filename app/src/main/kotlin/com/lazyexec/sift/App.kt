package com.lazyexec.sift

import android.app.Application
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.crash.Crashes
import com.lazyexec.sift.crash.Notify
import com.lazyexec.sift.crash.WatchService
import com.lazyexec.sift.reader.Access
import java.util.concurrent.Executors
import rikka.shizuku.Shizuku

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        app = this
        prefs = getSharedPreferences("settings", MODE_PRIVATE)
        Notify.channels(this)
        // Shizuku starts after boot, whenever the user starts it: pick the crash watch up again then.
        Shizuku.addBinderReceivedListenerSticky {
            if (Prefs.watch && Prefs.access == Access.SHIZUKU) WatchService.start(this)
        }
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        // Another language: these were written in the old one.
        Notify.channels(this)
        Crashes.forget()
        WatchService.refresh(this)
    }
}

lateinit var app: App
    private set
lateinit var prefs: SharedPreferences
    private set
val main = Handler(Looper.getMainLooper())
private val pool =
    Executors.newFixedThreadPool(2) {
        Thread(it, "work").apply {
            priority = Thread.MIN_PRIORITY + 1
            isDaemon = true
        }
    }

/** Work off the main thread, then back on it. */
fun <T> work(job: () -> T, done: (T) -> Unit = {}) {
    pool.execute {
        val r = runCatching(job)
        main.post { r.onSuccess(done).onFailure { toast(it.message ?: it.javaClass.simpleName) } }
    }
}

fun toast(s: String) = Toast.makeText(app, s, Toast.LENGTH_SHORT).show()
