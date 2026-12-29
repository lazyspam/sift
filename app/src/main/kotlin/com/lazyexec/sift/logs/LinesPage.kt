package com.lazyexec.sift.logs

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.ai.AiPage
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Export
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.export
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.str
import com.lazyexec.sift.main
import com.lazyexec.sift.record.Recorder
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.Loading
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.appear
import com.lazyexec.sift.ui.onText
import com.lazyexec.sift.work

/** What both log screens have in common: search, list, selection bar, jump button. */
abstract class LinesPage(a: MainActivity, private val tab: Boolean) : Page(a) {
    protected lateinit var list: LineList
    protected lateinit var head: LinearLayout
    protected lateinit var empty: TextView
    /** Stands in for the list until there is something to show. */
    protected lateinit var wait: Loading
    private lateinit var picked: LinearLayout
    private lateinit var count: TextView
    private lateinit var jump: View

    /** Adds the title row. */
    protected abstract fun fillHead(h: LinearLayout)

    protected lateinit var field: android.widget.EditText

    protected abstract fun search(q: String)

    protected abstract fun open(l: LogLine)

    override fun build(): View {
        list = LineList(ui, ::open) { selection() }
        head = ui.column()
        fillHead(head)
        val s =
            ui.input(str(R.string.search_lines)).apply {
                isSingleLine = true
                setText(startQuery())
                visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            }
        field = s
        val later = Runnable {
            val q = s.text.toString().trim()
            list.query = q
            search(q)
        }
        s.onText {
            main.removeCallbacks(later)
            main.postDelayed(later, 220)
        }
        head.addView(s, ui.lp(-1, -2, 0f, 14, 0, 14, 6))
        count = ui.label("", 16, ui.text, true)
        picked =
            ui.line(8, 4, 8, 4).apply {
                visibility = View.GONE
                setBackgroundColor(ui.bg)
                addView(ui.button(R.drawable.ic_close, str(R.string.clear_selection)) { list.clearSelection() })
                addView(count, ui.lp(0, -2, 1f, 6))
                addView(
                    ui.button(R.drawable.ic_ai, str(R.string.explain_ai), ui.accent) {
                        val l = sorted()
                        list.clearSelection()
                        a.push(AiPage(a, l, about = many(R.plurals.chosen_lines, l.size)))
                    }
                )
                addView(
                    ui.button(R.drawable.ic_copy, str(R.string.copy)) {
                        ui.copy(sorted().joinToString("\n") { it.export() })
                        list.clearSelection()
                    }
                )
                addView(ui.button(R.drawable.ic_more, str(R.string.more)) { more() })
            }
        empty = ui.nothing(R.drawable.ic_search, "").apply { visibility = View.GONE }
        wait = Loading(ui, Loading.Kind.LINES, 20)
        jump =
            ui.button(R.drawable.ic_down, str(R.string.newest), ui.accent, true) { list.toEnd() }
                .apply { visibility = View.GONE }
        list.scrolled = { jump.visibility = if (list.atEnd) View.GONE else View.VISIBLE }
        val body =
            FrameLayout(a).apply {
                addView(list.view, FrameLayout.LayoutParams(-1, -1))
                addView(wait, FrameLayout.LayoutParams(-1, -1))
                addView(empty, FrameLayout.LayoutParams(-1, -2))
                addView(jump, FrameLayout.LayoutParams(ui.dp(46), ui.dp(46), Gravity.BOTTOM or Gravity.END))
            }
        return ui.column().apply {
            setBackgroundColor(ui.bg)
            addView(picked, LinearLayout.LayoutParams(-1, -2))
            addView(head, LinearLayout.LayoutParams(-1, -2))
            addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
            a.insets(this) { t, b ->
                setPadding(0, t, 0, 0)
                list.view.setPadding(0, 0, 0, b + ui.dp(if (tab) 84 else 16))
                (jump.layoutParams as FrameLayout.LayoutParams).setMargins(
                    0,
                    0,
                    ui.dp(18),
                    b + ui.dp(if (tab) 88 else 20),
                )
                jump.requestLayout()
            }
        }
    }

    protected fun waiting(on: Boolean) {
        if (on == (wait.visibility == View.VISIBLE)) return
        wait.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) list.view.appear()
    }

    protected open fun startQuery() = ""

    protected fun searchButton() = ui.button(R.drawable.ic_search, str(R.string.search)) { a.toggleSearch(field) }

    private fun sorted() = list.selected.sortedBy { it.id }

    private fun selection() {
        if (!::picked.isInitialized) return
        val n = list.selected.size
        picked.visibility = if (n > 0) View.VISIBLE else View.GONE
        head.visibility = if (n > 0) View.GONE else View.VISIBLE
        count.text = many(R.plurals.selected, n)
    }

    override fun back(): Boolean =
        if (::list.isInitialized && list.selected.isNotEmpty()) {
            list.clearSelection()
            true
        } else if (::field.isInitialized && field.visibility == View.VISIBLE) {
            a.toggleSearch(field)
            true
        } else false

    private fun more() {
        val one = list.selected.singleOrNull()
        val items =
            arrayListOf<Pair<String, () -> Unit>>(
                str(R.string.select_all) to { list.selectAll() },
                str(R.string.save_to_recordings) to
                    {
                        val l = sorted()
                        list.clearSelection()
                        work({ Recorder.save(l) }) { toast(str(R.string.saved_to_recordings)) }
                    },
                str(R.string.share_text) to
                    {
                        val l = sorted()
                        list.clearSelection()
                        Export.shareText(
                            a,
                            "sift-${Clock.file(System.currentTimeMillis())}.txt",
                            l.joinToString("\n") { it.export() },
                        )
                    },
            )
        if (one != null) {
            items += str(R.string.only_tag) to { filter(Filter(System.nanoTime(), one.tag, tag = one.tag)) }
            items +=
                str(R.string.hide_tag) to
                    {
                        filter(
                            Filter(
                                System.nanoTime(),
                                str(R.string.hide_what, one.tag),
                                including = false,
                                tag = one.tag,
                            )
                        )
                    }
            Names.packages(one.uid).firstOrNull()?.let { p ->
                items +=
                    str(R.string.only_what, Names.label(p)) to
                        {
                            filter(Filter(System.nanoTime(), Names.label(p), pkg = p))
                        }
            }
        }
        ui.pick(many(R.plurals.selected, list.selected.size), items.map { it.first }) { items[it].second() }
    }

    private fun filter(f: Filter) {
        list.clearSelection()
        a.push(FilterPage(a, f))
    }
}
