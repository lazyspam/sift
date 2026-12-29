package com.lazyexec.sift.crash

import android.view.Gravity
import android.view.ViewGroup
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.num
import com.lazyexec.sift.ui.Ui
import com.lazyexec.sift.ui.appIcon

fun crashRow(a: MainActivity, g: ViewGroup, c: Crash) =
    a.ui.row(
        g,
        Names.label(c.pkg),
        "${Clock.near(c.time)}\n${c.line}",
        start = appIcon(a, c.pkg),
    ) { _ ->
        a.push(CrashPage(a, c))
    }

/** One row for everything one app did wrong. */
fun crashGroup(a: MainActivity, g: ViewGroup, l: List<Crash>) {
    val c = l[0]
    if (l.size == 1) crashRow(a, g, c)
    else
        a.ui.row(
            g,
            Names.label(c.pkg),
            "${Clock.near(c.time)}\n${c.line}",
            appIcon(a, c.pkg),
            countBadge(a.ui, l.size),
        ) {
            a.push(AppCrashesPage(a, c.pkg))
        }
}

fun countBadge(ui: Ui, n: Int, text: String = num(n)) =
    ui.label(text, 13, ui.red, true).apply {
        gravity = Gravity.CENTER
        background = ui.round(ui.tint(ui.red, 0x1F), 11)
        minWidth = ui.dp(28)
        setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
        contentDescription = many(R.plurals.crashes, n)
    }

fun crashIcon(t: CrashType) =
    when (t) {
        CrashType.JAVA -> R.drawable.ic_crash
        CrashType.NATIVE -> R.drawable.ic_chip
        CrashType.ANR -> R.drawable.ic_freeze
    }
