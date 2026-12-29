package com.lazyexec.sift.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.str

/** One screen. It is built when first shown and told when it comes and goes. */
abstract class Page(val a: MainActivity) {
    val ui = a.ui
    val view: View by lazy { build() }

    protected abstract fun build(): View

    open fun shown() {}

    open fun hidden() {}

    open fun back() = false

    /** Scrolling page with a big title. */
    protected fun scroll(
        title: String,
        sub: String? = null,
        tab: Boolean = false,
        actions: List<View> = emptyList(),
        fill: (LinearLayout) -> Unit,
    ): View {
        val c = ui.column()
        fill(c)
        // The title and its buttons stay, the rest moves under them.
        return ui.column().apply {
            setBackgroundColor(ui.bg)
            if (title.isNotEmpty()) addView(header(title, sub, tab, actions))
            val s =
                ScrollView(a).apply {
                    isVerticalScrollBarEnabled = false
                    clipToPadding = false
                    addView(c)
                }
            addView(s, LinearLayout.LayoutParams(-1, 0, 1f))
            a.insets(this) { t, b ->
                setPadding(0, t, 0, 0)
                s.setPadding(0, 0, 0, b + ui.dp(if (tab) 96 else 24))
            }
        }
    }

    protected fun header(title: String, sub: String? = null, tab: Boolean = false, actions: List<View> = emptyList()) =
        ui.column().apply {
            // One slim row: back, title, buttons.
            addView(
                ui.line(if (tab) 22 else 8, 6, 8, 2).apply {
                    minimumHeight = ui.dp(54)
                    if (!tab) addView(ui.button(R.drawable.ic_back, str(R.string.back)) { a.pop() })
                    addView(
                        ui.label(title, if (tab) 24 else 19, ui.text, true).apply {
                            tag = "title"
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            setPadding(ui.dp(if (tab) 0 else 4), 0, 0, 0)
                        },
                        ui.lp(0, -2, 1f),
                    )
                    actions.forEach(::addView)
                }
            )
            addView(
                ui.label(sub ?: "", 13, ui.dim).apply {
                    tag = "sub"
                    setPadding(ui.dp(if (tab) 22 else 28), 0, ui.dp(24), ui.dp(6))
                    visibility = if (sub == null) View.GONE else View.VISIBLE
                }
            )
        }
}
