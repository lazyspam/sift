package com.lazyexec.sift.logs

import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.str
import com.lazyexec.sift.core.writeSafely
import java.io.File
import java.util.regex.Pattern
import org.json.JSONArray
import org.json.JSONObject

/** A saved filter. Empty fields are ignored; all given fields must match. */
data class Filter(
    val id: Long,
    val name: String = "",
    val enabled: Boolean = true,
    val including: Boolean = true,
    val levels: Set<Int> = emptySet(),
    val pkg: String = "",
    val uid: String = "",
    val pid: String = "",
    val tid: String = "",
    val tag: String = "",
    val content: String = "",
    val regex: Boolean = false,
    val caseSensitive: Boolean = false,
) {
    val isEmpty
        get() = levels.isEmpty() && listOf(pkg, uid, pid, tid, tag, content).all { it.isEmpty() }

    fun compile(packagesOf: (Int) -> List<String>): (LogLine) -> Boolean {
        val mask = levels.fold(0) { m, l -> m or (1 shl l) }
        val u = uid.toIntOrNull()
        val p = pid.toIntOrNull()
        val t = tid.toIntOrNull()
        val tagIs = text(tag, exact = true)
        val has = text(content, exact = false)
        return { l ->
            (mask == 0 || mask and (1 shl l.prio) != 0) &&
                (uid.isEmpty() || l.uid == u) &&
                (pid.isEmpty() || l.pid == p) &&
                (tid.isEmpty() || l.tid == t) &&
                (tagIs == null || tagIs(l.tag)) &&
                (has == null || has(l.msg)) &&
                (pkg.isEmpty() || pkg in packagesOf(l.uid))
        }
    }

    private fun text(want: String, exact: Boolean): ((String) -> Boolean)? {
        if (want.isEmpty()) return null
        if (regex) {
            val re =
                runCatching { Pattern.compile(want, if (caseSensitive) 0 else Pattern.CASE_INSENSITIVE) }.getOrNull()
                    ?: return {
                        false
                    }
            return { re.matcher(it).find() }
        }
        return if (exact) { s -> s.equals(want, !caseSensitive) } else { s -> s.contains(want, !caseSensitive) }
    }

    fun summary(): String {
        val parts = ArrayList<String>()
        if (levels.isNotEmpty()) parts += levels.sorted().joinToString("") { Levels.letter(it).toString() }
        if (pkg.isNotEmpty()) parts += pkg
        if (uid.isNotEmpty()) parts += str(R.string.filter_uid, uid)
        if (pid.isNotEmpty()) parts += str(R.string.filter_pid, pid)
        if (tid.isNotEmpty()) parts += str(R.string.filter_tid, tid)
        if (tag.isNotEmpty()) parts += str(R.string.filter_tag, tag)
        if (content.isNotEmpty()) parts += "“$content”"
        return parts.joinToString(" · ").ifEmpty { str(R.string.filter_empty) }
    }
}

/** Hides this message whatever numbers are in it. */
fun alike(l: LogLine): Filter {
    val s = l.msg.lineSequence().first().take(120)
    val like = Regex("\\d+").split(s).joinToString("\\d+") { if (it.isEmpty()) "" else Pattern.quote(it) }
    return Filter(
        System.nanoTime(),
        str(R.string.filter_hide_text, s.take(40).trim()),
        including = false,
        tag = if (l.tag.isEmpty()) "" else "^" + Pattern.quote(l.tag) + "$",
        content = "^$like",
        regex = true,
        caseSensitive = true,
    )
}

/** All enabled filters plus the search box, ready to run on many lines. */
class Matcher(filters: List<Filter>, query: String, private val minPrio: Int, packagesOf: (Int) -> List<String>) {
    private val on = filters.filter { it.enabled && !it.isEmpty }
    private val include = on.filter { it.including }.map { it.compile(packagesOf) }
    private val exclude = on.filter { !it.including }.map { it.compile(packagesOf) }
    private val q = query.trim()

    fun matches(l: LogLine): Boolean {
        if (l.prio < minPrio) return false
        if (exclude.any { it(l) }) return false
        if (include.isNotEmpty() && include.none { it(l) }) return false
        return q.isEmpty() || l.msg.contains(q, true) || l.tag.contains(q, true)
    }
}

object Filters {
    private val file
        get() = File(app.filesDir, "filters.json")

    private var cache: List<Filter>? = null

    @Synchronized
    fun all(): List<Filter> =
        cache ?: runCatching { parse(file.readText()) }.getOrDefault(emptyList()).also { cache = it }

    @Synchronized
    fun save(list: List<Filter>) {
        cache = list
        file.writeSafely(json(list))
    }

    fun put(f: Filter) =
        save(if (all().any { it.id == f.id }) all().map { if (it.id == f.id) f else it } else all() + f)

    fun remove(id: Long) = save(all().filter { it.id != id })

    fun json(list: List<Filter>): String =
        JSONArray()
            .apply {
                list.forEach { f ->
                    put(
                        JSONObject()
                            .put("id", f.id)
                            .put("name", f.name)
                            .put("enabled", f.enabled)
                            .put("including", f.including)
                            .put("levels", JSONArray(f.levels.sorted()))
                            .put("package", f.pkg)
                            .put("uid", f.uid)
                            .put("pid", f.pid)
                            .put("tid", f.tid)
                            .put("tag", f.tag)
                            .put("content", f.content)
                            .put("regex", f.regex)
                            .put("caseSensitive", f.caseSensitive)
                    )
                }
            }
            .toString(1)

    fun parse(s: String): List<Filter> {
        val a = JSONArray(s)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val lv = o.optJSONArray("levels")
            Filter(
                o.optLong("id", System.nanoTime() + i),
                o.optString("name"),
                o.optBoolean("enabled", true),
                o.optBoolean("including", true),
                if (lv == null) emptySet() else (0 until lv.length()).map { lv.getInt(it) }.toSet(),
                o.optString("package"),
                o.optString("uid"),
                o.optString("pid"),
                o.optString("tid"),
                o.optString("tag"),
                o.optString("content"),
                o.optBoolean("regex"),
                o.optBoolean("caseSensitive"),
            )
        }
    }
}
