package com.lazyexec.sift

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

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
}

lateinit var app: App private set
lateinit var prefs: SharedPreferences private set

val main = Handler(Looper.getMainLooper())
private val pool = Executors.newFixedThreadPool(2) { Thread(it, "work").apply { priority = Thread.MIN_PRIORITY + 1; isDaemon = true } }

/** Work off the main thread, then back on it. */
fun <T> work(job: () -> T, done: (T) -> Unit = {}) {
    pool.execute {
        val r = runCatching(job)
        main.post { r.onSuccess(done).onFailure { toast(it.message ?: it.javaClass.simpleName) } }
    }
}

fun toast(s: String) = Toast.makeText(app, s, Toast.LENGTH_SHORT).show()

object Prefs {
    var access: Access
        get() = runCatching { Access.valueOf(prefs.getString("access", "")!!) }.getOrDefault(Access.NONE)
        set(v) = prefs.edit().putString("access", v.name).apply()
    var watch: Boolean
        get() = prefs.getBoolean("watch", false)
        set(v) = prefs.edit().putBoolean("watch", v).apply()
    var buffers: Set<Int>
        get() = prefs.getStringSet("buffers", setOf("0", "3", "4"))!!.map { it.toInt() }.toSet()
        set(v) = prefs.edit().putStringSet("buffers", v.map { it.toString() }.toSet()).apply()
    val keep get() = prefs.getInt("keep", 50_000)
    val textSize get() = prefs.getInt("text_size", 12)
    val wrap get() = prefs.getBoolean("expanded", true)
    fun shows(field: String) = prefs.getBoolean("show_$field", field in setOf("time", "app", "tag"))
    fun collects(t: CrashType) = prefs.getBoolean("collect_${t.name}", true)
    fun notifies(t: CrashType) = prefs.getBoolean("notify_${t.name}", true)
    var muted: Set<String>
        get() = prefs.getStringSet("muted", emptySet())!!
        set(v) = prefs.edit().putStringSet("muted", v).apply()
    var minPrio: Int
        get() = prefs.getInt("min_prio", 2)
        set(v) = prefs.edit().putInt("min_prio", v).apply()
}

/** "5 min ago", for a glance. */
fun ago(t: Long, now: Long = System.currentTimeMillis()): String {
    val m = (now - t).coerceAtLeast(0) / 60_000
    return when { m < 1 -> "Just now"; m < 60 -> "$m min ago"; m < 48 * 60 -> "${m / 60} h ago"; else -> "${m / 1440} days ago" }
}

object Clock {
    private fun f(p: String) = object : ThreadLocal<SimpleDateFormat>() { override fun initialValue() = SimpleDateFormat(p, Locale.US) }
    private val date = f("MM-dd"); private val full = f("yyyy-MM-dd HH:mm:ss.SSS"); private val file = f("yyyyMMdd-HHmmss"); private val short = f("d MMM, HH:mm")
    /** By hand: every row on screen needs it, and SimpleDateFormat was a tenth of the work. */
    fun time(t: Long): String {
        val ms = Math.floorMod(t + java.util.TimeZone.getDefault().getOffset(t), 86_400_000L).toInt()
        val b = CharArray(12)
        fun put(at: Int, n: Int, v: Int) { var x = v; for (i in at + n - 1 downTo at) { b[i] = '0' + x % 10; x /= 10 } }
        put(0, 2, ms / 3_600_000); b[2] = ':'; put(3, 2, ms / 60_000 % 60); b[5] = ':'; put(6, 2, ms / 1000 % 60); b[8] = '.'; put(9, 3, ms % 1000)
        return String(b)
    }
    private val day = f("EEE")
    fun weekday(t: Long): String = day.get()!!.format(Date(t))
    fun date(t: Long): String = date.get()!!.format(Date(t))
    fun full(t: Long): String = full.get()!!.format(Date(t))
    fun file(t: Long): String = file.get()!!.format(Date(t))
    /** Like [short], but says today and yesterday. */
    fun near(t: Long, now: Long = System.currentTimeMillis()): String {
        fun day(x: Long) = Math.floorDiv(x + java.util.TimeZone.getDefault().getOffset(x), 86_400_000L)
        return when (day(now) - day(t)) { 0L -> "Today, "; 1L -> "Yesterday, "; else -> return short(t) } + time(t).take(5)
    }
    fun short(t: Long): String = short.get()!!.format(Date(t))
}

/** uid to app names, cached: asked for on every line. */
object Names {
    private val system = mapOf(0 to "root", 1000 to "system", 1001 to "radio", 1002 to "bluetooth", 1010 to "wifi", 1013 to "media", 1027 to "nfc",
        1036 to "logd", 1041 to "audioserver", 1047 to "cameraserver", 1073 to "network_stack", 2000 to "shell", 9999 to "nobody")
    private val packages = ConcurrentHashMap<Int, List<String>>()
    private val names = ConcurrentHashMap<Int, String>()

    fun packages(uid: Int): List<String> = packages.getOrPut(uid) {
        runCatching { app.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull() ?: emptyList()
    }

    /** One package: its name. Several sharing a uid: the shared name, not a random one of them. */
    fun of(uid: Int): String = names.getOrPut(uid) {
        val p = packages(uid)
        when {
            system.containsKey(uid) -> system[uid]!!
            p.size == 1 -> p[0]
            p.size > 1 -> runCatching { app.packageManager.getNameForUid(uid) }.getOrNull()?.substringBefore(':') ?: p[0]
            else -> uid.toString()
        }
    }

    fun label(pkg: String): String = runCatching {
        app.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
    }.getOrDefault(pkg)

    fun icon(pkg: String) = runCatching { app.packageManager.getApplicationIcon(pkg) }.getOrNull()
}

/** Every line of an export looks like logcat's threadtime format, so other tools can read it. */
fun LogLine.export(): String {
    val head = "${Clock.date(time)} ${Clock.time(time)} ${uid.toString().padStart(5)} ${pid.toString().padStart(5)} ${tid.toString().padStart(5)} ${Levels.letter(prio)} $tag: "
    return if ('\n' in msg) msg.lineSequence().joinToString("\n") { head + it } else head + msg
}
