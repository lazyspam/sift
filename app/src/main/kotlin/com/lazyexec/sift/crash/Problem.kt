package com.lazyexec.sift.crash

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
                Problem(it.groupValues[1], it.groupValues[2].ifBlank { "No reason given" })
            } ?: Problem(type.label, s)
        CrashType.ANR ->
            Problem(
                type.label,
                when {
                    s.startsWith("Input dispatching timed out") -> "Did not react to a touch or key in time"
                    s.startsWith("Broadcast of") -> "Took too long to handle a system message"
                    s.startsWith("executing service") ->
                        "A background service took too long: " +
                            s.substringAfter("executing service ").substringAfterLast('/')
                    s.contains("startForeground") -> "A service did not show its notification in time"
                    else -> s
                },
            )
        CrashType.NATIVE -> {
            val signal = Regex("\\((SIG[A-Z]+)\\)").find(s)?.groupValues?.get(1)
            val why =
                when (signal) {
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
