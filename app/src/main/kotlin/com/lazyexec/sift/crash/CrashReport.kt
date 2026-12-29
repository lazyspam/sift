package com.lazyexec.sift.crash

import com.lazyexec.sift.R
import com.lazyexec.sift.core.str
import com.lazyexec.sift.logs.Buffers
import com.lazyexec.sift.logs.LogLine

enum class CrashType(private val text: Int) {
    JAVA(R.string.crash_java),
    NATIVE(R.string.crash_native),
    ANR(R.string.crash_anr);

    val label
        get() = str(text)
}

class CrashReport(val time: Long, val type: CrashType, val pkg: String, val title: String, val text: String)

/**
 * Puts crash reports back together. Lines of one crash arrive in a burst from one process, but two crashes can
 * interleave, so every process gets its own pending report.
 */
class CrashAssembler(private val packageOf: (Int) -> String?, private val emit: (CrashReport) -> Unit) {
    private class Pending(val first: LogLine, val type: CrashType) {
        val text = StringBuilder()
        var last = 0L
    }

    private val open = LinkedHashMap<Int, Pending>()

    fun add(l: LogLine, now: Long) {
        if (l.buffer == Buffers.EVENTS) {
            anr(l)
            return
        }
        val java = l.tag == "AndroidRuntime"
        val native = l.tag == "DEBUG" || l.tag == "crash_dump64" || l.tag == "crash_dump32"
        if (!java && !native) return
        val starts =
            if (java) l.msg.startsWith("FATAL EXCEPTION") || l.msg.startsWith("*** FATAL EXCEPTION")
            else l.msg.startsWith("*** *** ***")
        if (starts) {
            open.remove(l.pid)?.let(::finish)
            open[l.pid] = Pending(l, if (java) CrashType.JAVA else CrashType.NATIVE)
        }
        val p = open[l.pid] ?: return
        if (p.text.length < MAX) p.text.append(l.msg).append('\n')
        p.last = now
    }

    /** Emits reports that went quiet. Returns true while some are still open. */
    fun settle(now: Long, quiet: Long = 1200): Boolean {
        val done = open.filterValues { now - it.last >= quiet }.keys.toList()
        done.forEach { finish(open.remove(it)!!) }
        return open.isNotEmpty()
    }

    private fun finish(p: Pending) {
        val lines = p.text.trimEnd().lines()
        if (p.type == CrashType.JAVA) {
            val process = lines.firstNotNullOfOrNull { Regex("^Process: ([^,\\s]+)").find(it)?.groupValues?.get(1) }
            val at = lines.indexOfFirst { it.startsWith("Process: ") || it.startsWith("PID: ") }
            val title = lines.drop(maxOf(at, 0) + 1).firstOrNull { it.isNotBlank() } ?: lines.first()
            val pkg =
                process?.substringBefore(':')
                    ?: if (lines.first().contains("SYSTEM PROCESS")) "android" else packageOf(p.first.uid)
            emit(CrashReport(p.first.time, p.type, pkg ?: "unknown", title.trim(), lines.joinToString("\n")))
        } else {
            val pkg = lines.firstNotNullOfOrNull { Regex(">>> (.+?) <<<").find(it)?.groupValues?.get(1) }
            val title = lines.firstOrNull { it.startsWith("signal ") }
            val why = lines.firstOrNull { it.startsWith("Abort message:") }
            emit(
                CrashReport(
                    p.first.time,
                    p.type,
                    pkg?.substringBefore(':') ?: "unknown",
                    (why ?: title ?: "").trim(),
                    lines.joinToString("\n"),
                )
            )
        }
    }

    private fun anr(l: LogLine) {
        if (l.tag != "am_anr") return
        val f = l.msg.removePrefix("[").removeSuffix("]").split(",", limit = 5) // user, pid, process, flags, reason
        if (f.size < 5) return
        emit(
            CrashReport(
                l.time,
                CrashType.ANR,
                f[2].substringBefore(':'),
                f[4],
                "ANR in ${f[2]}\nPID: ${f[1]}\nReason: ${f[4]}",
            )
        )
    }

    private companion object {
        const val MAX = 400_000
    }
}
