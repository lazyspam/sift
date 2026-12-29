package com.lazyexec.sift.logs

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
            MAIN -> "Main"
            RADIO -> "Radio"
            EVENTS -> "Events"
            SYSTEM -> "System"
            CRASH -> "Crash"
            else -> "Kernel"
        }

    fun about(b: Int) =
        when (b) {
            MAIN -> "What apps write"
            RADIO -> "Modem and calls"
            EVENTS -> "System events, very busy"
            SYSTEM -> "Android itself"
            CRASH -> "Crashes only"
            else -> "dmesg, needs root"
        }
}

object Levels {
    const val LETTERS = "VDIWEF"
    val NAMES = listOf("Verbose", "Debug", "Info", "Warning", "Error", "Fatal")

    fun letter(prio: Int) = LETTERS[(prio - 2).coerceIn(0, 5)]
}
