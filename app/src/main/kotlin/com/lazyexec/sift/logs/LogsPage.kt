package com.lazyexec.sift.logs

import android.view.View
import android.widget.LinearLayout
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.ai.AskPage
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Export
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.record.Recorder
import com.lazyexec.sift.record.RecordingPage
import com.lazyexec.sift.record.recordSheet
import com.lazyexec.sift.settings.SetupPage
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.setSub
import com.lazyexec.sift.work

class LogsPage(a: MainActivity) : LinesPage(a, true), Live.Listener {
    private lateinit var title: LinearLayout
    private lateinit var pause: android.widget.ImageView
    private lateinit var stop: android.widget.ImageView
    private lateinit var tune: android.widget.ImageView
    private var paused = false
    private var filters = 0

    override fun startQuery() = Live.query

    override fun open(l: LogLine) =
        lineSheet(a, l, true) {
            Live.snapshot(false) { all ->
                val i = all.indexOf(l)
                if (i < 0) toast("Android has already dropped that part")
                else
                    a.push(
                        RecordingPage(a, "Around ${Clock.time(l.time).take(8)}", null, l) {
                            all.subList(maxOf(0, i - 300), minOf(all.size, i + 300)).toList()
                        }
                    )
            }
        }

    override fun fillHead(h: LinearLayout) {
        stop = ui.button(R.drawable.ic_stop, "Stop recording", ui.red) { toggleRecording() }
        tune = ui.button(R.drawable.ic_tune, "Level, filters and sources") { tools() }
        pause =
            ui.button(R.drawable.ic_pause, "Pause") {
                paused = !paused
                if (!paused) refilter()
                changed()
            }
        title =
            header(
                "Logs",
                "Reading the log…",
                true,
                listOf(stop, searchButton(), tune, pause, ui.button(R.drawable.ic_more, "More") { menu() }),
            )
        h.addView(title)
    }

    private fun tools() {
        ui.sheet("Show") { p, d ->
            val g = ui.group(p)
            val lv = Prefs.minPrio
            ui.row(g, "Level", null, end = ui.go(if (lv <= 2) "All" else "${Levels.NAMES[lv - 2]} and up")) {
                d.dismiss()
                ui.pick("Show from", Levels.NAMES, lv - 2) {
                    Prefs.minPrio = it + 2
                    refilter()
                    changed()
                }
            }
            ui.row(g, "Filters", null, end = ui.go(if (filters == 0) "None" else "$filters on")) {
                d.dismiss()
                a.push(FiltersPage(a))
            }
            ui.row(g, "Sources", null, end = ui.go(Prefs.buffers.sorted().joinToString { Buffers.name(it) })) {
                d.dismiss()
                sources(a) { changed() }
            }
        }
    }

    override fun shown() {
        view
        list.look()
        Live.listener = this
        filters = Filters.all().count { it.enabled && !it.isEmpty }
        if (!paused) refilter()
        if (Prefs.access != Access.NONE) Live.hold("screen")
        changed()
    }

    override fun hidden() {
        Live.listener = null
        Live.release("screen")
    }

    private fun refilter() = Live.filter(Filters.all(), list.query, Prefs.minPrio)

    override fun search(q: String) {
        paused = false
        refilter()
        changed()
    }

    override fun reset(lines: List<LogLine>) {
        if (!paused) {
            list.set(lines)
            changed()
        }
    }

    override fun append(lines: List<LogLine>) {
        if (!paused) list.append(lines, Prefs.keep)
        changed()
    }

    override fun changed() {
        val s = Live.state
        val sub =
            when {
                Prefs.access == Access.NONE -> "Not set up yet"
                paused -> "Paused · ${"%,d".format(list.all.size)} lines"
                s is Live.State.Failed -> s.why
                s === Live.State.Connecting || Live.total == 0 -> "Reading the log…"
                else ->
                    "%,d lines".format(list.all.size) +
                        (if (list.all.size < Live.total) " of %,d".format(Live.total) else "") +
                        (if (Live.dropped > 0) " · %,d skipped".format(Live.dropped) else "") +
                        (if (Live.kernelDenied) " · kernel needs root" else "")
            }
        title.setSub(sub)
        pause.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
        pause.contentDescription = if (paused) "Resume" else "Pause"
        stop.visibility = if (Recorder.file != null) View.VISIBLE else View.GONE
        tune.imageTintList =
            android.content.res.ColorStateList.valueOf(if (Prefs.minPrio > 2 || filters > 0) ui.accent else ui.text)
        val soon = Prefs.access != Access.NONE && s !is Live.State.Failed && Live.total == 0
        waiting(list.lines.isEmpty() && soon)
        empty.visibility = if (list.lines.isEmpty() && !soon) View.VISIBLE else View.GONE
        empty.text =
            when {
                Prefs.access == Access.NONE -> "Choose how Sift reads logs.\nTap here to set it up."
                s is Live.State.Failed -> s.why
                else -> "Nothing matches.\nLoosen the search, level or filters."
            }
        if (Prefs.access == Access.NONE) empty.setOnClickListener { a.push(SetupPage(a)) }
        else if (s is Live.State.Failed) {
            empty.setOnClickListener { Live.restart(false) }
            title.setOnClickListener { Live.restart(false) }
        } else {
            title.setOnClickListener(null)
            title.isClickable = false
            empty.setOnClickListener(null)
            empty.isClickable = false
        }
    }

    private fun toggleRecording() {
        if (Prefs.access == Access.NONE) {
            a.push(SetupPage(a))
            return
        }
        if (Recorder.file == null) recordSheet(a)
        else {
            Recorder.stop()
            toast("Saved to recordings")
        }
        changed()
    }

    private fun menu() =
        ui.pick(
            "Logs",
            listOf(
                "Explain with AI",
                if (Recorder.file == null) "Start recording" else "Stop recording",
                "Save these lines",
                "Share these lines",
                "Recordings",
                "Go to oldest",
                "Clear the list",
                "Restart",
            ),
        ) {
            when (it) {
                0 -> a.push(AskPage(a))
                1 -> toggleRecording()
                2 -> {
                    val l = ArrayList(list.all)
                    work({ Recorder.save(l) }) { toast("Saved to recordings") }
                }
                3 -> {
                    val l = ArrayList(list.all)
                    work({ Recorder.save(l) }) { f -> Export.shareZip(a, f) }
                }
                4 -> {
                    a.open(2)
                }
                5 -> list.toStart()
                6 -> Live.clear()
                7 -> Live.restart(true)
            }
        }

    companion object {
        fun sources(a: MainActivity, done: () -> Unit) {
            val on = Prefs.buffers.toMutableSet()
            a.ui
                .sheet("Sources") { p, _ ->
                    val g = a.ui.group(p)
                    Buffers.ALL.forEach { b ->
                        a.ui.toggle(g, Buffers.name(b), Buffers.about(b), b in on) { if (it) on += b else on -= b }
                    }
                }
                .setOnDismissListener {
                    if (on != Prefs.buffers) {
                        if (on.isEmpty()) toast("Keep at least one source")
                        else {
                            Prefs.buffers = on
                            Live.restart(true)
                        }
                    }
                    done()
                }
        }
    }
}
