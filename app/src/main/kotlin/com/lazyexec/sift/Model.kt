package com.lazyexec.sift

import java.util.regex.Pattern

/** One log line. */
class LogLine(
    @JvmField val id: Long, @JvmField val time: Long, @JvmField val buffer: Int, @JvmField val prio: Int,
    @JvmField val pid: Int, @JvmField val tid: Int, @JvmField val uid: Int, @JvmField val tag: String, @JvmField val msg: String,
)

object Buffers {
    const val MAIN = 0; const val RADIO = 1; const val EVENTS = 2; const val SYSTEM = 3; const val CRASH = 4; const val KERNEL = 8
    val ALL = intArrayOf(MAIN, SYSTEM, CRASH, KERNEL, RADIO, EVENTS)
    fun name(b: Int) = when (b) {
        MAIN -> "Main"; RADIO -> "Radio"; EVENTS -> "Events"; SYSTEM -> "System"; CRASH -> "Crash"; else -> "Kernel"
    }
    fun about(b: Int) = when (b) {
        MAIN -> "What apps write"; RADIO -> "Modem and calls"; EVENTS -> "System events, very busy"
        SYSTEM -> "Android itself"; CRASH -> "Crashes only"; else -> "dmesg, needs root"
    }
}

object Levels {
    const val LETTERS = "VDIWEF"
    val NAMES = listOf("Verbose", "Debug", "Info", "Warning", "Error", "Fatal")
    fun letter(prio: Int) = LETTERS[(prio - 2).coerceIn(0, 5)]
}

/** A saved filter. Empty fields are ignored; all given fields must match. */
data class Filter(
    val id: Long, val name: String = "", val enabled: Boolean = true, val including: Boolean = true,
    val levels: Set<Int> = emptySet(), val pkg: String = "", val uid: String = "", val pid: String = "", val tid: String = "",
    val tag: String = "", val content: String = "", val regex: Boolean = false, val caseSensitive: Boolean = false,
) {
    val isEmpty get() = levels.isEmpty() && listOf(pkg, uid, pid, tid, tag, content).all { it.isEmpty() }

    fun compile(packagesOf: (Int) -> List<String>): (LogLine) -> Boolean {
        val mask = levels.fold(0) { m, l -> m or (1 shl l) }
        val u = uid.toIntOrNull(); val p = pid.toIntOrNull(); val t = tid.toIntOrNull()
        val tagIs = text(tag, exact = true); val has = text(content, exact = false)
        return { l ->
            (mask == 0 || mask and (1 shl l.prio) != 0) &&
                (uid.isEmpty() || l.uid == u) && (pid.isEmpty() || l.pid == p) && (tid.isEmpty() || l.tid == t) &&
                (tagIs == null || tagIs(l.tag)) && (has == null || has(l.msg)) &&
                (pkg.isEmpty() || pkg in packagesOf(l.uid))
        }
    }

    private fun text(want: String, exact: Boolean): ((String) -> Boolean)? {
        if (want.isEmpty()) return null
        if (regex) {
            val re = runCatching { Pattern.compile(want, if (caseSensitive) 0 else Pattern.CASE_INSENSITIVE) }.getOrNull() ?: return { false }
            return { re.matcher(it).find() }
        }
        return if (exact) { s -> s.equals(want, !caseSensitive) } else { s -> s.contains(want, !caseSensitive) }
    }

    fun summary(): String {
        val parts = ArrayList<String>()
        if (levels.isNotEmpty()) parts += levels.sorted().joinToString("") { Levels.letter(it).toString() }
        if (pkg.isNotEmpty()) parts += pkg
        if (uid.isNotEmpty()) parts += "uid $uid"
        if (pid.isNotEmpty()) parts += "pid $pid"
        if (tid.isNotEmpty()) parts += "tid $tid"
        if (tag.isNotEmpty()) parts += "tag $tag"
        if (content.isNotEmpty()) parts += "“$content”"
        return parts.joinToString(" · ").ifEmpty { "Matches nothing yet" }
    }
}

/** Hides this message whatever numbers are in it. */
fun alike(l: LogLine): Filter {
    val s = l.msg.lineSequence().first().take(120)
    val like = Regex("\\d+").split(s).joinToString("\\d+") { if (it.isEmpty()) "" else Pattern.quote(it) }
    return Filter(System.nanoTime(), "Hide “${s.take(40).trim()}”", including = false, tag = if (l.tag.isEmpty()) "" else "^" + Pattern.quote(l.tag) + "$", content = "^$like", regex = true, caseSensitive = true)
}

/** "android.app.RemoteServiceException$CrashedByAdbException: why" says no more than "CrashedByAdbException: why". */
fun brief(title: String): String = Regex("^(?:[a-z_][\\w]*\\.)+([A-Z][\\w$]*)").replace(title) { it.groupValues[1].substringAfterLast('$') }.lineSequence().first()

/** What went wrong, in two short lines: its name and why. */
class Problem(val name: String, val why: String) {
    /** Two crashes are the same problem when only numbers and addresses differ. */
    val key = name + "|" + why.replace(Regex("\\b(?:0x)?[0-9a-fA-F]*\\d[0-9a-fA-F]*\\b"), "#")
}

fun problem(type: CrashType, title: String): Problem {
    val s = brief(title).trim()
    return when (type) {
        CrashType.JAVA -> Regex("^([A-Z][\\w$]*)(?::\\s*(.*))?$").find(s)?.let { Problem(it.groupValues[1], it.groupValues[2].ifBlank { "No reason given" }) } ?: Problem(type.label, s)
        CrashType.ANR -> Problem(type.label, when {
            s.startsWith("Input dispatching timed out") -> "Did not react to a touch or key in time"
            s.startsWith("Broadcast of") -> "Took too long to handle a system message"
            s.startsWith("executing service") -> "A background service took too long: " + s.substringAfter("executing service ").substringAfterLast('/')
            s.contains("startForeground") -> "A service did not show its notification in time"
            else -> s
        })
        CrashType.NATIVE -> {
            val signal = Regex("\\((SIG[A-Z]+)\\)").find(s)?.groupValues?.get(1)
            val why = when (signal) {
                "SIGSEGV" -> "Used memory it may not touch"
                "SIGABRT" -> "Stopped itself after an error"
                "SIGBUS" -> "Used a broken memory address"
                "SIGFPE" -> "Impossible calculation, like dividing by zero"
                "SIGILL" -> "Ran code this phone does not understand"
                "SIGTRAP" -> "Hit a built-in safety stop"
                else -> null
            }
            when {
                s.startsWith("Abort message:") -> Problem(type.label, s.substringAfter(':').trim().trim('\'', '"'))
                "SI_USER" in s && signal != null -> Problem(type.label, "Another process ended it ($signal)")
                why != null -> Problem(type.label, "$why ($signal)")
                else -> Problem(type.label, s)
            }
        }
    }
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

enum class CrashType(val label: String) { JAVA("Java crash"), NATIVE("Native crash"), ANR("Not responding") }

class CrashReport(val time: Long, val type: CrashType, val pkg: String, val title: String, val text: String)

/**
 * Puts crash reports back together. Lines of one crash arrive in a burst from one process, but two
 * crashes can interleave, so every process gets its own pending report.
 */
class CrashAssembler(private val packageOf: (Int) -> String?, private val emit: (CrashReport) -> Unit) {
    private class Pending(val first: LogLine, val type: CrashType) { val text = StringBuilder(); var last = 0L }
    private val open = LinkedHashMap<Int, Pending>()

    fun add(l: LogLine, now: Long) {
        if (l.buffer == Buffers.EVENTS) { anr(l); return }
        val java = l.tag == "AndroidRuntime"
        val native = l.tag == "DEBUG" || l.tag == "crash_dump64" || l.tag == "crash_dump32"
        if (!java && !native) return
        val starts = if (java) l.msg.startsWith("FATAL EXCEPTION") || l.msg.startsWith("*** FATAL EXCEPTION") else l.msg.startsWith("*** *** ***")
        if (starts) { open.remove(l.pid)?.let(::finish); open[l.pid] = Pending(l, if (java) CrashType.JAVA else CrashType.NATIVE) }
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
            val pkg = process?.substringBefore(':') ?: if (lines.first().contains("SYSTEM PROCESS")) "android" else packageOf(p.first.uid)
            emit(CrashReport(p.first.time, p.type, pkg ?: "unknown", title.trim(), lines.joinToString("\n")))
        } else {
            val pkg = lines.firstNotNullOfOrNull { Regex(">>> (.+?) <<<").find(it)?.groupValues?.get(1) }
            val title = lines.firstOrNull { it.startsWith("signal ") }
            val why = lines.firstOrNull { it.startsWith("Abort message:") }
            emit(CrashReport(p.first.time, p.type, pkg?.substringBefore(':') ?: "unknown",
                (why ?: title ?: "Native crash").trim(), lines.joinToString("\n")))
        }
    }

    private fun anr(l: LogLine) {
        if (l.tag != "am_anr") return
        val f = l.msg.removePrefix("[").removeSuffix("]").split(",", limit = 5) // user, pid, process, flags, reason
        if (f.size < 5) return
        emit(CrashReport(l.time, CrashType.ANR, f[2].substringBefore(':'), f[4], "ANR in ${f[2]}\nPID: ${f[1]}\nReason: ${f[4]}"))
    }

    private companion object { const val MAX = 400_000 }
}
