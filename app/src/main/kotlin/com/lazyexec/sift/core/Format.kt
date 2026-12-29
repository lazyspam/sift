package com.lazyexec.sift.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "5 min ago", for a glance. */
fun ago(t: Long, now: Long = System.currentTimeMillis()): String {
    val m = (now - t).coerceAtLeast(0) / 60_000
    return when {
        m < 1 -> "Just now"
        m < 60 -> "$m min ago"
        m < 48 * 60 -> "${m / 60} h ago"
        else -> "${m / 1440} days ago"
    }
}

object Clock {
    private fun f(p: String) =
        object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue() = SimpleDateFormat(p, Locale.US)
        }

    private val date = f("MM-dd")
    private val full = f("yyyy-MM-dd HH:mm:ss.SSS")
    private val file = f("yyyyMMdd-HHmmss")
    private val short = f("d MMM, HH:mm")

    /** By hand: every row on screen needs it, and SimpleDateFormat was a tenth of the work. */
    fun time(t: Long): String {
        val ms = Math.floorMod(t + java.util.TimeZone.getDefault().getOffset(t), 86_400_000L).toInt()
        val b = CharArray(12)
        fun put(at: Int, n: Int, v: Int) {
            var x = v
            for (i in at + n - 1 downTo at) {
                b[i] = '0' + x % 10
                x /= 10
            }
        }
        put(0, 2, ms / 3_600_000)
        b[2] = ':'
        put(3, 2, ms / 60_000 % 60)
        b[5] = ':'
        put(6, 2, ms / 1000 % 60)
        b[8] = '.'
        put(9, 3, ms % 1000)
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
        return when (day(now) - day(t)) {
            0L -> "Today, "
            1L -> "Yesterday, "
            else -> return short(t)
        } + time(t).take(5)
    }

    fun short(t: Long): String = short.get()!!.format(Date(t))
}

fun length(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun plural(n: Int, one: String, many: String = one + "s") = "%,d %s".format(n, if (n == 1) one else many)
