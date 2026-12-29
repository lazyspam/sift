package com.lazyexec.sift.logs

import android.view.View
import android.widget.LinearLayout
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.ai.AskPage
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Export
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.str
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
                if (i < 0) toast(str(R.string.logs_dropped_part))
                else
                    a.push(
                        RecordingPage(a, str(R.string.logs_around, Clock.time(l.time).take(8)), null, l) {
                            all.subList(maxOf(0, i - 300), minOf(all.size, i + 300)).toList()
                        }
                    )
            }
        }

    override fun fillHead(h: LinearLayout) {
        stop = ui.button(R.drawable.ic_stop, str(R.string.stop_recording), ui.red) { toggleRecording() }
        tune = ui.button(R.drawable.ic_tune, str(R.string.logs_tune)) { tools() }
        pause =
            ui.button(R.drawable.ic_pause, str(R.string.pause)) {
                paused = !paused
                if (!paused) refilter()
                changed()
            }
        title =
            header(
                str(R.string.tab_logs),
                str(R.string.reading_log),
                true,
                listOf(stop, searchButton(), tune, pause, ui.button(R.drawable.ic_more, str(R.string.more)) { menu() }),
            )
        h.addView(title)
    }

    private fun tools() {
        ui.sheet(str(R.string.show)) { p, d ->
            val g = ui.group(p)
            val lv = Prefs.minPrio
            ui.row(g, str(R.string.level), null, end = ui.go(Levels.up(lv))) {
                d.dismiss()
                ui.pick(str(R.string.show_from), Levels.names(), lv - 2) {
                    Prefs.minPrio = it + 2
                    refilter()
                    changed()
                }
            }
            ui.row(
                g,
                str(R.string.filters),
                null,
                end = ui.go(if (filters == 0) str(R.string.none) else str(R.string.logs_filters_on, num(filters))),
            ) {
                d.dismiss()
                a.push(FiltersPage(a))
            }
            ui.row(
                g,
                str(R.string.sources),
                null,
                end = ui.go(Prefs.buffers.sorted().joinToString { Buffers.name(it) }),
            ) {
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
                Prefs.access == Access.NONE -> str(R.string.logs_not_set_up)
                paused -> many(R.plurals.logs_paused, list.all.size)
                s is Live.State.Failed -> s.why
                s === Live.State.Connecting || Live.total == 0 -> str(R.string.reading_log)
                else ->
                    listOfNotNull(
                            if (list.all.size < Live.total) many(R.plurals.lines_of, Live.total, num(list.all.size))
                            else many(R.plurals.lines, list.all.size),
                            if (Live.dropped > 0) many(R.plurals.logs_skipped, Live.dropped.toInt()) else null,
                            if (Live.kernelDenied) str(R.string.logs_kernel_root) else null,
                        )
                        .joinToString(" · ")
            }
        title.setSub(sub)
        pause.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
        pause.contentDescription = if (paused) str(R.string.resume) else str(R.string.pause)
        stop.visibility = if (Recorder.file != null) View.VISIBLE else View.GONE
        tune.imageTintList =
            android.content.res.ColorStateList.valueOf(if (Prefs.minPrio > 2 || filters > 0) ui.accent else ui.text)
        val soon = Prefs.access != Access.NONE && s !is Live.State.Failed && Live.total == 0
        waiting(list.lines.isEmpty() && soon)
        empty.visibility = if (list.lines.isEmpty() && !soon) View.VISIBLE else View.GONE
        empty.text =
            when {
                Prefs.access == Access.NONE -> str(R.string.logs_choose)
                s is Live.State.Failed -> s.why
                else -> str(R.string.logs_nothing_matches)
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
            toast(str(R.string.saved_to_recordings))
        }
        changed()
    }

    private fun menu() =
        ui.pick(
            str(R.string.tab_logs),
            listOf(
                str(R.string.explain_ai),
                if (Recorder.file == null) str(R.string.start_recording) else str(R.string.stop_recording),
                str(R.string.logs_save),
                str(R.string.logs_share),
                str(R.string.recordings),
                str(R.string.logs_oldest),
                str(R.string.logs_clear),
                str(R.string.logs_restart),
            ),
        ) {
            when (it) {
                0 -> a.push(AskPage(a))
                1 -> toggleRecording()
                2 -> {
                    val l = ArrayList(list.all)
                    work({ Recorder.save(l) }) { toast(str(R.string.saved_to_recordings)) }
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
                .sheet(str(R.string.sources)) { p, _ ->
                    val g = a.ui.group(p)
                    Buffers.ALL.forEach { b ->
                        a.ui.toggle(g, Buffers.name(b), Buffers.about(b), b in on) { if (it) on += b else on -= b }
                    }
                }
                .setOnDismissListener {
                    if (on != Prefs.buffers) {
                        if (on.isEmpty()) toast(str(R.string.logs_keep_one))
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
