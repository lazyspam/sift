package com.lazyexec.sift.crash

import android.view.View
import android.widget.LinearLayout
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.str
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.onText

class CrashesPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    private var query = ""
    private var sort = 0
    private val field by lazy {
        ui.input(str(R.string.crashes_search)).apply {
            isSingleLine = true
            visibility = View.GONE
            onText { q ->
                query = q.trim()
                if (::body.isInitialized) fill()
            }
        }
    }

    override fun build() =
        scroll(
            str(R.string.tab_crashes),
            null,
            true,
            listOf(
                ui.button(R.drawable.ic_search, str(R.string.search)) { a.toggleSearch(field) { query = "" } },
                ui.button(R.drawable.ic_sort, str(R.string.sort)) {
                    ui.pick(
                        str(R.string.sort_by),
                        listOf(str(R.string.sort_newest), str(R.string.sort_most), str(R.string.sort_name)),
                        sort,
                    ) {
                        sort = it
                        fill()
                    }
                },
                ui.button(R.drawable.ic_trash, str(R.string.crashes_clear)) {
                    if (Crashes.all().isNotEmpty())
                        ui.confirm(
                            str(R.string.crashes_clear_ask),
                            str(R.string.crashes_delete_about),
                            str(R.string.clear),
                        ) {
                            Crashes.remove(Crashes.all().map { it.id }.toSet())
                        }
                },
            ),
        ) {
            it.addView(field, ui.lp(-1, -2, 0f, 14, 2, 14, 0))
            body = ui.column()
            it.addView(body)
        }

    override fun shown() {
        view
        Crashes.onChange = ::fill
        fill()
    }

    override fun hidden() {
        Crashes.onChange = null
    }

    private fun fill() {
        body.removeAllViews()
        var groups =
            Crashes.all()
                .filter {
                    query.isEmpty() ||
                        it.pkg.contains(query, true) ||
                        it.title.contains(query, true) ||
                        Names.label(it.pkg).contains(query, true)
                }
                .groupBy { it.pkg }
                .values
                .toList()
        groups =
            when (sort) {
                1 -> groups.sortedByDescending { it.size }
                2 -> groups.sortedBy { Names.label(it[0].pkg).lowercase() }
                else -> groups
            }
        if (groups.isEmpty()) {
            body.addView(
                ui.nothing(
                    if (query.isEmpty()) R.drawable.ic_crash else R.drawable.ic_search,
                    if (query.isNotEmpty()) str(R.string.nothing_matches)
                    else if (Prefs.watch) str(R.string.crashes_none) else str(R.string.crashes_watch_off),
                )
            )
            return
        }
        val g = ui.group(body)
        groups.take(200).forEach { crashGroup(a, g, it) }
    }
}
