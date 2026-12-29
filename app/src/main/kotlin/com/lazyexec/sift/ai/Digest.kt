package com.lazyexec.sift.ai

import com.lazyexec.sift.logs.Levels
import com.lazyexec.sift.logs.LogLine

/**
 * Makes logs small and safe before they go to an AI provider: hides personal data, folds repeats and keeps the lines
 * that explain a problem. Everything here runs on the phone.
 */
object Digest {
    class Result(val text: String, val refs: Map<Int, LogLine>, val hidden: Int, val total: Int, val shown: Int) {
        /** Rough: log text averages a little over three characters per token. */
        val tokens
            get() = text.length / 3
    }

    private val rules =
        listOf(
            Regex("eyJ[\\w-]{8,}\\.[\\w-]{8,}\\.[\\w-]*") to "<token>",
            Regex("(?i)\\b(bearer|basic)\\s+[\\w.~+/=-]{8,}") to "$1 <token>",
            Regex(
                "(?i)\\b([\\w-]*(?:api[_-]?key|token|secret|passw(?:or)?d|pwd|authorization|cookie|session[_-]?id))(\"?\\s*[=:]\\s*\"?)(?!<)[^\\s\"',;&)}\\]]+"
            ) to "$1$2<secret>",
            Regex("\\b(?:sk|pk|ghp|gho|xox[abp])[-_][\\w-]{10,}") to "<key>",
            Regex("\\bAIza[\\w-]{20,}") to "<key>",
            Regex("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)*\\.[A-Za-z]{2,}") to "<email>",
            Regex("\\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b") to "<mac>",
            Regex("\\b(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\b") to "<ip>",
            Regex("(?i)\\b(?:[0-9a-f]{1,4}:){4,7}[0-9a-f]{1,4}\\b") to "<ip>",
            Regex("(?i)\\b(?:[0-9a-f]{1,4}:){1,6}(?::[0-9a-f]{1,4}){1,6}\\b") to "<ip>",
            Regex("(?i)\\b(lat(?:itude)?|lon(?:gitude)?|lng)(\\s*[=:]\\s*)-?\\d+\\.\\d+") to "$1$2<place>",
            Regex(
                "(?i)\\b((?:android|device)[_-]?id|serial(?:no)?|imei|imsi|iccid|ssid)(\"?\\s*[=:]\\s*\"?)(?!<)[^\\s\"',;&)}\\]]+"
            ) to "$1$2<id>",
            Regex("\\b\\d{14,16}\\b") to "<number>",
            Regex("(?<![\\w.])\\+\\d[\\d ()-]{8,16}\\d\\b") to "<phone>",
        )

    fun redact(s: String, count: (Int) -> Unit = {}): String {
        var r = s
        for ((re, to) in rules) {
            var n = 0
            val next =
                re.replace(r) { m ->
                    n++
                    expand(to, m)
                }
            if (n > 0) {
                count(n)
                r = next
            }
        }
        return r
    }

    private fun expand(t: String, m: MatchResult) =
        Regex("\\$(\\d)").replace(t) { m.groupValues.getOrElse(it.groupValues[1].toInt()) { "" } }

    private val numbers = Regex("0x[0-9a-fA-F]+|\\d+")

    private fun template(l: LogLine) = "${l.prio}|${l.tag}|" + numbers.replace(l.msg.take(200), "#")

    private class Group(val first: Int, var count: Int)

    fun of(lines: List<LogLine>, budget: Int, name: (Int) -> String, clock: (Long) -> String): Result {
        // 1. Fold lines that only differ in their numbers.
        val groups = LinkedHashMap<String, Group>()
        lines.forEachIndexed { i, l -> groups.getOrPut(template(l)) { Group(i, 0) }.count++ }

        // 2. Problems first, then what happened around them, then the newest of the rest.
        val picked = java.util.TreeSet<Int>()
        var room = budget
        fun cost(i: Int) = minOf(lines[i].msg.length, LINE) + lines[i].tag.length + 40
        fun pick(i: Int): Boolean {
            if (i !in lines.indices || i in picked) return true
            if (room < cost(i)) return false
            room -= cost(i)
            picked += i
            return true
        }
        val reps = groups.values.toList()
        val bad = reps.filter { lines[it.first].prio >= 6 }.sortedByDescending { it.first }
        run { bad.forEach { if (!pick(it.first)) return@run } }
        run {
            reps
                .filter { lines[it.first].prio == 5 }
                .sortedByDescending { it.first }
                .forEach { if (!pick(it.first)) return@run }
        }
        run { bad.take(60).forEach { g -> for (d in 1..4) if (!pick(g.first - d) || !pick(g.first + d)) return@run } }
        run { reps.asReversed().forEach { if (!pick(it.first)) return@run } }

        // 3. Write them in order, each with a number the answer can point back to.
        val out = StringBuilder()
        val refs = HashMap<Int, LogLine>()
        var hidden = 0
        var n = 0
        val counts = reps.associate { it.first to it.count }
        for (i in picked) {
            val l = lines[i]
            n++
            refs[n] = l
            out.append("[L")
                .append(n)
                .append("] ")
                .append(clock(l.time))
                .append(' ')
                .append(Levels.letter(l.prio))
                .append(' ')
                .append(name(l.uid))
                .append('/')
                .append(redact(l.tag) { hidden += it })
                .append(": ")
                .append(
                    redact(if (l.msg.length > LINE) l.msg.take(LINE) + "…" else l.msg) { hidden += it }
                        .replace("\n", "\n    ")
                )
            counts[i]?.takeIf { it > 1 }?.let { out.append("  (×").append(it).append(" similar)") }
            out.append('\n')
        }
        return Result(out.toString(), refs, hidden, lines.size, n)
    }

    private const val LINE = 1200
}
