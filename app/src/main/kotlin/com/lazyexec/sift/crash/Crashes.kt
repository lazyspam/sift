package com.lazyexec.sift.crash

import com.lazyexec.sift.app
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.writeSafely
import com.lazyexec.sift.main
import java.io.File
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject

class Crash(val id: Long, val time: Long, val type: CrashType, val pkg: String, val title: String) {
    val file
        get() = File(app.filesDir, "crashes/$id.txt")

    /** What the app logged in the minute before. */
    val before
        get() = File(app.filesDir, "crashes/$id.log")

    val problem by lazy { problem(type, title) }
    /** For lists: the name of an exception says enough, the other kinds need theirs. */
    val line
        get() = "${problem.name}: ${problem.why}".take(120)

    fun delete() {
        file.delete()
        before.delete()
    }
}

object Crashes {
    private const val MAX = 500
    private val index
        get() = File(app.filesDir, "crashes.json")

    private var cache: List<Crash>? = null
    var onChange: (() -> Unit)? = null

    /** newest first */
    @Synchronized
    fun all(): List<Crash> =
        cache
            ?: runCatching {
                    val a = JSONArray(index.readText())
                    (0 until a.length())
                        .map { a.getJSONObject(it) }
                        .map {
                            Crash(
                                it.getLong("id"),
                                it.getLong("time"),
                                CrashType.valueOf(it.getString("type")),
                                it.getString("pkg"),
                                it.getString("title"),
                            )
                        }
                }
                .getOrDefault(emptyList())
                .also { cache = it }

    /** Reads them again: their words may be in another language now. */
    @Synchronized
    fun forget() {
        cache = null
    }

    @Synchronized
    fun add(r: CrashReport): Crash? {
        val list = all()
        if (list.any { it.pkg == r.pkg && it.type == r.type && Math.abs(it.time - r.time) < 5 }) return null
        val c = Crash(maxOf(r.time, (list.maxOfOrNull { it.id } ?: 0) + 1), r.time, r.type, r.pkg, r.title.take(300))
        c.file.parentFile!!.mkdirs()
        c.file.writeText(r.text)
        save((list + c).sortedByDescending { it.time })
        return c
    }

    @Synchronized
    fun remove(ids: Set<Long>) =
        save(
            all().filter { c ->
                if (c.id in ids) {
                    c.delete()
                    false
                } else true
            }
        )

    private fun save(l: List<Crash>) {
        l.drop(MAX).forEach { it.delete() }
        cache = l.take(MAX)
        index.writeSafely(
            JSONArray()
                .apply {
                    cache!!.forEach {
                        put(
                            JSONObject()
                                .put("id", it.id)
                                .put("time", it.time)
                                .put("type", it.type.name)
                                .put("pkg", it.pkg)
                                .put("title", it.title)
                        )
                    }
                }
                .toString()
        )
        main.post { onChange?.invoke() }
    }
}

/** The last seven days: when each starts, its name, and how many crashes it had. */
fun lastWeek(all: List<Crash>): Triple<List<Long>, List<String>, List<Int>> {
    val c =
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -6)
        }
    val starts = (0..6).map { c.timeInMillis.also { c.add(Calendar.DAY_OF_YEAR, 1) } }
    return Triple(
        starts,
        starts.map { Clock.weekday(it) },
        starts.indices.map { i -> all.count { it.time >= starts[i] && (i == 6 || it.time < starts[i + 1]) } },
    )
}
