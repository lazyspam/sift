package com.lazyexec.sift.crash

import com.lazyexec.sift.R
import com.lazyexec.sift.core.str

/** "android.app.RemoteServiceException$CrashedByAdbException: why" says no more than "CrashedByAdbException: why". */
fun brief(title: String): String =
    Regex("^(?:[a-z_][\\w]*\\.)+([A-Z][\\w$]*)")
        .replace(title) { it.groupValues[1].substringAfterLast('$') }
        .lineSequence()
        .first()

/** What went wrong, in two short lines: its name and why. */
class Problem(val name: String, val why: String) {
    /** Two crashes are the same problem when only numbers and addresses differ. */
    val key = name + "|" + why.replace(Regex("\\b(?:0x)?[0-9a-fA-F]*\\d[0-9a-fA-F]*\\b"), "#")
}

fun problem(type: CrashType, title: String): Problem {
    val s = brief(title).trim()
    return when (type) {
        CrashType.JAVA ->
            Regex("^([A-Z][\\w$]*)(?::\\s*(.*))?$").find(s)?.let {
                Problem(it.groupValues[1], it.groupValues[2].ifBlank { str(R.string.problem_no_reason) })
            } ?: Problem(type.label, s)
        CrashType.ANR ->
            Problem(
                type.label,
                when {
                    s.startsWith("Input dispatching timed out") -> str(R.string.problem_input)
                    s.startsWith("Broadcast of") -> str(R.string.problem_broadcast)
                    s.startsWith("executing service") ->
                        str(
                            R.string.problem_service,
                            s.substringAfter("executing service ").substringAfterLast('/'),
                        )
                    s.contains("startForeground") -> str(R.string.problem_notification)
                    else -> s
                },
            )
        CrashType.NATIVE -> {
            val signal = Regex("\\((SIG[A-Z]+)\\)").find(s)?.groupValues?.get(1)
            val why =
                when (signal) {
                    "SIGSEGV" -> str(R.string.problem_segv)
                    "SIGABRT" -> str(R.string.problem_abrt)
                    "SIGBUS" -> str(R.string.problem_bus)
                    "SIGFPE" -> str(R.string.problem_fpe)
                    "SIGILL" -> str(R.string.problem_ill)
                    "SIGTRAP" -> str(R.string.problem_trap)
                    else -> null
                }
            when {
                s.startsWith("Abort message:") -> Problem(type.label, s.substringAfter(':').trim().trim('\'', '"'))
                "SI_USER" in s && signal != null -> Problem(type.label, str(R.string.problem_other_process, signal))
                why != null -> Problem(type.label, "$why ($signal)")
                else -> Problem(type.label, s.ifEmpty { str(R.string.problem_no_reason) })
            }
        }
    }
}
