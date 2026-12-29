package com.lazyexec.sift.logs

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.ai.AiPage
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.export
import com.lazyexec.sift.record.Plan
import com.lazyexec.sift.record.recordSheet
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.appIcon

/** Everything about one line. */
fun lineSheet(a: MainActivity, l: LogLine, live: Boolean, around: (() -> Unit)?) {
    val ui = a.ui
    val pkg = Names.packages(l.uid).singleOrNull()
    val kernel = l.buffer == Buffers.KERNEL
    val name = if (kernel) "Kernel" else if (pkg != null) Names.label(pkg) else Names.of(l.uid)
    ui.sheet(null) { p, d ->
        ui.row(
                p,
                name,
                pkg ?: if (kernel) "Linux itself" else "Part of Android",
                (if (pkg != null) appIcon(a, pkg) else ui.badge(R.drawable.ic_chip)),
                ui.label(Levels.NAMES[l.prio.coerceIn(2, 7) - 2], 13, ui.level(l.prio), true),
            )
            .setPadding(ui.dp(24), ui.dp(4), ui.dp(24), ui.dp(8))
        p.addView(
            ui.label(l.msg.take(20_000), 13).apply {
                typeface = Typeface.MONOSPACE
                background = ui.round(ui.card, 14)
                setTextIsSelectable(true)
                setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
            },
            ui.lp(-1, -2, 0f, 14, 4, 14, 0),
        )
        fun fact(k: String, v: String) =
            p.addView(
                ui.line(28, 5, 28, 5).apply {
                    addView(ui.label(k, 13, ui.dim), ui.lp(84, -2))
                    addView(ui.label(v, 13).apply { setTextIsSelectable(true) }, ui.lp(0, -2, 1f))
                }
            )
        p.addView(View(a), ui.lp(1, 8))
        fact("Time", Clock.full(l.time))
        fact("Tag", l.tag.ifEmpty { "None" })
        if (!kernel) fact("Process", "${l.pid}, thread ${l.tid}, user id ${l.uid}")
        if (live) fact("Source", Buffers.name(l.buffer))
        p.addView(
            ui.line(8, 8, 8, 0).apply {
                fun act(icon: Int, s: String, f: () -> Unit) =
                    addView(
                        ui.column(2, 10, 2, 10).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                            background = ui.ripple(null, 14)
                            contentDescription = s
                            setOnClickListener {
                                d.dismiss()
                                f()
                            }
                            addView(ui.icon(icon, ui.accent, 22))
                            addView(
                                ui.label(s, 12, ui.dim).apply {
                                    gravity = Gravity.CENTER
                                    setPadding(0, ui.dp(5), 0, 0)
                                }
                            )
                        },
                        ui.lp(0, -2, 1f),
                    )
                act(R.drawable.ic_copy, "Copy") { ui.copy(l.export()) }
                act(R.drawable.ic_ai, "Explain") {
                    a.push(
                        AiPage(
                            a,
                            listOf(l),
                            "What does this log line mean? Should I worry about it?",
                            "One line from ${l.tag}",
                        )
                    )
                }
                if (around != null) act(R.drawable.ic_logs, "Around it", around)
                act(R.drawable.ic_filter, "Filter") {
                    val items =
                        arrayListOf<Pair<String, Filter>>(
                            "Show only this tag" to Filter(System.nanoTime(), l.tag, tag = l.tag),
                            "Hide this tag" to
                                Filter(System.nanoTime(), "Hide ${l.tag}", including = false, tag = l.tag),
                            "Hide messages like this" to alike(l),
                        )
                    if (pkg != null) {
                        items += "Show only $name" to Filter(System.nanoTime(), name, pkg = pkg)
                        items += "Hide $name" to Filter(System.nanoTime(), "Hide $name", including = false, pkg = pkg)
                    }
                    ui.pick("Filter", items.map { it.first }) { i ->
                        Filters.put(items[i].second)
                        toast("Filter added")
                        a.openLogs()
                    }
                }
                if (pkg != null) act(R.drawable.ic_record, "Record") { recordSheet(a, Plan(listOf(pkg))) }
            }
        )
    }
}
