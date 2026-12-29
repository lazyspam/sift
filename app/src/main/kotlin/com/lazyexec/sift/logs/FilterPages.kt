package com.lazyexec.sift.logs

import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.str
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.Toggle
import com.lazyexec.sift.ui.onText
import com.lazyexec.sift.ui.pickApp
import com.lazyexec.sift.ui.setSub
import com.lazyexec.sift.work

class FiltersPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout

    override fun build() =
        scroll(
            str(R.string.filters),
            str(R.string.filters_about),
            actions =
                listOf(
                    ui.button(R.drawable.ic_plus, str(R.string.filter_new)) {
                        a.push(FilterPage(a, Filter(System.nanoTime())))
                    },
                    ui.button(R.drawable.ic_more, str(R.string.more)) { menu() },
                ),
        ) {
            body = ui.column()
            it.addView(body)
        }

    override fun shown() = fill()

    private fun fill() {
        view
        body.removeAllViews()
        val all = Filters.all()
        if (all.isEmpty()) {
            body.addView(
                ui.nothing(
                    R.drawable.ic_filter,
                    str(R.string.filters_none),
                )
            )
            return
        }
        for ((show, title) in listOf(true to str(R.string.show), false to str(R.string.hide))) {
            val part = all.filter { it.including == show }.ifEmpty { null } ?: continue
            val g = ui.group(body, title)
            part.forEach { f ->
                val t =
                    Toggle(ui, f.enabled).apply {
                        layoutParams = ui.lp(48, 28)
                        isClickable = true
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                        contentDescription = str(R.string.filter_switch)
                    }
                t.setOnClickListener {
                    t.flip()
                    Filters.put(f.copy(enabled = t.on))
                }
                ui.row(g, f.name.ifEmpty { str(R.string.filter_untitled) }, f.summary(), end = t) {
                    a.push(FilterPage(a, Filters.all().first { it.id == f.id }))
                }
            }
        }
    }

    private fun menu() =
        ui.pick(
            str(R.string.filters),
            listOf(str(R.string.filters_import), str(R.string.filters_export), str(R.string.filters_delete_all)),
        ) {
            when (it) {
                0 ->
                    a.choose { u ->
                        work({
                            Filters.parse(a.contentResolver.openInputStream(u)!!.use { s -> s.reader().readText() })
                        }) { l ->
                            Filters.save(Filters.all() + l.mapIndexed { i, f -> f.copy(id = System.nanoTime() + i) })
                            fill()
                            toast(many(R.plurals.filters_added, l.size))
                        }
                    }
                1 ->
                    a.create("sift-filters.json", "application/json") { u ->
                        work({
                            a.contentResolver.openOutputStream(u)!!.use { o ->
                                o.write(Filters.json(Filters.all()).toByteArray())
                            }
                        }) {
                            toast(str(R.string.saved))
                        }
                    }
                2 ->
                    ui.confirm(str(R.string.filters_delete_ask), str(R.string.delete_final_all), str(R.string.delete)) {
                        Filters.save(emptyList())
                        fill()
                    }
            }
        }
}

class FilterPage(a: MainActivity, private val start: Filter) : Page(a) {
    private var f = start

    override fun build(): View {
        val known = Filters.all().any { it.id == start.id }
        val actions = ArrayList<View>()
        if (known)
            actions +=
                ui.button(R.drawable.ic_trash, str(R.string.delete)) {
                    ui.confirm(str(R.string.filter_delete_ask), str(R.string.delete_final), str(R.string.delete)) {
                        Filters.remove(f.id)
                        f = start
                        a.pop()
                    }
                }
        return scroll(
            if (known) str(R.string.filter_edit) else str(R.string.filter_new),
            str(R.string.filter_about),
            actions = actions,
        ) { c ->
            fun field(label: String, value: String, number: Boolean = false, set: (String) -> Unit) {
                c.addView(ui.label(label, 13, ui.dim).apply { setPadding(ui.dp(28), ui.dp(14), ui.dp(28), ui.dp(6)) })
                c.addView(
                    ui.input(
                            str(R.string.filter_any),
                            value,
                            if (number) android.text.InputType.TYPE_CLASS_NUMBER
                            else android.text.InputType.TYPE_CLASS_TEXT,
                        )
                        .apply {
                            isSingleLine = true
                            onText { set(it.trim()) }
                        },
                    ui.lp(-1, -2, 0f, 14, 0, 14),
                )
            }
            field(str(R.string.name), f.name) { f = f.copy(name = it) }
            val mode = ui.column(14, 14, 14, 0)
            c.addView(mode)
            fun modes() {
                mode.removeAllViews()
                mode.addView(
                    ui.line().apply {
                        addView(
                            ui.chip(str(R.string.filter_show_matching), f.including) {
                                f = f.copy(including = true)
                                modes()
                            }
                        )
                        addView(
                            ui.chip(str(R.string.filter_hide_matching), !f.including) {
                                f = f.copy(including = false)
                                modes()
                            }
                        )
                    }
                )
            }
            modes()
            c.addView(
                ui.label(str(R.string.filter_levels), 13, ui.dim).apply {
                    setPadding(ui.dp(28), ui.dp(16), ui.dp(28), ui.dp(6))
                }
            )
            val lv = FrameLayout(a)
            c.addView(lv)
            fun levels() {
                lv.removeAllViews()
                lv.addView(
                    ui.chips(
                        *Levels.names()
                            .mapIndexed { i, n ->
                                val p = i + 2
                                ui.chip(n, p in f.levels, ui.level(p)) {
                                    f = f.copy(levels = if (p in f.levels) f.levels - p else f.levels + p)
                                    levels()
                                }
                            }
                            .toTypedArray()
                    )
                )
            }
            levels()
            val g = ui.group(c, str(R.string.filter_app))
            lateinit var app: View
            app =
                ui.row(
                    g,
                    if (f.pkg.isEmpty()) str(R.string.filter_any_app) else Names.label(f.pkg),
                    f.pkg,
                    end = ui.go(),
                ) {
                    pickApp(a, str(R.string.filter_any_app)) { p ->
                        f = f.copy(pkg = p)
                        app.findViewWithTag<TextView>("title").text =
                            if (p.isEmpty()) str(R.string.filter_any_app) else Names.label(p)
                        app.setSub(p)
                    }
                }
            field(str(R.string.line_tag), f.tag) { f = f.copy(tag = it) }
            field(str(R.string.filter_message), f.content) { f = f.copy(content = it) }
            field(str(R.string.filter_field_uid), f.uid, true) { f = f.copy(uid = it) }
            field(str(R.string.filter_field_pid), f.pid, true) { f = f.copy(pid = it) }
            field(str(R.string.filter_field_tid), f.tid, true) { f = f.copy(tid = it) }
            val o = ui.group(c)
            ui.toggle(o, str(R.string.filter_regex), str(R.string.filter_regex_about), f.regex) {
                f = f.copy(regex = it)
            }
            ui.toggle(o, str(R.string.filter_case), null, f.caseSensitive) { f = f.copy(caseSensitive = it) }
            c.addView(ui.pill(str(R.string.filter_save)) { save() }, ui.lp(-1, 50, 0f, 14, 18, 14, 0))
        }
    }

    private fun save() {
        if (f.isEmpty) {
            toast(str(R.string.filter_fill))
            return
        }
        if (f.regex)
            for (r in listOf(f.tag, f.content)) runCatching { java.util.regex.Pattern.compile(r) }
                .onFailure {
                    toast(str(R.string.filter_regex_bad, it.message.orEmpty().lines().first()))
                    return
                }
        Filters.put(f)
        a.pop()
    }

    override fun back(): Boolean {
        if (f == start) return false
        ui.confirm(str(R.string.filter_leave), str(R.string.filter_leave_about), str(R.string.filter_leave_yes)) {
            a.pop()
        }
        return true
    }
}
