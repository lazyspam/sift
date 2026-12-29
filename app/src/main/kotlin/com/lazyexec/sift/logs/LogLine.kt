package com.lazyexec.sift.logs

import com.lazyexec.sift.R
import com.lazyexec.sift.core.str

/** One log line. */
class LogLine(
    @JvmField val id: Long,
    @JvmField val time: Long,
    @JvmField val buffer: Int,
    @JvmField val prio: Int,
    @JvmField val pid: Int,
    @JvmField val tid: Int,
    @JvmField val uid: Int,
    @JvmField val tag: String,
    @JvmField val msg: String,
)

object Buffers {
    const val MAIN = 0
    const val RADIO = 1
    const val EVENTS = 2
    const val SYSTEM = 3
    const val CRASH = 4
    const val KERNEL = 8
    val ALL = intArrayOf(MAIN, SYSTEM, CRASH, KERNEL, RADIO, EVENTS)

    fun name(b: Int) =
        when (b) {
            MAIN -> str(R.string.buffer_main)
            RADIO -> str(R.string.buffer_radio)
            EVENTS -> str(R.string.buffer_events)
            SYSTEM -> str(R.string.buffer_system)
            CRASH -> str(R.string.buffer_crash)
            else -> str(R.string.buffer_kernel)
        }

    fun about(b: Int) =
        when (b) {
            MAIN -> str(R.string.buffer_main_about)
            RADIO -> str(R.string.buffer_radio_about)
            EVENTS -> str(R.string.buffer_events_about)
            SYSTEM -> str(R.string.buffer_system_about)
            CRASH -> str(R.string.buffer_crash_about)
            else -> str(R.string.buffer_kernel_about)
        }
}

object Levels {
    const val LETTERS = "VDIWEF"
    private val names =
        intArrayOf(
            R.string.level_verbose,
            R.string.level_debug,
            R.string.level_info,
            R.string.level_warning,
            R.string.level_error,
            R.string.level_fatal,
        )
    private val ups =
        intArrayOf(
            R.string.level_all,
            R.string.level_debug_up,
            R.string.level_info_up,
            R.string.level_warning_up,
            R.string.level_error_up,
            R.string.level_fatal,
        )

    fun name(prio: Int) = str(names[(prio - 2).coerceIn(0, 5)])

    fun names() = names.map { str(it) }

    /** This level and the more serious ones. */
    fun up(prio: Int) = str(ups[(prio - 2).coerceIn(0, 5)])

    fun letter(prio: Int) = LETTERS[(prio - 2).coerceIn(0, 5)]
}
