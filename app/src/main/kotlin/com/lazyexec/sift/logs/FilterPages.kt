package com.lazyexec.sift.logs

import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.Names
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
            "Filters",
            "Lines must match one “show” filter, and no “hide” filter.",
            actions =
                listOf(
                    ui.button(R.drawable.ic_plus, "New filter") { a.push(FilterPage(a, Filter(System.nanoTime()))) },
                    ui.button(R.drawable.ic_more, "More") { menu() },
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
                    "No filters yet.\nTap + to make one, or tap a log line and choose Filter.",
                )
            )
            return
        }
        for ((show, title) in listOf(true to "Show", false to "Hide")) {
            val part = all.filter { it.including == show }.ifEmpty { null } ?: continue
            val g = ui.group(body, title)
            part.forEach { f ->
                val t =
                    Toggle(ui, f.enabled).apply {
                        layoutParams = ui.lp(48, 28)
                        isClickable = true
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                        contentDescription = "On or off"
                    }
                t.setOnClickListener {
                    t.flip()
                    Filters.put(f.copy(enabled = t.on))
                }
                ui.row(g, f.name.ifEmpty { "Untitled" }, f.summary(), end = t) {
                    a.push(FilterPage(a, Filters.all().first { it.id == f.id }))
                }
            }
        }
    }

    private fun menu() =
        ui.pick("Filters", listOf("Import from a file", "Export to a file", "Delete all")) {
            when (it) {
                0 ->
                    a.choose { u ->
                        work({
                            Filters.parse(a.contentResolver.openInputStream(u)!!.use { s -> s.reader().readText() })
                        }) { l ->
                            Filters.save(Filters.all() + l.mapIndexed { i, f -> f.copy(id = System.nanoTime() + i) })
                            fill()
                            toast("${l.size} added")
                        }
                    }
                1 ->
                    a.create("sift-filters.json", "application/json") { u ->
                        work({
                            a.contentResolver.openOutputStream(u)!!.use { o ->
                                o.write(Filters.json(Filters.all()).toByteArray())
                            }
                        }) {
                            toast("Saved")
                        }
                    }
                2 ->
                    ui.confirm("Delete all filters?", "They can not be brought back.", "Delete") {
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
                ui.button(R.drawable.ic_trash, "Delete") {
                    ui.confirm("Delete this filter?", "It can not be brought back.", "Delete") {
                        Filters.remove(f.id)
                        f = start
                        a.pop()
                    }
                }
        return scroll(
            if (known) "Edit filter" else "New filter",
            "Leave a field empty to ignore it.",
            actions = actions,
        ) { c ->
            fun field(label: String, value: String, number: Boolean = false, set: (String) -> Unit) {
                c.addView(ui.label(label, 13, ui.dim).apply { setPadding(ui.dp(28), ui.dp(14), ui.dp(28), ui.dp(6)) })
                c.addView(
                    ui.input(
                            "Any",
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
            field("Name", f.name) { f = f.copy(name = it) }
            val mode = ui.column(14, 14, 14, 0)
            c.addView(mode)
            fun modes() {
                mode.removeAllViews()
                mode.addView(
                    ui.line().apply {
                        addView(
                            ui.chip("Show matching", f.including) {
                                f = f.copy(including = true)
                                modes()
                            }
                        )
                        addView(
                            ui.chip("Hide matching", !f.including) {
                                f = f.copy(including = false)
                                modes()
                            }
                        )
                    }
                )
            }
            modes()
            c.addView(ui.label("Levels", 13, ui.dim).apply { setPadding(ui.dp(28), ui.dp(16), ui.dp(28), ui.dp(6)) })
            val lv = FrameLayout(a)
            c.addView(lv)
            fun levels() {
                lv.removeAllViews()
                lv.addView(
                    ui.chips(
                        *Levels.NAMES.mapIndexed { i, n ->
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
            val g = ui.group(c, "App")
            lateinit var app: View
            app =
                ui.row(g, if (f.pkg.isEmpty()) "Any app" else Names.label(f.pkg), f.pkg, end = ui.go()) {
                    pickApp(a, "Any app") { p ->
                        f = f.copy(pkg = p)
                        app.findViewWithTag<TextView>("title").text = if (p.isEmpty()) "Any app" else Names.label(p)
                        app.setSub(p)
                    }
                }
            field("Tag", f.tag) { f = f.copy(tag = it) }
            field("Message contains", f.content) { f = f.copy(content = it) }
            field("UID", f.uid, true) { f = f.copy(uid = it) }
            field("Process ID", f.pid, true) { f = f.copy(pid = it) }
            field("Thread ID", f.tid, true) { f = f.copy(tid = it) }
            val o = ui.group(c)
            ui.toggle(o, "Regular expressions", "For tag and message", f.regex) { f = f.copy(regex = it) }
            ui.toggle(o, "Match upper and lower case", null, f.caseSensitive) { f = f.copy(caseSensitive = it) }
            c.addView(ui.pill("Save filter") { save() }, ui.lp(-1, 50, 0f, 14, 18, 14, 0))
        }
    }

    private fun save() {
        if (f.isEmpty) {
            toast("Fill in at least one field")
            return
        }
        if (f.regex)
            for (r in listOf(f.tag, f.content)) runCatching { java.util.regex.Pattern.compile(r) }
                .onFailure {
                    toast("Regular expression: ${it.message?.lines()?.first()}")
                    return
                }
        Filters.put(f)
        a.pop()
    }

    override fun back(): Boolean {
        if (f == start) return false
        ui.confirm("Leave without saving?", "Your changes to this filter will be lost.", "Leave") { a.pop() }
        return true
    }
}
