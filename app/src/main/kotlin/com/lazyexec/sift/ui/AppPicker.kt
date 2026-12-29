package com.lazyexec.sift.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lazyexec.sift.BuildConfig
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.str
import com.lazyexec.sift.toast
import com.lazyexec.sift.work

fun pickApp(a: MainActivity, none: String?, done: (String) -> Unit) = a.withApps { showApps(a, none, done) }

private class AppItem(val pkg: String, val name: String, val info: android.content.pm.ApplicationInfo)

private fun showApps(a: MainActivity, none: String?, done: (String) -> Unit) {
    val ui = a.ui
    val pm = a.packageManager
    ui.sheet(str(R.string.picker_title)) { p, d ->
        var apps = emptyList<AppItem>()
        val shown = ArrayList<AppItem>()
        var query = ""
        val icons = HashMap<String, android.graphics.drawable.Drawable>()
        val ad =
            object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = shown.size

                override fun onCreateViewHolder(v: ViewGroup, t: Int): RecyclerView.ViewHolder {
                    val box = FrameLayout(a).apply { layoutParams = RecyclerView.LayoutParams(-1, -2) }
                    ui.row(
                            box,
                            "",
                            " ",
                            android.widget.ImageView(a).apply {
                                tag = "icon"
                                layoutParams = ui.lp(38, 38)
                            },
                        ) {}
                        .layoutParams = FrameLayout.LayoutParams(-1, -2)
                    return object : RecyclerView.ViewHolder(box) {}
                }

                override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                    val x = shown[i]
                    val r = (h.itemView as ViewGroup).getChildAt(0)
                    r.findViewWithTag<TextView>("title").text = x.name
                    r.setSub(x.pkg)
                    r.setOnClickListener {
                        d.dismiss()
                        done(x.pkg)
                    }
                    val icon = r.findViewWithTag<android.widget.ImageView>("icon")
                    icon.setImageDrawable(icons[x.pkg])
                    icon.contentDescription = null
                    h.itemView.tag = x.pkg
                    // Icons take a while to read: not while a finger is scrolling.
                    if (x.pkg !in icons)
                        work({ x.info.loadIcon(pm) }) {
                            icons[x.pkg] = it
                            if (h.itemView.tag == x.pkg) icon.setImageDrawable(it)
                        }
                }
            }
        fun fill() {
            shown.clear()
            apps.filterTo(shown) { it.pkg.contains(query, true) || it.name.contains(query, true) }
            ad.notifyDataSetChanged()
        }
        p.addView(
            ui.input(str(R.string.picker_search)).apply {
                isSingleLine = true
                onText {
                    query = it.trim()
                    fill()
                }
            },
            ui.lp(-1, -2, 0f, 14, 8, 14, 6),
        )
        val top = ui.column()
        p.addView(top)
        if (none != null)
            ui.row(top, none) {
                d.dismiss()
                done("")
            }
        val list =
            RecyclerView(a).apply {
                layoutManager = LinearLayoutManager(a)
                adapter = ad
            }
        val wait = Loading(ui, Loading.Kind.ROWS, 9)
        p.addView(
            FrameLayout(a).apply {
                addView(list, FrameLayout.LayoutParams(-1, -1))
                addView(wait, FrameLayout.LayoutParams(-1, -1))
            },
            LinearLayout.LayoutParams(-1, (a.resources.displayMetrics.heightPixels * .55).toInt()),
        )
        work({
            // Apps you can open come first, parts of the system after them.
            val open =
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).mapTo(
                    HashSet()
                ) {
                    it.activityInfo.packageName
                }
            pm.getInstalledApplications(0)
                .map { AppItem(it.packageName, pm.getApplicationLabel(it).toString(), it) }
                .sortedWith(compareBy({ it.pkg !in open }, { it.name.lowercase() }))
        }) {
            apps = it
            wait.visibility = View.GONE
            fill()
            list.appear()
            if (apps.size < 5)
                ui.row(
                    top,
                    str(R.string.picker_few),
                    str(R.string.picker_few_about),
                    ui.icon(R.drawable.ic_app, ui.accent),
                    ui.go(),
                ) {
                    d.dismiss()
                    appInfo(a, BuildConfig.APPLICATION_ID)
                }
        }
    }
}

fun appInfo(a: MainActivity, pkg: String) = runCatching {
    a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
}
    .onFailure { toast(str(R.string.not_installed)) }
