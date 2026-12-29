package com.lazyexec.sift.record

import android.os.SystemClock
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.export
import com.lazyexec.sift.core.fileSize
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.str
import com.lazyexec.sift.crash.Notify
import com.lazyexec.sift.crash.WatchService
import com.lazyexec.sift.logs.Buffers
import com.lazyexec.sift.logs.Filters
import com.lazyexec.sift.logs.LogLine
import com.lazyexec.sift.logs.Matcher
import com.lazyexec.sift.main
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.reader.Frames
import com.lazyexec.sift.reader.Launcher
import com.lazyexec.sift.reader.trouble
import com.lazyexec.sift.toast
import java.io.BufferedWriter
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** The facts about a recording, kept next to it. */
class Meta(
    val apps: List<String>,
    val since: Long,
    val took: Long,
    val lines: Int,
    val errors: Int,
    val crashes: Int,
    val marks: Int,
) {
    fun json() =
        JSONObject()
            .put("apps", JSONArray(apps))
            .put("since", since)
            .put("took", took)
            .put("lines", lines)
            .put("errors", errors)
            .put("crashes", crashes)
            .put("marks", marks)
}

/**
 * Recordings have a collector of their own. It drops other apps' lines before they reach Sift, so recording one app
 * costs next to nothing, and it does not care what the Logs screen is doing.
 */
object Recorder {
    const val MARK = "SiftMark"
    private const val BEATS = 48
    private const val MAX_BYTES = 200L shl 20
    val dir
        get() = File(app.filesDir, "recordings").apply { mkdirs() }

    private var out: BufferedWriter? = null
    private var running: Launcher.Running? = null
    private var generation = 0
    private var matcher = Matcher(emptyList(), "", 2, Names::packages)
    private var from = 0L
    private var bytes = 0L
    private var pausedAt = 0L
    private var pausedFor = 0L
    private var started = 0L

    var plan = Plan()
        private set

    @Volatile
    var file: File? = null
        private set

    @Volatile
    var since = 0L
        private set

    @Volatile
    var count = 0
        private set

    @Volatile
    var errors = 0
        private set

    @Volatile
    var crashes = 0
        private set

    @Volatile
    var marks = 0
        private set

    @Volatile
    var paused = false
        private set

    /** Why nothing arrives, if so. */
    @Volatile
    var problem = ""
        private set

    private val recent = ArrayDeque<LogLine>()
    var onChange: (() -> Unit)? = null
    private var told = false

    val size
        get() = bytes

    // Lines in each of the last seconds. Kept here, so the picture is whole when you come back to it.
    private val beat = IntArray(BEATS)
    private val beatBad = BooleanArray(BEATS)
    private val beatAt = LongArray(BEATS)

    private fun beat(l: LogLine) {
        val s = SystemClock.elapsedRealtime() / 1000
        val i = (s % BEATS).toInt()
        if (beatAt[i] != s) {
            beatAt[i] = s
            beat[i] = 0
            beatBad[i] = false
        }
        beat[i]++
        if (l.prio >= 6) beatBad[i] = true
    }

    @Synchronized
    fun beats(): Pair<IntArray, BooleanArray> {
        val s = SystemClock.elapsedRealtime() / 1000
        val n = IntArray(BEATS)
        val b = BooleanArray(BEATS)
        for (k in 0 until BEATS) {
            val t = s - (BEATS - 1 - k)
            val i = (t % BEATS).toInt()
            if (beatAt[i] == t) {
                n[k] = beat[i]
                b[k] = beatBad[i]
            }
        }
        return n to b
    }

    /** Recorded time, without the pauses. */
    val took
        get() =
            SystemClock.elapsedRealtime() -
                started -
                pausedFor -
                if (paused) SystemClock.elapsedRealtime() - pausedAt else 0

    fun list(): List<File> =
        dir.listFiles { f -> f.extension == "log" && f != file }?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    private fun side(f: File) = File(f.parentFile, f.nameWithoutExtension + ".json")

    fun meta(f: File): Meta? = runCatching {
        val o = JSONObject(side(f).readText())
        val a = o.getJSONArray("apps")
        Meta(
            List(a.length()) { a.getString(it) },
            o.getLong("since"),
            o.getLong("took"),
            o.getInt("lines"),
            o.getInt("errors"),
            o.getInt("crashes"),
            o.getInt("marks"),
        )
    }
        .getOrNull()

    fun title(f: File) = f.nameWithoutExtension.replace(Regex(" \\d{8}-\\d{6}$"), "")

    fun delete(f: File) {
        side(f).delete()
        f.delete()
    }

    fun rename(f: File, name: String): Boolean {
        val clean = clean(name)
        val to = File(f.parentFile, "$clean.log")
        if (clean.isEmpty() || to.exists()) return false
        val s = side(f)
        return f.renameTo(to).also { if (it) s.renameTo(side(to)) }
    }

    private fun clean(s: String) = s.replace(Regex("[/\\\\:*?\"<>|\\x00]"), "-").trim('.', ' ').take(80)

    @Synchronized fun recent(): List<LogLine> = recent.toList()

    /** What was logged in the last minutes, read in one go. Blocks. */
    fun past(minutes: Int, pkg: String? = null): List<LogLine> {
        val start = System.currentTimeMillis() - minutes * 60_000L
        val out = ArrayDeque<LogLine>()
        var why = ""
        val args =
            arrayListOf(
                "stream",
                "--dump",
                "--lids=" + (Prefs.buffers + Buffers.CRASH - Buffers.KERNEL).joinToString(","),
                Launcher.since(start),
            )
        if (pkg != null) args += Launcher.only(listOf(pkg))
        else if (Buffers.KERNEL in Prefs.buffers && Prefs.access == Access.ROOT) {
            args += "--kmsg"
            args += "--kstart=$start"
        }
        Launcher.open(Prefs.access, args).use { r ->
            Frames(r.out)
                .read(
                    { b ->
                        for (l in b) if (l.time >= start) {
                            out += l
                            if (out.size > RecordingPage.MAX) out.removeFirst()
                        }
                    },
                    {},
                    { if (it != "ready" && it != "kernel-denied") why = it },
                )
        }
        if (out.isEmpty() && why.isNotEmpty())
            throw java.io.IOException(if (why == "logd-denied") str(R.string.past_denied) else trouble(why))
        return out.sortedBy { it.time }
    }

    /** [remember] makes it the plan the big button starts next time. */
    @Synchronized
    fun start(p: Plan, remember: Boolean = true) {
        if (file != null) return
        plan = p
        if (remember) Plan.last = p
        since = System.currentTimeMillis()
        started = SystemClock.elapsedRealtime()
        pausedFor = 0
        count = 0
        errors = 0
        crashes = 0
        marks = 0
        paused = false
        bytes = 0
        problem = ""
        recent.clear()
        beatAt.fill(-1)
        from = since - p.back * 60_000L
        matcher = Matcher(if (p.filters) Filters.all() else emptyList(), "", p.minPrio, Names::packages)
        file =
            File(dir, "${clean(p.label)} ${Clock.file(since)}.log").also {
                out = it.bufferedWriter()
                side(it).writeText(facts().toString())
            }
        open()
        limit()
        WatchService.start(app)
        changed()
    }

    private fun limit() {
        main.removeCallbacksAndMessages(LIMIT)
        if (plan.minutes > 0)
            main.postAtTime(
                { if (!paused) finish(many(R.plurals.finish_minutes, plan.minutes)) },
                LIMIT,
                SystemClock.uptimeMillis() + maxOf(0, plan.minutes * 60_000L - took),
            )
    }

    private fun facts() = Meta(plan.apps, since, took, count, errors, crashes, marks).json()

    /**
     * Paused means the collector is gone. Only the plain permission keeps it: Android would not let us start it again
     * while another app is on screen, so there the lines are thrown away instead.
     */
    @Synchronized
    fun pause(on: Boolean) {
        if (file == null || on == paused) return
        if (on) {
            if (Prefs.access != Access.DIRECT) close()
            pausedAt = SystemClock.elapsedRealtime()
            paused = true
            main.removeCallbacksAndMessages(LIMIT)
        } else {
            pausedFor += SystemClock.elapsedRealtime() - pausedAt
            paused = false
            from = System.currentTimeMillis()
            if (running == null) open()
            limit()
        }
        WatchService.refresh(app)
        changed()
    }

    /** Puts a line of your own into the recording, to find the moment again. */
    @Synchronized
    fun mark(note: String = "") {
        val w = out ?: return
        marks++
        val l =
            LogLine(
                -marks.toLong(),
                System.currentTimeMillis(),
                0,
                4,
                android.os.Process.myPid(),
                android.os.Process.myTid(),
                android.os.Process.myUid(),
                MARK,
                note.replace('\n', ' ').ifEmpty { str(R.string.mark_number, num(marks)) },
            )
        runCatching {
            write(w, l)
            w.flush()
        }
        changed()
    }

    @Synchronized
    fun stop(): File? {
        val f = file ?: return null
        main.removeCallbacksAndMessages(LIMIT)
        close()
        runCatching { out?.close() }
        runCatching { side(f).writeText(facts().toString()) }
        out = null
        file = null
        paused = false
        WatchService.refresh(app)
        changed()
        return f
    }

    private fun finish(why: String) {
        val f = stop() ?: return
        toast(str(R.string.finish_saved, why))
        Notify.recorded(f, why)
    }

    fun save(lines: List<LogLine>, name: String = str(R.string.saved_lines)): File {
        val f = File(dir, "$name ${Clock.file(System.currentTimeMillis())}.log")
        f.bufferedWriter().use { w ->
            lines.forEach {
                w.write(it.export())
                w.write("\n")
            }
        }
        val t = lines.firstOrNull()?.time ?: 0
        side(f)
            .writeText(
                Meta(
                        emptyList(),
                        t,
                        (lines.lastOrNull()?.time ?: 0) - t,
                        lines.size,
                        lines.count { it.prio >= 6 },
                        lines.count(::isCrash),
                        0,
                    )
                    .json()
                    .toString()
            )
        return f
    }

    private fun close() {
        generation++
        running?.close()
        running = null
    }

    private fun open() {
        val mine = ++generation
        denied = false
        val args =
            arrayListOf(
                "stream",
                "--lids=" + (Prefs.buffers + Buffers.CRASH - Buffers.KERNEL).joinToString(","),
                "--prio=${plan.minPrio}",
                Launcher.since(from),
            )
        if (plan.apps.isEmpty()) {
            if (Buffers.KERNEL in Prefs.buffers && Prefs.access == Access.ROOT) {
                args += "--kmsg"
                args += "--kstart=$from"
            }
        } else args += Launcher.only(plan.apps)
        val access = Prefs.access
        Thread(
                {
                    var why = str(R.string.collector_stopped)
                    var refused = false
                    try {
                        val r = Launcher.open(access, args)
                        synchronized(this) { if (mine == generation) running = r else r.close() }
                        r.use {
                            Frames(r.out)
                                .read(
                                    { b -> take(mine, b) },
                                    {},
                                    { s ->
                                        if (s == "ready") {
                                            problem = ""
                                            changed()
                                        } else if (s == "logd-denied") {
                                            refused = true
                                            why = str(R.string.record_denied)
                                        } else if (s != "kernel-denied") why = trouble(s)
                                    },
                                )
                        }
                    } catch (e: Exception) {
                        why = e.message ?: str(R.string.collector_stopped)
                    }
                    synchronized(this) {
                        if (mine != generation || file == null) return@Thread
                        running = null
                        problem = why
                        denied = refused
                        changed()
                        if (refused) {
                            main.postDelayed({ if (MainActivity.visible) nudge() }, 61_000)
                            return@Thread
                        } // asking from the background only gets another no
                        main.postDelayed(
                            { synchronized(this) { if (mine == generation && file != null && !paused) open() } },
                            5000,
                        )
                    }
                },
                "recorder",
            )
            .start()
    }

    /** Sift is on screen: now Android may say yes. Nothing is lost, the phone still has the lines in between. */
    @Synchronized
    fun nudge() {
        if (file != null && !paused && denied) {
            problem = ""
            open()
        }
    }

    /** Android refused the log: only a visible Sift may ask again. */
    private var denied = false

    private fun write(w: BufferedWriter, l: LogLine) {
        val s = l.export()
        w.write(s)
        w.write("\n")
        bytes += s.length + 1
        count++
        beat(l)
        recent.addLast(l)
        if (recent.size > 40) recent.removeFirst()
    }

    @Synchronized
    private fun take(mine: Int, lines: List<LogLine>) {
        val w = out ?: return
        if (mine != generation || paused) return
        try {
            for (l in lines) {
                from = maxOf(from, l.time + 1)
                val crash = isCrash(l)
                if (!crash && !matcher.matches(l)) continue
                write(w, l)
                if (l.prio >= 6) errors++
                if (crash) {
                    crashes++
                    if (plan.stopOnCrash)
                        main.postAtTime(
                            { finish(str(R.string.finish_crashed, plan.label)) },
                            LIMIT,
                            SystemClock.uptimeMillis() + 2500,
                        )
                }
            }
            w.flush()
            if (bytes > MAX_BYTES) main.post { finish(str(R.string.finish_full, fileSize(MAX_BYTES))) }
        } catch (e: java.io.IOException) {
            main.post { finish(str(R.string.finish_failed, "${e.message}")) }
        }
        changed()
    }

    /** The first line of a crash report. */
    fun isCrash(l: LogLine) =
        l.prio >= 6 &&
            (l.tag == "AndroidRuntime" && l.msg.startsWith("FATAL EXCEPTION") ||
                l.tag == "DEBUG" && l.msg.startsWith("*** *** ***")) || l.tag == "am_anr"

    /** At most twice a second, however busy the log is. */
    private fun changed() {
        if (told) return
        told = true
        main.postDelayed(
            {
                told = false
                onChange?.invoke()
                Floating.update()
            },
            500,
        )
    }

    private val LIMIT = Any()
}
