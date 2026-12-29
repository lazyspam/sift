package com.lazyexec.sift.logs

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.str
import com.lazyexec.sift.main
import com.lazyexec.sift.reader.Frames
import com.lazyexec.sift.reader.Launcher
import com.lazyexec.sift.reader.trouble

/**
 * The live log. The collector runs only while someone holds this (the Logs screen, or a page that reads the log).
 * Android keeps recent logs by itself, so after a break we ask for everything since the last line instead of streaming
 * in the background.
 */
object Live {
    sealed class State {
        object Idle : State()

        object Connecting : State()

        object Running : State()

        class Failed(val why: String) : State()
    }

    interface Listener {
        fun reset(lines: List<LogLine>)

        fun append(lines: List<LogLine>)

        fun changed()
    }

    private val engine = Handler(HandlerThread("engine", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper)
    private val lines = ArrayDeque<LogLine>()
    private val waiting = ArrayList<LogLine>()
    private val holders = HashSet<String>()
    private var running: Launcher.Running? = null
    private var generation = 0
    private var retry = 2000L
    private var lastLog = 0L
    private var lastKernel = 0L
    private var warmUntil = 0L
    private var posted = false
    private var matcher = Matcher(emptyList(), "", 2, Names::packages)

    // main thread
    var listener: Listener? = null
    var state: State = State.Idle
        private set

    var dropped = 0L
        private set

    var kernelDenied = false
        private set

    @Volatile
    var total = 0
        private set

    fun hold(who: String) = engine.post {
        engine.removeCallbacksAndMessages(RELEASE)
        if (holders.add(who) && running == null) {
            retry = 2000
            open()
        }
    }

    /** The screen may come right back (rotation, a dialog, a quick app switch): wait a little. */
    fun release(who: String, delay: Long = 4000) {
        engine.postAtTime(
            { if (holders.remove(who) && holders.isEmpty()) close() },
            RELEASE,
            android.os.SystemClock.uptimeMillis() + delay,
        )
    }

    /** Buffers or the access method changed. */
    fun restart(clear: Boolean) = engine.post {
        close()
        if (clear) {
            lines.clear()
            waiting.clear()
            lastLog = 0
            lastKernel = 0
            publishAll()
        }
        main.post {
            kernelDenied = false
            dropped = 0
        }
        if (holders.isNotEmpty()) {
            retry = 2000
            open()
        }
    }

    fun clear() = engine.post {
        lines.clear()
        waiting.clear()
        publishAll()
    }

    var query = ""
        private set

    fun filter(filters: List<Filter>, query: String, minPrio: Int) {
        this.query = query
        engine.post { apply(filters, query, minPrio) }
    }

    private fun apply(filters: List<Filter>, query: String, minPrio: Int) {
        matcher = Matcher(filters, query, minPrio, Names::packages)
        publishAll()
    }

    /** A copy of the newest lines, handed over on the main thread. */
    fun snapshot(filtered: Boolean, done: (List<LogLine>) -> Unit) = engine.post {
        val copy = if (filtered) lines.filter(matcher::matches) else lines.toList()
        main.post { done(copy) }
    }

    // ---- engine thread

    private fun set(s: State) = main.post {
        state = s
        listener?.changed()
    }

    private fun open() {
        val mine = ++generation
        set(State.Connecting)
        val buffers = Prefs.buffers
        val args = ArrayList<String>()
        args += "stream"
        args += "--lids=" + buffers.filter { it != Buffers.KERNEL }.joinToString(",")
        if (lastLog > 0) args += Launcher.since(lastLog + 1)
        if (Buffers.KERNEL in buffers) {
            args += "--kmsg"
            args += "--kstart=$lastKernel"
        }
        val access = Prefs.access
        Thread(
                {
                    var why = str(R.string.collector_stopped)
                    var denied = false
                    try {
                        val r = Launcher.open(access, args)
                        engine.post { if (mine == generation) running = r else r.close() }
                        r.use {
                            Frames(r.out)
                                .read(
                                    { batch -> engine.post { if (mine == generation) take(batch) } },
                                    { n ->
                                        main.post {
                                            dropped += n
                                            listener?.changed()
                                        }
                                    },
                                    { s ->
                                        when {
                                            s == "ready" ->
                                                engine.post {
                                                    if (mine != generation) return@post
                                                    retry = 2000
                                                    warmUntil = android.os.SystemClock.uptimeMillis() + 700
                                                    set(State.Running)
                                                }
                                            s == "kernel-denied" ->
                                                main.post {
                                                    kernelDenied = true
                                                    listener?.changed()
                                                }
                                            s == "logd-denied" -> {
                                                denied = true
                                                why = str(R.string.logs_denied)
                                            }
                                            else -> why = trouble(s)
                                        }
                                    },
                                )
                        }
                    } catch (e: Exception) {
                        why = e.message ?: e.javaClass.simpleName
                    }
                    engine.post {
                        if (mine != generation) return@post
                        running = null
                        set(State.Failed(why))
                        // Asking again by ourselves would only bring the question back over and over.
                        if (!denied)
                            engine.postAtTime(
                                { if (mine == generation && holders.isNotEmpty()) open() },
                                RETRY,
                                android.os.SystemClock.uptimeMillis() + retry,
                            )
                        retry = (retry * 2).coerceAtMost(60_000)
                    }
                },
                "collector",
            )
            .start()
    }

    private fun close() {
        generation++
        engine.removeCallbacksAndMessages(RETRY)
        running?.close()
        running = null
        publish()
        set(State.Idle)
    }

    private fun take(batch: List<LogLine>) {
        waiting += batch
        if (posted) return
        posted = true
        val now = android.os.SystemClock.uptimeMillis()
        engine.postAtTime(::publish, maxOf(now + 250, warmUntil)) // at most four screen updates a second
    }

    private fun publish() {
        posted = false
        if (waiting.isEmpty()) return
        val batch = if (waiting.any { it.buffer == Buffers.KERNEL }) waiting.sortedBy { it.time } else waiting.toList()
        waiting.clear()
        for (l in batch) if (l.buffer == Buffers.KERNEL) lastKernel = maxOf(lastKernel, l.time)
        else lastLog = maxOf(lastLog, l.time)
        lines.addAll(batch)
        val keep = Prefs.keep
        while (lines.size > keep) lines.removeFirst()
        total = lines.size
        val shown = batch.filter(matcher::matches)
        main.post { if (shown.isNotEmpty()) listener?.append(shown) else listener?.changed() }
    }

    private fun publishAll() {
        total = lines.size
        val shown = lines.filter(matcher::matches)
        main.post { listener?.reset(shown) }
    }

    private val RELEASE = Any()
    private val RETRY = Any()
}
