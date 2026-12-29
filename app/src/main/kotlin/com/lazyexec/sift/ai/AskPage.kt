package com.lazyexec.sift.ai

import android.widget.LinearLayout
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.str
import com.lazyexec.sift.crash.CrashPage
import com.lazyexec.sift.crash.Crashes
import com.lazyexec.sift.logs.Live
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.record.Recorder
import com.lazyexec.sift.settings.SetupPage
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.pickApp
import com.lazyexec.sift.ui.setSub
import com.lazyexec.sift.work

/** Where every question starts: what should the AI look at? */
class AskPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout
    private var on = false
    private var busy = false

    override fun build() =
        scroll(
            str(R.string.ask_ai),
            ABOUT,
            actions =
                listOf(ui.button(R.drawable.ic_settings, str(R.string.ai_settings)) { a.push(AiSettingsPage(a)) }),
        ) {
            body = ui.column()
            it.addView(body)
        }

    override fun shown() {
        view
        on = true
        busy = false
        view.setSub(ABOUT)
        if (Prefs.access != Access.NONE) Live.hold("ask")
        fill()
    }

    override fun hidden() {
        on = false
        Live.release("ask")
    }

    private fun fill() {
        body.removeAllViews()
        if (!Ai.ready()) {
            ui.row(
                ui.group(body),
                str(R.string.ask_no_key),
                str(R.string.ask_no_key_about),
                ui.badge(R.drawable.ic_ai, ui.accent),
                ui.go(),
            ) {
                a.push(AiSettingsPage(a))
            }
        } else usage(a, ui.group(body), false) { a.push(AiSettingsPage(a)) }

        val g = ui.group(body, str(R.string.ask_look_at))
        fun way(icon: Int, name: String, about: String, go: () -> Unit) =
            ui.row(g, name, about, ui.icon(icon, ui.accent), ui.go()) {
                if (Prefs.access == Access.NONE) a.push(SetupPage(a)) else go()
            }
        way(R.drawable.ic_past, str(R.string.ask_last2), str(R.string.ask_last2_about)) {
            recent(2, str(R.string.ask_last2_title), str(R.string.ask_last2_question))
        }
        way(R.drawable.ic_app, str(R.string.ask_app), str(R.string.ask_app_about)) {
            pickApp(a, null) { p ->
                recent(30, Names.label(p), str(R.string.ask_app_question, Names.label(p), p), p)
            }
        }
        Crashes.all().firstOrNull()?.let { c ->
            way(R.drawable.ic_crash, str(R.string.ask_crash), "${Names.label(c.pkg)}, ${Clock.short(c.time)}") {
                a.push(CrashPage(a, c))
            }
        }
        way(R.drawable.ic_timer, str(R.string.ask_slow), str(R.string.ask_slow_about)) {
            recent(30, str(R.string.ask_slow_title), str(R.string.ask_slow_question))
        }
        way(R.drawable.ic_ok, str(R.string.ask_check), str(R.string.ask_check_about)) {
            recent(10, str(R.string.ask_check), str(R.string.ask_check_question))
        }
        way(R.drawable.ic_logs, str(R.string.ask_logs), str(R.string.ask_logs_about)) {
            Live.snapshot(true) {
                if (it.isEmpty()) toast(str(R.string.ask_logs_empty))
                else a.push(AiPage(a, it, about = str(R.string.ask_logs_title)))
            }
        }

        val old = ui.column()
        body.addView(old)
        work({ Answers.ids().take(20).mapNotNull(Answers::load) }) { l ->
            if (l.isEmpty()) return@work
            val o = ui.group(old, str(R.string.ask_earlier))
            l.forEach { x ->
                ui.row(
                    o,
                    x.about,
                    "${Clock.short(x.id)}\n${x.turns.getOrElse(1) { "" }.replace("**", "").replace(Regex("\\s+"), " ").take(70)}",
                    ui.badge(R.drawable.ic_chat),
                    ui.go(),
                ) {
                    a.push(AiPage(a, x))
                }
            }
        }
    }

    private fun recent(minutes: Int, about: String, question: String, pkg: String? = null) {
        if (busy) return
        busy = true
        view.setSub(str(R.string.reading_log))
        work({ runCatching { Recorder.past(minutes, pkg) } }) { r ->
            busy = false
            view.setSub(ABOUT)
            if (!on) return@work
            r.onFailure { toast(it.message ?: str(R.string.no_log)) }
                .onSuccess { l ->
                    if (l.isEmpty())
                        toast(
                            if (pkg == null) str(R.string.nothing_logged_then)
                            else str(R.string.ask_app_nothing, Names.label(pkg))
                        )
                    else a.push(AiPage(a, l, question, about))
                }
        }
    }

    private companion object {
        val ABOUT
            get() = str(R.string.ask_about)
    }
}
