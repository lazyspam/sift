package com.lazyexec.sift.ai

import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.percent
import com.lazyexec.sift.core.str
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
                    addView(ui.label(many(R.plurals.usage_today, now.tokens), 15, ui.text, true), ui.lp(0, -2, 1f))
                    addView(ui.label(many(R.plurals.usage_questions, now.asks), 13, ui.dim))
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
                if (limit > 0) str(R.string.usage_part, percent((now.tokens * 100L / limit).toInt()), num(limit))
                else str(R.string.usage_no_limit)
            addView(ui.label("$sub · ${Ai.provider.label}", 12, ui.dim).apply { setPadding(0, ui.dp(7), 0, 0) })
            if (full) {
                val c = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -13) }
                val names =
                    days.indices.map { i ->
                        val s = num(c.get(java.util.Calendar.DAY_OF_MONTH))
                        c.add(java.util.Calendar.DAY_OF_YEAR, 1)
                        if (i % 2 == 1) s else ""
                    }
                addView(Bars(ui, days.map { it.tokens }, names, ui.accent), ui.lp(-1, 92, 0f, 0, 12))
                addView(
                    ui.label(
                            str(
                                R.string.usage_days,
                                many(R.plurals.tokens, days.sumOf { it.tokens }),
                                many(R.plurals.usage_questions, days.sumOf { it.asks }),
                            ),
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
        scroll(str(R.string.ai_title), str(R.string.ai_about)) {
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
        ui.row(g, str(R.string.ai_provider), null, ui.icon(R.drawable.ic_ai, ui.accent), ui.go(p.label)) {
            ui.pick(
                str(R.string.ai_provider),
                Provider.entries.map { it.label },
                p.ordinal,
                listOf(str(R.string.ai_anthropic), "", str(R.string.ai_google), str(R.string.ai_custom_about)),
            ) {
                Ai.provider = Provider.entries[it]
                fill()
            }
        }
        if (p == Provider.CUSTOM)
            ui.row(
                g,
                str(R.string.ai_address),
                Ai.customUrl.ifEmpty { str(R.string.example, "http://192.168.1.5:11434/v1") },
                ui.icon(R.drawable.ic_sources, ui.accent),
                ui.go(),
            ) {
                ui.prompt(
                    str(R.string.ai_address),
                    "https://…/v1",
                    Ai.customUrl,
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                ) { u ->
                    if (u.isNotEmpty() && !u.startsWith("http")) toast(str(R.string.ai_address_bad))
                    else {
                        Ai.customUrl = u
                        fill()
                    }
                }
            }
        ui.row(
            g,
            str(R.string.ai_key),
            if (Keys.has(p)) str(R.string.ai_key_saved)
            else if (p == Provider.CUSTOM) str(R.string.optional) else str(R.string.not_set),
            ui.icon(R.drawable.ic_root, ui.accent),
            ui.go(),
        ) {
            ui.prompt(
                str(R.string.ai_key_of, p.label),
                if (Keys.has(p)) str(R.string.ai_key_new) else p.keyHint,
                "",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                str(R.string.ai_key_about),
            ) { k ->
                work({ Keys.set(p, k) }) { fill() }
            }
        }
        ui.row(
            g,
            str(R.string.ai_model),
            Ai.model(p).ifEmpty { str(R.string.ai_model_choose) },
            ui.icon(R.drawable.ic_chip, ui.accent),
            ui.go(),
        ) { v ->
            v.setSub(str(R.string.ai_model_getting, p.label))
            work({ runCatching { Ai.models(p) } }) { r ->
                v.setSub(Ai.model(p).ifEmpty { str(R.string.ai_model_choose) })
                r.onFailure { toast(it.message ?: str(R.string.ai_model_failed)) }
                val l = r.getOrNull().orEmpty()
                if (l.isEmpty())
                    ui.prompt(str(R.string.ai_model), str(R.string.ai_model_name), Ai.model(p)) {
                        Ai.setModel(p, it)
                        fill()
                    }
                else
                    ui.pick(str(R.string.ai_model), l, l.indexOf(Ai.model(p))) {
                        Ai.setModel(p, l[it])
                        fill()
                    }
            }
        }
        val s = ui.group(body, str(R.string.usage))
        usage(a, s, true)
        ui.row(
            s,
            str(R.string.usage_limit),
            str(R.string.usage_limit_about),
            end = ui.go(if (Ai.dailyLimit == 0) str(R.string.none) else num(Ai.dailyLimit)),
        ) {
            val v = listOf(50_000, 200_000, 1_000_000, 0)
            ui.pick(
                str(R.string.usage_limit_title),
                v.map { if (it == 0) str(R.string.usage_limit_none) else num(it) },
                v.indexOf(Ai.dailyLimit),
            ) {
                Ai.dailyLimit = v[it]
                fill()
            }
        }
        body.addView(
            ui.label(
                    str(R.string.ai_privacy),
                    13,
                    ui.dim,
                )
                .apply { setPadding(ui.dp(28), ui.dp(16), ui.dp(28), 0) }
        )
    }
}
