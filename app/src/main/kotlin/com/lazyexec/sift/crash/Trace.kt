package com.lazyexec.sift.crash

import com.lazyexec.sift.R
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.str

/** One row of a shortened report. A FOLD stands for the lines in [more]. */
class TraceRow(val kind: Kind, val text: String, val more: List<String> = emptyList()) {
    enum class Kind {
        HEAD,
        OWN,
        PLAIN,
        FOLD,
    }
}

/** A crash report made readable: what matters stays, long runs of Android's own code fold away. */
class Trace(val rows: List<TraceRow>, val where: String?, val thread: String?)

private val PLATFORM =
    listOf(
        "android.",
        "androidx.",
        "java.",
        "javax.",
        "jdk.",
        "sun.",
        "kotlin.",
        "kotlinx.",
        "dalvik.",
        "libcore.",
        "com.android.",
        "miui.",
        "com.google.android.material.",
    )

fun trace(type: CrashType, pkg: String, text: String): Trace =
    when (type) {
        CrashType.JAVA -> javaTrace(pkg, text)
        CrashType.NATIVE -> nativeTrace(pkg, text)
        CrashType.ANR ->
            Trace(text.lines().filter { it.isNotBlank() }.map { TraceRow(TraceRow.Kind.PLAIN, it) }, null, null)
    }

private class Folder(private val what: Int) {
    val rows = ArrayList<TraceRow>()
    private val run = ArrayList<String>()

    fun hide(s: String) {
        run += s
    }

    fun show(k: TraceRow.Kind, s: String) {
        flush()
        rows += TraceRow(k, s)
    }

    fun flush() {
        // A fold that hides one line only gets in the way.
        if (run.size == 1) rows += TraceRow(TraceRow.Kind.PLAIN, run[0].trim())
        else if (run.isNotEmpty()) rows += TraceRow(TraceRow.Kind.FOLD, many(what, run.size), run.toList())
        run.clear()
    }
}

private fun javaTrace(pkg: String, text: String): Trace {
    val own =
        (if (pkg.startsWith("com.android.") || pkg.startsWith("com.google.")) pkg
        else pkg.split('.').take(2).joinToString(".")) + "."
    val out = Folder(R.plurals.trace_android)
    var thread: String? = null
    var afterHead = false
    var where: String? = null
    var library: String? = null
    var frames = 0
    for (raw in text.lines()) {
        val s = raw.trim()
        when {
            s.isEmpty() || s.startsWith("Process: ") || s.startsWith("PID: ") -> {}
            "FATAL EXCEPTION" in s ->
                thread = s.substringAfter("FATAL EXCEPTION").substringAfter(": ", "").ifEmpty { null }
            s.startsWith("at ") -> {
                val f = s.removePrefix("at ")
                frames++
                when {
                    f.startsWith(own) -> {
                        out.show(TraceRow.Kind.OWN, s)
                        if (where == null) where = place(f)
                    }
                    PLATFORM.none { f.startsWith(it) } -> {
                        out.show(TraceRow.Kind.PLAIN, s)
                        if (library == null) library = place(f)
                    }
                    afterHead -> out.show(TraceRow.Kind.PLAIN, s)
                    else -> out.hide(raw)
                }
                afterHead = false
            }
            s.startsWith("... ") && s.endsWith(" more") -> out.hide(raw)
            else -> {
                val cause = s.startsWith("Caused by: ")
                // The last cause is the real one, so its place wins over the ones before.
                if (cause) {
                    val w = where
                    where = null
                    library = null
                    val rest = text.substringAfterLast("Caused by: ")
                    if (rest.lineSequence().none { it.trim().removePrefix("at ").startsWith(own) }) where = w
                }
                val head = cause || s.startsWith("Suppressed: ") || out.rows.isEmpty()
                out.show(if (head) TraceRow.Kind.HEAD else TraceRow.Kind.PLAIN, s)
                afterHead = head || afterHead
            }
        }
    }
    out.flush()
    return Trace(
        out.rows,
        where
            ?: library?.let { str(R.string.trace_library, it) }
            ?: if (frames > 0) str(R.string.trace_inside) else null,
        thread,
    )
}

/** "a.b.Foo.bar(Foo.kt:12)" is "Foo.kt:12, in bar". Without a real file name it is "Foo.bar". */
private fun place(f: String): String {
    val m = Regex("""^([\w$.]+)\.([\w$<>-]+)\(([^)]*)\)""").find(f) ?: return f
    val (type, method, file) = m.destructured
    return if (Regex("""[\w$]+\.(kt|java):\d+""").matches(file)) str(R.string.trace_place, file, method)
    else "${type.substringAfterLast('.')}.$method"
}

private fun nativeTrace(pkg: String, text: String): Trace {
    val out = Folder(R.plurals.trace_technical)
    var thread: String? = null
    var own: String? = null
    var first: String? = null
    var n = 0
    val frame = Regex("""^#(\d+) pc [0-9a-f]+\s+(\S+)\s*(?:\((.*)\))?$""")
    for (raw in text.lines()) {
        val s = raw.trim()
        if (s.startsWith("pid: ")) thread = Regex("name: (.+?)\\s+>>>").find(s)?.groupValues?.get(1)
        val m =
            if (s.startsWith("#"))
                frame.find(s.replace(Regex("""\s*\(BuildId: \w+\)"""), "").replace(Regex("""\(offset \w+\)\s*"""), ""))
            else null
        when {
            s.isEmpty() -> {}
            s.startsWith("signal ") || s.startsWith("Abort message:") || s.startsWith("Cause: ") ->
                out.show(TraceRow.Kind.HEAD, s)
            m != null -> {
                val (no, path, call) = m.destructured
                val name = path.substringAfterLast('/')
                val line = "#$no $name" + if (call.isEmpty()) "" else "  $call"
                val at =
                    if (call.isEmpty()) name
                    else str(R.string.trace_place, name, call.substringBefore('(').substringBeforeLast('+'))
                val mine = pkg in path || path.startsWith("/data/app/")
                if (first == null) first = at
                if (mine) {
                    if (own == null) own = at
                    out.show(TraceRow.Kind.OWN, line)
                } else if (n < 4) out.show(TraceRow.Kind.PLAIN, line) else out.hide(line)
                n++
            }
            else -> out.hide(raw)
        }
    }
    out.flush()
    // Stopped from outside: where it happened to be says nothing.
    return Trace(out.rows, own ?: first.takeIf { "SI_USER" !in text }, thread)
}

/** What this kind of crash usually means, for people who do not read stack traces. */
fun meaning(type: CrashType, title: String): String? {
    if (type == CrashType.ANR) return str(R.string.meaning_anr)
    if (type == CrashType.NATIVE)
        return if ("SI_USER" in title) str(R.string.meaning_outside) else str(R.string.meaning_native)
    Regex("""\b(?:[a-z]\w*\.)+permission\.([A-Z_]+)""")
        .find(title)
        ?.takeIf { "SecurityException" in title }
        ?.let {
            return str(R.string.meaning_permission, it.groupValues[1])
        }
    return when (problem(type, title).name) {
        "NullPointerException",
        "UninitializedPropertyAccessException",
        "KotlinNullPointerException" -> str(R.string.meaning_null)
        "CrashedByAdbException" -> str(R.string.meaning_adb)
        "OutOfMemoryError" -> str(R.string.meaning_memory)
        "StackOverflowError" -> str(R.string.meaning_stack)
        "SecurityException" -> str(R.string.meaning_security)
        "IndexOutOfBoundsException",
        "ArrayIndexOutOfBoundsException",
        "StringIndexOutOfBoundsException" -> str(R.string.meaning_bounds)
        "ClassCastException" -> str(R.string.meaning_cast)
        "NumberFormatException" -> str(R.string.meaning_number)
        "ArithmeticException" -> str(R.string.meaning_arithmetic)
        "ConcurrentModificationException" -> str(R.string.meaning_concurrent)
        "NoSuchMethodError",
        "NoSuchFieldError",
        "NoClassDefFoundError",
        "ClassNotFoundException",
        "AbstractMethodError" -> str(R.string.meaning_missing_code)
        "UnsatisfiedLinkError" -> str(R.string.meaning_missing_library)
        "NetworkOnMainThreadException" -> str(R.string.meaning_network)
        "CalledFromWrongThreadException" -> str(R.string.meaning_wrong_thread)
        "ActivityNotFoundException" -> str(R.string.meaning_activity)
        "NotFoundException" -> str(R.string.meaning_resource)
        "BadTokenException" -> str(R.string.meaning_window)
        "ForegroundServiceDidNotStartInTimeException" -> str(R.string.meaning_service_late)
        "ForegroundServiceStartNotAllowedException" -> str(R.string.meaning_service_background)
        "TransactionTooLargeException" -> str(R.string.meaning_too_large)
        "DeadObjectException",
        "DeadSystemException" -> str(R.string.meaning_dead)
        else -> null
    }
}
