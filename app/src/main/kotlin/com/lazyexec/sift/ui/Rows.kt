package com.lazyexec.sift.ui

import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Names

fun appIcon(a: MainActivity, pkg: String) =
    ImageView(a).apply {
        layoutParams = a.ui.lp(38, 38)
        Names.icon(pkg)?.let(::setImageDrawable)
            ?: run {
                setImageResource(R.drawable.ic_crash)
                setColorFilter(a.ui.dim)
            }
    }

/** A small button with its name below, sharing the row with the others. */
fun tile(ui: Ui, row: LinearLayout, res: Int, name: String, on: Boolean = false, f: () -> Unit) =
    row.addView(
        ui.column(4, 11, 4, 10).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = ui.ripple(ui.round(if (on) ui.accent else ui.card, 16), 16)
            isSelected = on
            dip()
            addView(ui.icon(res, if (on) ui.onAccent else ui.text, 22))
            addView(
                ui.label(name, 12, if (on) ui.onAccent else ui.dim).apply {
                    isSingleLine = true
                    setPadding(0, ui.dp(5), 0, 0)
                },
                ui.lp(-2, -2),
            )
            setOnClickListener { f() }
        },
        ui.lp(0, -2, 1f, if (row.childCount == 0) 0 else 8),
    )
