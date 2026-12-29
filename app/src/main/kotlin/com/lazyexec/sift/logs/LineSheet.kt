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
import com.lazyexec.sift.core.str
import com.lazyexec.sift.record.Plan
import com.lazyexec.sift.record.recordSheet
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.appIcon

/** Everything about one line. */
fun lineSheet(a: MainActivity, l: LogLine, live: Boolean, around: (() -> Unit)?) {
    val ui = a.ui
    val pkg = Names.packages(l.uid).singleOrNull()
    val kernel = l.buffer == Buffers.KERNEL
    val name = if (kernel) str(R.string.buffer_kernel) else if (pkg != null) Names.label(pkg) else Names.of(l.uid)
    ui.sheet(null) { p, d ->
        ui.row(
                p,
                name,
                pkg ?: if (kernel) str(R.string.line_linux) else str(R.string.line_android),
                (if (pkg != null) appIcon(a, pkg) else ui.badge(R.drawable.ic_chip)),
                ui.label(Levels.name(l.prio), 13, ui.level(l.prio), true),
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
        fact(str(R.string.line_time), Clock.full(l.time))
        fact(str(R.string.line_tag), l.tag.ifEmpty { str(R.string.none) })
        if (!kernel) fact(str(R.string.line_process), str(R.string.line_ids, "${l.pid}", "${l.tid}", "${l.uid}"))
        if (live) fact(str(R.string.line_source), Buffers.name(l.buffer))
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
                act(R.drawable.ic_copy, str(R.string.copy)) { ui.copy(l.export()) }
                act(R.drawable.ic_ai, str(R.string.explain)) {
                    a.push(
                        AiPage(
                            a,
                            listOf(l),
                            str(R.string.line_ask),
                            str(R.string.line_from, l.tag),
                        )
                    )
                }
                if (around != null) act(R.drawable.ic_logs, str(R.string.line_around), around)
                act(R.drawable.ic_filter, str(R.string.line_filter)) {
                    val items =
                        arrayListOf<Pair<String, Filter>>(
                            str(R.string.only_tag) to Filter(System.nanoTime(), l.tag, tag = l.tag),
                            str(R.string.hide_tag) to
                                Filter(
                                    System.nanoTime(),
                                    str(R.string.hide_what, l.tag),
                                    including = false,
                                    tag = l.tag,
                                ),
                            str(R.string.line_hide_alike) to alike(l),
                        )
                    if (pkg != null) {
                        items += str(R.string.only_what, name) to Filter(System.nanoTime(), name, pkg = pkg)
                        items +=
                            str(R.string.hide_what, name) to
                                Filter(System.nanoTime(), str(R.string.hide_what, name), including = false, pkg = pkg)
                    }
                    ui.pick(str(R.string.line_filter), items.map { it.first }) { i ->
                        Filters.put(items[i].second)
                        toast(str(R.string.line_filter_added))
                        a.openLogs()
                    }
                }
                if (pkg != null) act(R.drawable.ic_record, str(R.string.record)) { recordSheet(a, Plan(listOf(pkg))) }
            }
        )
    }
}
