package com.lazyexec.sift.ai

import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.plural
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.Bars
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.setSub
import com.lazyexec.sift.work

/** Tokens used today against the limit, and with [full] the last two weeks. */
fun usage(a: MainActivity, g: LinearLayout, full: Boolean, click: (() -> Unit)? = null) {
    val ui = a.ui
    val days = Ai.days(14)
    val now = days.last()
    val limit = Ai.dailyLimit
    g.addView(
        ui.column(16, 13, 16, 14).apply {
            if (click != null) {
                background = ui.ripple()
                setOnClickListener { click() }
            }
            addView(
                ui.line().apply {
                    addView(ui.label("%,d tokens today".format(now.tokens), 15, ui.text, true), ui.lp(0, -2, 1f))
                    addView(ui.label(plural(now.asks, "question"), 13, ui.dim))
                }
            )
            if (limit > 0) {
                val part = (now.tokens.toFloat() / limit).coerceIn(0f, 1f)
                addView(
                    LinearLayout(a).apply {
                        background = ui.round(ui.field, 3)
                        clipToOutline = true
                        addView(
                            View(a).apply { background = ui.round(if (part > .9f) ui.red else ui.accent, 3) },
                            LinearLayout.LayoutParams(0, -1, part),
                        )
                        addView(View(a), LinearLayout.LayoutParams(0, -1, 1f - part))
                    },
                    ui.lp(-1, 6, 0f, 0, 10),
                )
            }
            val sub =
                if (limit > 0) "%d%% of your limit of %,d a day".format(now.tokens * 100L / limit, limit)
                else "No daily limit"
            addView(ui.label("$sub · ${Ai.provider.label}", 12, ui.dim).apply { setPadding(0, ui.dp(7), 0, 0) })
            if (full) {
                val c = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -13) }
                val names =
                    days.indices.map { i ->
                        val s = "${c.get(java.util.Calendar.DAY_OF_MONTH)}"
                        c.add(java.util.Calendar.DAY_OF_YEAR, 1)
                        if (i % 2 == 1) s else ""
                    }
                addView(Bars(ui, days.map { it.tokens }, names, ui.accent), ui.lp(-1, 92, 0f, 0, 12))
                addView(
                    ui.label(
                            "Last 14 days: %,d tokens, %s"
                                .format(days.sumOf { it.tokens }, plural(days.sumOf { it.asks }, "question")),
                            12,
                            ui.dim,
                        )
                        .apply { setPadding(0, ui.dp(8), 0, 0) }
                )
            }
        },
        LinearLayout.LayoutParams(-1, -2),
    )
}

class AiSettingsPage(a: MainActivity) : Page(a) {
    private lateinit var body: LinearLayout

    override fun build() =
        scroll("AI", "Your own key, sent only to the provider you pick.") {
            body = ui.column()
            it.addView(body)
        }

    override fun shown() {
        view
        fill()
    }

    private fun fill() {
        body.removeAllViews()
        val p = Ai.provider
        val g = ui.group(body)
        ui.row(g, "Provider", null, ui.icon(R.drawable.ic_ai, ui.accent), ui.go(p.label)) {
            ui.pick(
                "Provider",
                Provider.entries.map { it.label },
                p.ordinal,
                listOf("Anthropic", "", "Google", "Ollama, LM Studio, OpenRouter and others"),
            ) {
                Ai.provider = Provider.entries[it]
                fill()
            }
        }
        if (p == Provider.CUSTOM)
            ui.row(
                g,
                "Server address",
                Ai.customUrl.ifEmpty { "For example http://192.168.1.5:11434/v1" },
                ui.icon(R.drawable.ic_sources, ui.accent),
                ui.go(),
            ) {
                ui.prompt(
                    "Server address",
                    "https://…/v1",
                    Ai.customUrl,
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                ) { u ->
                    if (u.isNotEmpty() && !u.startsWith("http")) toast("Start with http:// or https://")
                    else {
                        Ai.customUrl = u
                        fill()
                    }
                }
            }
        ui.row(
            g,
            "API key",
            if (Keys.has(p)) "Saved, encrypted on this phone" else if (p == Provider.CUSTOM) "Optional" else "Not set",
            ui.icon(R.drawable.ic_root, ui.accent),
            ui.go(),
        ) {
            ui.prompt(
                "${p.label} API key",
                if (Keys.has(p)) "Enter a new key, or save empty to remove" else p.keyHint,
                "",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                "Stored encrypted. It is never put in backups or exports.",
            ) { k ->
                work({ Keys.set(p, k) }) { fill() }
            }
        }
        ui.row(g, "Model", Ai.model(p).ifEmpty { "Choose one" }, ui.icon(R.drawable.ic_chip, ui.accent), ui.go()) { v ->
            v.setSub("Getting the list from ${p.label}…")
            work({ runCatching { Ai.models(p) } }) { r ->
                v.setSub(Ai.model(p).ifEmpty { "Choose one" })
                r.onFailure { toast(it.message ?: "Could not get the list") }
                val l = r.getOrNull().orEmpty()
                if (l.isEmpty())
                    ui.prompt("Model", "Model name", Ai.model(p)) {
                        Ai.setModel(p, it)
                        fill()
                    }
                else
                    ui.pick("Model", l, l.indexOf(Ai.model(p))) {
                        Ai.setModel(p, l[it])
                        fill()
                    }
            }
        }
        val s = ui.group(body, "Usage")
        usage(a, s, true)
        ui.row(
            s,
            "Daily limit",
            "Sift stops asking when it is reached",
            end = ui.go(if (Ai.dailyLimit == 0) "None" else "%,d".format(Ai.dailyLimit)),
        ) {
            val v = listOf(50_000, 200_000, 1_000_000, 0)
            ui.pick("Tokens a day", v.map { if (it == 0) "No limit" else "%,d".format(it) }, v.indexOf(Ai.dailyLimit)) {
                Ai.dailyLimit = v[it]
                fill()
            }
        }
        body.addView(
            ui.label(
                    "Nothing is sent until you ask. Emails, addresses, keys, IDs and phone numbers are hidden first, but no filter catches everything, so look at the preview when it matters. Your provider's own page shows what it really costs.",
                    13,
                    ui.dim,
                )
                .apply { setPadding(ui.dp(28), ui.dp(16), ui.dp(28), 0) }
        )
    }
}
