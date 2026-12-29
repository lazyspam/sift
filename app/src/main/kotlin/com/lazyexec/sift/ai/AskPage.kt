package com.lazyexec.sift.ai

import android.widget.LinearLayout
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.Prefs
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
            "Ask AI",
            ABOUT,
            actions = listOf(ui.button(R.drawable.ic_settings, "AI settings") { a.push(AiSettingsPage(a)) }),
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
                "Add your AI key first",
                "Claude, OpenAI, Gemini or your own server",
                ui.badge(R.drawable.ic_ai, ui.accent),
                ui.go(),
            ) {
                a.push(AiSettingsPage(a))
            }
        } else usage(a, ui.group(body), false) { a.push(AiSettingsPage(a)) }

        val g = ui.group(body, "Look at")
        fun way(icon: Int, name: String, about: String, go: () -> Unit) =
            ui.row(g, name, about, ui.icon(icon, ui.accent), ui.go()) {
                if (Prefs.access == Access.NONE) a.push(SetupPage(a)) else go()
            }
        way(R.drawable.ic_past, "The last 2 minutes", "Something just went wrong") {
            recent(2, "Last 2 minutes", "Something just went wrong on my phone. What happened in these logs?")
        }
        way(R.drawable.ic_app, "One app", "What it did in the last 30 minutes") {
            pickApp(a, null) { p ->
                recent(30, Names.label(p), "What was ${Names.label(p)} ($p) doing? Is anything wrong with it?", p)
            }
        }
        Crashes.all().firstOrNull()?.let { c ->
            way(R.drawable.ic_crash, "The latest crash", "${Names.label(c.pkg)}, ${Clock.short(c.time)}") {
                a.push(CrashPage(a, c))
            }
        }
        way(R.drawable.ic_timer, "Why is my phone slow or hot?", "Reads the last 30 minutes") {
            recent(30, "Slow or hot", "My phone feels slow or hot. Do these logs show which app or part is causing it?")
        }
        way(R.drawable.ic_ok, "General check", "Reads the last 10 minutes") {
            recent(10, "General check", "Sum up what happened on my phone in these logs. Is anything wrong?")
        }
        way(R.drawable.ic_logs, "What Logs shows now", "With your search, level and filters") {
            Live.snapshot(true) {
                if (it.isEmpty()) toast("The list is empty") else a.push(AiPage(a, it, about = "From the Logs screen"))
            }
        }

        val old = ui.column()
        body.addView(old)
        work({ Answers.ids().take(20).mapNotNull(Answers::load) }) { l ->
            if (l.isEmpty()) return@work
            val o = ui.group(old, "Earlier answers")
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
        view.setSub("Reading the log…")
        work({ runCatching { Recorder.past(minutes, pkg) } }) { r ->
            busy = false
            view.setSub(ABOUT)
            if (!on) return@work
            r.onFailure { toast(it.message ?: "Could not read the log") }
                .onSuccess { l ->
                    if (l.isEmpty())
                        toast(
                            if (pkg == null) "Nothing was logged in that time"
                            else "${Names.label(pkg)} wrote nothing in that time"
                        )
                    else a.push(AiPage(a, l, question, about))
                }
        }
    }

    private companion object {
        const val ABOUT = "You see what will be sent before anything leaves the phone."
    }
}
