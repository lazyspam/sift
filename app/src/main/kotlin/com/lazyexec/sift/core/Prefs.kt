package com.lazyexec.sift.core

import com.lazyexec.sift.crash.CrashType
import com.lazyexec.sift.prefs
import com.lazyexec.sift.reader.Access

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

    val keep
        get() = prefs.getInt("keep", 50_000)

    val textSize
        get() = prefs.getInt("text_size", 12)

    val wrap
        get() = prefs.getBoolean("expanded", true)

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
