package com.lazyexec.sift.ui

import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lazyexec.sift.MainActivity

class TextPage(a: MainActivity, private val title: String, private val sub: String, private val text: String) :
    Page(a) {
    override fun build(): View {
        val lines = text.lines()
        val col = ui.column()
        col.setBackgroundColor(ui.bg)
        col.addView(header(title, sub))
        col.addView(
            RecyclerView(a).apply {
                layoutManager = LinearLayoutManager(a)
                clipToPadding = false
                a.insets(this) { _, b -> setPadding(0, ui.dp(8), 0, b + ui.dp(12)) }
                adapter =
                    object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                        override fun getItemCount() = lines.size

                        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
                            object :
                                RecyclerView.ViewHolder(
                                    ui.label("", 12).apply {
                                        typeface = Typeface.MONOSPACE
                                        setPadding(ui.dp(18), ui.dp(3), ui.dp(18), ui.dp(3))
                                        layoutParams = RecyclerView.LayoutParams(-1, -2)
                                    }
                                ) {}

                        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                            (h.itemView as TextView).text = lines[i]
                        }
                    }
            },
            LinearLayout.LayoutParams(-1, 0, 1f),
        )
        a.insets(col) { t, _ -> col.setPadding(0, t, 0, 0) }
        return col
    }
}
