package com.lazyexec.sift.logs

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.lazyexec.sift.App
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.percent
import com.lazyexec.sift.core.str
import com.lazyexec.sift.main
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.record.Plan
import com.lazyexec.sift.record.recordSheet
import com.lazyexec.sift.ui.Loading
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.appIcon
import com.lazyexec.sift.ui.appInfo
import com.lazyexec.sift.ui.appear
import com.lazyexec.sift.ui.setSub
import com.lazyexec.sift.work

/** Who fills the log? Often the app that keeps the phone awake. */
class BusyPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout

    private class App(val uid: Int) {
        var n = 0
        var bad = 0
        val tags = HashMap<String, Int>()
    }

    override fun build() =
        scroll(
            str(R.string.busy_title),
            str(R.string.busy_counting),
            actions =
                listOf(
                    ui.button(R.drawable.ic_past, str(R.string.busy_again)) {
                        loading()
                        count()
                    }
                ),
        ) {
            body = ui.column()
            it.addView(body)
            loading()
        }

    private fun loading() {
        body.removeAllViews()
        drawn = false
        ui.group(body).addView(Loading(ui, Loading.Kind.ROWS, 9))
    }

    private var drawn = false
    private var on = false
    private var tries = 0

    override fun shown() {
        view.findViewWithTag<View>("sub").setOnClickListener {
            if (Live.state is Live.State.Failed) Live.restart(false)
        }
        on = true
        tries = 0
        if (Prefs.access != Access.NONE) Live.hold("busy")
        main.postDelayed(::count, if (Live.total > 0) 300 else 1500)
    }

    override fun hidden() {
        on = false
        Live.release("busy")
    }

    private fun count() =
        Live.snapshot(false) { all ->
            if (!on) return@snapshot
            // The oldest lines come first: count once the log has caught up with now.
            val now = System.currentTimeMillis()
            if (
                all.subList(maxOf(0, all.size - 2000), all.size).none {
                    it.buffer != Buffers.KERNEL && it.time > now - 5000
                } && (all.isEmpty() || tries++ < 10)
            ) {
                val s = Live.state
                view.setSub(if (s is Live.State.Failed) s.why else str(R.string.busy_counting))
                if (s is Live.State.Failed) body.removeAllViews() else if (body.childCount == 0) loading()
                main.postDelayed(::count, 1000)
                return@snapshot
            }
            work({
                val from = System.currentTimeMillis() - 600_000
                val m = HashMap<Int, App>()
                var n = 0
                var first = Long.MAX_VALUE
                for (l in all) if (l.time >= from && l.buffer != Buffers.KERNEL) {
                    n++
                    first = minOf(first, l.time)
                    m.getOrPut(l.uid) { App(l.uid) }
                        .apply {
                            this.n++
                            if (l.prio >= 6) bad++
                            tags.merge(l.tag, 1, Int::plus)
                        }
                }
                Triple(
                    m.values.sortedByDescending { it.n }.take(20),
                    n,
                    maxOf(1.0, (System.currentTimeMillis() - first) / 60_000.0),
                )
            }) { (l, n, minutes) ->
                draw(l, n, minutes)
            }
        }

    private fun draw(l: List<App>, n: Int, minutes: Double) {
        body.removeAllViews()
        view.setSub(
            if (n == 0) str(R.string.busy_nothing) else many(R.plurals.busy_about, n, num((n / minutes).toInt()))
        )
        if (n == 0) return
        if (!drawn) body.appear()
        drawn = true
        val g = ui.group(body)
        l.forEach { x ->
            val pkg = Names.packages(x.uid).singleOrNull()
            val name = if (pkg != null) Names.label(pkg) else Names.of(x.uid)
            val r =
                ui.row(
                    g,
                    name,
                    many(R.plurals.lines, x.n) + (if (x.bad > 0) " · ${many(R.plurals.errors, x.bad)}" else ""),
                    if (pkg != null) appIcon(a, pkg) else ui.badge(R.drawable.ic_chip),
                    ui.label(percent(maxOf(1, (x.n * 100L / n).toInt())), 14, ui.dim).apply {
                        gravity = Gravity.END
                        layoutParams = ui.lp(38, -2)
                    },
                ) {
                    open(x, pkg, name)
                }
            (r.getChildAt(1) as ViewGroup).addView(
                LinearLayout(a).apply {
                    background = ui.round(ui.field, 2)
                    addView(
                        View(a).apply { background = ui.round(ui.accent, 2) },
                        LinearLayout.LayoutParams(0, -1, x.n.toFloat()),
                    )
                    addView(View(a), LinearLayout.LayoutParams(0, -1, (l[0].n - x.n).toFloat()))
                },
                ui.lp(-1, 4, 0f, 0, 7),
            )
        }
    }

    private fun open(x: App, pkg: String?, name: String) {
        val tags = x.tags.entries.sortedByDescending { it.value }.take(4)
        ui.sheet(name) { p, d ->
            val t = ui.group(p, str(R.string.busy_most))
            tags.forEach { (k, v) ->
                ui.row(t, k.ifEmpty { str(R.string.busy_no_tag) }, null, end = ui.label(num(v), 14, ui.dim))
            }
            val g = ui.group(p)
            fun add(including: Boolean) {
                Filters.put(
                    Filter(
                        System.nanoTime(),
                        if (including) name else str(R.string.hide_what, name),
                        including = including,
                        pkg = pkg ?: "",
                        uid = if (pkg == null) "${x.uid}" else "",
                    )
                )
                d.dismiss()
                a.openLogs()
            }
            ui.row(g, str(R.string.busy_only), null, ui.icon(R.drawable.ic_filter, ui.accent)) { add(true) }
            ui.row(g, str(R.string.busy_hide), null, ui.icon(R.drawable.ic_mute, ui.accent)) { add(false) }
            if (pkg != null) {
                ui.row(g, str(R.string.busy_record), null, ui.icon(R.drawable.ic_record, ui.accent)) {
                    d.dismiss()
                    recordSheet(a, Plan(listOf(pkg)))
                }
                ui.row(g, str(R.string.app_info), null, ui.icon(R.drawable.ic_launch, ui.accent)) {
                    d.dismiss()
                    appInfo(a, pkg)
                }
            }
        }
    }
}
