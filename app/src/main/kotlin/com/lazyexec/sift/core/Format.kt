package com.lazyexec.sift.core

import android.text.format.DateFormat
import androidx.annotation.StringRes
import com.lazyexec.sift.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Clock {
    private fun f(p: String) =
        object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue() = SimpleDateFormat(p, Locale.US)
        }

    private val date = f("MM-dd")
    private val full = f("yyyy-MM-dd HH:mm:ss.SSS")
    private val file = f("yyyyMMdd-HHmmss")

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

    /** For people: in the order and words of their language. The others stay the same everywhere, like the log. */
    private fun local(parts: String, t: Long): String {
        val l = texts.locale
        return SimpleDateFormat(DateFormat.getBestDateTimePattern(l, parts), l).format(Date(t))
    }

    fun weekday(t: Long) = local("EEE", t)

    fun date(t: Long): String = date.get()!!.format(Date(t))

    fun full(t: Long): String = full.get()!!.format(Date(t))

    fun file(t: Long): String = file.get()!!.format(Date(t))

    fun short(t: Long) = local("dMMMHHmm", t)

    /** Like [short], but says today and yesterday. The texts can be others, with the time as %1$s. */
    fun near(
        t: Long,
        @StringRes today: Int = R.string.time_today,
        @StringRes yesterday: Int = R.string.time_yesterday,
        @StringRes older: Int? = null,
        seconds: Boolean = false,
    ): String {
        fun day(x: Long) = Math.floorDiv(x + java.util.TimeZone.getDefault().getOffset(x), 86_400_000L)
        val time = time(t).take(if (seconds) 8 else 5)
        return when (day(System.currentTimeMillis()) - day(t)) {
            0L -> str(today, time)
            1L -> str(yesterday, time)
            else ->
                (if (seconds) local("dMMMHHmmss", t) else short(t)).let { if (older == null) it else str(older, it) }
        }
    }
}

fun length(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(texts.locale, s / 3600, s / 60 % 60, s % 60)
    else "%d:%02d".format(texts.locale, s / 60, s % 60)
}
