package com.lazyexec.sift.crash

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.export
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.str
import com.lazyexec.sift.logs.LogLine
import com.lazyexec.sift.main
import com.lazyexec.sift.prefs
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.reader.Frames
import com.lazyexec.sift.reader.Launcher
import com.lazyexec.sift.reader.trouble
import com.lazyexec.sift.record.Recorder
import com.lazyexec.sift.toast

/**
 * Keeps the crash watch (and a recording, when one runs) alive. The collector sleeps until Android writes a crash, so
 * this costs next to nothing.
 */
class WatchService : Service() {
    private val worker =
        Handler(HandlerThread("watch", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper)
    private var running: Launcher.Running? = null
    private var watching = false
    private var generation = 0
    private var retry = 5000L
    @Volatile private var asleep = false
    private val assembler = CrashAssembler({ Names.packages(it).firstOrNull() }, ::found)

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        active = this
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        when (i?.action) {
            STOP_RECORDING -> Recorder.stop()
            PAUSE_RECORDING -> Recorder.pause(!Recorder.paused)
            MARK_RECORDING -> {
                Recorder.mark()
                toast(str(R.string.mark_number, num(Recorder.marks)))
            }
        }
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, notification())
        sync()
        return if (Prefs.watch) START_STICKY else START_NOT_STICKY
    }

    private fun sync() {
        if (!Prefs.watch && Recorder.file == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        getSystemService(NotificationManager::class.java).notify(1, notification())
        val want = Prefs.watch
        worker.post { if (want && !watching) open() else if (!want && watching) close() }
    }

    private fun notification(): Notification {
        val rec = Recorder.file != null
        val b =
            Notification.Builder(this, Notify.WATCH)
                .setSmallIcon(if (rec) R.drawable.ic_record else R.drawable.ic_logs)
                .setOngoing(true)
                .setContentTitle(
                    if (!rec)
                        (if (!asleep) str(R.string.watching)
                        else if (Prefs.access == Access.SHIZUKU) str(R.string.watch_start_shizuku)
                        else str(R.string.watch_open_sift))
                    else if (Recorder.paused) str(R.string.recording_paused)
                    else str(R.string.recording_what, Recorder.plan.label)
                )
                .setContentIntent(
                    PendingIntent.getActivity(
                        this,
                        1,
                        Intent(this, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                )
        if (rec) {
            b.setUsesChronometer(!Recorder.paused)
                .setShowWhen(!Recorder.paused)
                .setWhen(System.currentTimeMillis() - Recorder.took)
            fun act(a: String, n: Int, s: String) =
                b.addAction(
                    Notification.Action.Builder(
                            null,
                            s,
                            PendingIntent.getService(
                                this,
                                n,
                                Intent(this, WatchService::class.java).setAction(a),
                                PendingIntent.FLAG_IMMUTABLE,
                            ),
                        )
                        .build()
                )
            act(PAUSE_RECORDING, 2, if (Recorder.paused) str(R.string.resume) else str(R.string.pause))
            if (!Recorder.paused) act(MARK_RECORDING, 4, str(R.string.mark))
            act(STOP_RECORDING, 3, str(R.string.stop))
        }
        return b.build()
    }

    // ---- worker thread

    private fun open() {
        // Android refuses an app that is not on screen, and remembers that for a minute.
        if (Prefs.access == Access.DIRECT && Build.VERSION.SDK_INT >= 33 && !MainActivity.visible) {
            say(str(R.string.watch_asks), true)
            return
        }
        watching = true
        val mine = ++generation
        val from = prefs.getLong("crash_seen", 0)
        val args = ArrayList(listOf("watch"))
        if (from > 0) args += Launcher.since(from + 1)
        if (!Prefs.collects(CrashType.ANR)) args += "--no-anr"
        val access = Prefs.access
        var denied = false
        Thread(
                {
                    try {
                        val r = Launcher.open(access, args)
                        worker.post { if (mine == generation) running = r else r.close() }
                        r.use {
                            Frames(r.out)
                                .read(
                                    { batch -> worker.post { if (mine == generation) take(batch) } },
                                    {},
                                    { s ->
                                        if (s == "logd-denied") {
                                            denied = true
                                            say(
                                                str(R.string.watch_denied),
                                                true,
                                            )
                                        } else if (s == "ready") say("", false) else say(trouble(s))
                                        if (s == "ready") worker.post { retry = 5000 }
                                    },
                                )
                        }
                    } catch (e: Exception) {
                        say(e.message ?: str(R.string.watch_stopped))
                    }
                    worker.post {
                        if (mine != generation) return@post
                        watching = false
                        running = null
                        // Without Shizuku there is nothing to poll for: App starts us again when it is back.
                        if (access == Access.SHIZUKU && !Launcher.shizukuRunning) {
                            say(str(R.string.watch_shizuku_stopped), true)
                            return@post
                        }
                        if (denied) return@post // until Sift is opened
                        worker.postDelayed({ if (Prefs.watch && !watching && active === this) open() }, retry)
                        retry = (retry * 3).coerceAtMost(30 * 60_000L)
                    }
                },
                "crash-watch",
            )
            .start()
    }

    private fun say(s: String, sleep: Boolean? = null) = main.post {
        status = s
        if (sleep != null) sleeping(sleep)
        Crashes.onChange?.invoke()
    }

    /** Android asks for log access only while Sift is open, so say so instead of pretending to watch. */
    private fun sleeping(on: Boolean) {
        if (asleep == on || active !== this) return
        asleep = on
        getSystemService(NotificationManager::class.java).notify(1, notification())
    }

    private fun close() {
        generation++
        watching = false
        running?.close()
        running = null
    }

    private fun take(batch: List<LogLine>) {
        val now = System.currentTimeMillis()
        batch.forEach { assembler.add(it, now) }
        prefs.edit().putLong("crash_seen", maxOf(prefs.getLong("crash_seen", 0), batch.maxOf { it.time })).apply()
        settle()
    }

    private fun settle() {
        worker.removeCallbacksAndMessages(SETTLE)
        if (assembler.settle(System.currentTimeMillis()))
            worker.postAtTime(::settle, SETTLE, android.os.SystemClock.uptimeMillis() + 1300)
    }

    private fun found(r: CrashReport) {
        if (!Prefs.collects(r.type) || r.pkg in Prefs.muted) return
        val c = Crashes.add(r) ?: return
        if (System.currentTimeMillis() - r.time < 600_000) before(c)
        // Old crashes found on the first run are listed, not announced.
        if (Prefs.notifies(r.type) && System.currentTimeMillis() - r.time < 120_000) Notify.crash(c)
    }

    /** One look back at the app's own lines, only now that it crashed. */
    private fun before(c: Crash) {
        if (Prefs.access == Access.DIRECT && !MainActivity.visible) return // Android would refuse
        val access = Prefs.access
        Thread(
                {
                    runCatching {
                        val kept = ArrayDeque<LogLine>()
                        val args =
                            listOf("stream", "--dump", "--lids=0,3,4", Launcher.since(c.time - 60_000)) +
                                Launcher.only(listOf(c.pkg))
                        Launcher.open(access, args).use { r ->
                            Frames(r.out)
                                .read(
                                    { b ->
                                        for (l in b) if (l.time <= c.time + 1000) {
                                            kept += l
                                            if (kept.size > 1500) kept.removeFirst()
                                        }
                                    },
                                    {},
                                    {},
                                )
                        }
                        if (kept.isNotEmpty())
                            c.before.bufferedWriter().use { w ->
                                kept
                                    .sortedBy { it.time }
                                    .forEach {
                                        w.write(it.export())
                                        w.write("\n")
                                    }
                            }
                    }
                },
                "before",
            )
            .start()
    }

    override fun onDestroy() {
        active = null
        worker.post {
            close()
            worker.looper.quitSafely()
        }
        super.onDestroy()
    }

    companion object {
        const val STOP_RECORDING = "stop"
        const val PAUSE_RECORDING = "pause"
        const val MARK_RECORDING = "mark"
        private val SETTLE = Any()
        private var active: WatchService? = null
        /** Last word from the collector, for the Home screen. */
        var status = ""
            private set

        val isRunning
            get() = active != null

        fun start(c: Context) {
            runCatching { c.startForegroundService(Intent(c, WatchService::class.java)) }
        }

        /** Sift is on screen: a watch that was refused in the background can start now. */
        fun nudge() = active?.let { s ->
            s.worker.postDelayed(
                {
                    if (Prefs.watch && !s.watching) {
                        s.retry = 5000
                        s.open()
                    }
                },
                500,
            )
        }

        fun refresh(@Suppress("UNUSED_PARAMETER") c: Context) = main.post { active?.sync() }

        /** Access method or crash types changed. */
        fun restart() = main.post {
            active?.let { s ->
                s.worker.post { s.close() }
                s.sync()
            } ?: if (Prefs.watch) start(app) else Unit
        }
    }
}

/** After a restart of the phone and after an update of Sift: both stop the crash watch. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        // Shizuku is not up yet at this point; App picks that case up.
        if (Prefs.watch && Prefs.access != Access.SHIZUKU) WatchService.start(c)
    }
}
