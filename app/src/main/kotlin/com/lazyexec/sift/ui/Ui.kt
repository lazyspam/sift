package com.lazyexec.sift.ui

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.lazyexec.sift.R
import com.lazyexec.sift.core.str
import com.lazyexec.sift.prefs
import com.lazyexec.sift.toast

val EASE = PathInterpolator(0.22f, 1f, 0.36f, 1f)
val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

/**
 * Plain-view widgets in the HyperOS manner: rounded groups in black and white. Colour means something: red is an error,
 * amber a warning.
 */
class Ui(val a: Activity) {
    val dark =
        when (prefs.getString("theme", "system")) {
            "light" -> false
            "dark" -> true
            else ->
                a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }
    private val black = prefs.getBoolean("true_black", true)
    val bg = if (dark) (if (black) 0xFF000000 else 0xFF131416).toInt() else 0xFFF4F5F7.toInt()
    val card = if (dark) (if (black) 0xFF1B1C1F else 0xFF212327).toInt() else Color.WHITE
    val field = if (dark) 0xFF26282C.toInt() else 0xFFE9EBEF.toInt()
    val text = if (dark) 0xFFE9EAEC.toInt() else 0xFF14161A.toInt()
    val dim = if (dark) 0xFF969BA3.toInt() else 0xFF676D76.toInt()
    val press = if (dark) 0x1FFFFFFF else 0x12000000
    val accent = ACCENTS[prefs.getInt("colour", 0).coerceIn(ACCENTS.indices)].let { if (dark) it.second else it.first }
    val red = if (dark) 0xFFFF6961.toInt() else 0xFFD0342C.toInt()
    val amber = if (dark) 0xFFFFB340.toInt() else 0xFFA86200.toInt()
    /** Readable on top of [accent]. */
    val onAccent = if (luminance(accent) > .45) 0xFF14161A.toInt() else Color.WHITE

    fun level(prio: Int) =
        when (prio) {
            2,
            3,
            4 -> dim
            5 -> amber
            else -> red
        }

    fun tint(c: Int, alpha: Int) = (c and 0xFFFFFF) or (alpha shl 24)

    private val density = a.resources.displayMetrics.density

    fun dp(v: Number) = Math.round(v.toFloat() * density)

    fun round(color: Int, r: Number) = Smooth(color, dp(r).toFloat())

    fun ripple(under: Drawable? = null, r: Number = 0) =
        RippleDrawable(ColorStateList.valueOf(press), under, if (under == null) round(Color.WHITE, r) else null)

    fun label(s: CharSequence, sp: Number = 15, color: Int = text, bold: Boolean = false) =
        TextView(a).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp.toFloat())
            setTextColor(color)
            if (bold) typeface = MEDIUM
        }

    fun column(vararg pad: Int) =
        LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            pad(pad)
        }

    fun line(vararg pad: Int) =
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            pad(pad)
        }

    private fun View.pad(p: IntArray) {
        if (p.size == 4) setPadding(dp(p[0]), dp(p[1]), dp(p[2]), dp(p[3]))
    }

    fun lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        LinearLayout.LayoutParams(if (w > 0) dp(w) else w, if (h > 0) dp(h) else h, weight).apply {
            setMargins(dp(l), dp(t), dp(r), dp(b))
            marginStart = dp(l)
            marginEnd = dp(r)
        }

    fun icon(res: Int, color: Int = text, size: Int = 24) =
        ImageView(a).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(color)
            layoutParams = lp(size, size)
        }

    /** An icon as large as an app's own, so rows with either line up. */
    fun badge(res: Int, color: Int = dim) =
        ImageView(a).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(color)
            background = round(tint(color, 0x1F), 10)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = lp(38, 38)
        }

    fun spinner() =
        android.widget.ProgressBar(a).apply {
            indeterminateTintList = ColorStateList.valueOf(accent)
            layoutParams = lp(20, 20)
        }

    /** What a page says when it has nothing to show. */
    fun nothing(res: Int, s: String, top: Int = 96) =
        label(s, 14, dim).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setLineSpacing(0f, 1.15f)
            setPadding(dp(40), dp(top), dp(40), dp(24))
            picture(res)
        }

    fun TextView.picture(res: Int) {
        setCompoundDrawables(
            null,
            a.getDrawable(res)!!.mutate().apply {
                setTint(tint(dim, 0x99))
                setBounds(0, 0, dp(36), dp(36))
            },
            null,
            null,
        )
        compoundDrawablePadding = dp(14)
    }

    /** Round icon button, 44dp to touch. */
    fun button(res: Int, about: String, color: Int = text, filled: Boolean = false, click: (View) -> Unit) =
        ImageView(a).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(if (filled) onAccent else color)
            contentDescription = about
            setPadding(dp(11), dp(11), dp(11), dp(11))
            layoutParams = lp(46, 46)
            background = ripple(if (filled) round(accent, 23) else null, 23)
            if (Build.VERSION.SDK_INT >= 26) tooltipText = about
            setOnClickListener(click)
        }

    fun pill(s: String, primary: Boolean = true, click: (View) -> Unit) =
        label(s, 15, if (primary) onAccent else text, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            background = ripple(round(if (primary) accent else field, 24))
            dip()
            setOnClickListener(click)
        }

    private fun luminance(c: Int) = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255

    fun chip(s: String, on: Boolean, color: Int = accent, click: (View) -> Unit) =
        label(s, 13, if (on) color else dim, on).apply {
            gravity = Gravity.CENTER
            minHeight = dp(36)
            setPadding(dp(14), 0, dp(14), 0)
            background = ripple(round(if (on) tint(color, 0x26) else card, 18))
            dip(.94f)
            setOnClickListener(click)
            layoutParams = LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(8) }
            isSelected = on
        }

    fun chips(vararg v: View) =
        HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(16), 0, dp(8), 0)
            addView(line().apply { v.forEach(::addView) })
        }

    fun group(page: LinearLayout, title: String? = null): LinearLayout {
        if (title != null) page.addView(label(title, 13, dim).apply { setPadding(dp(28), dp(20), dp(28), dp(8)) })
        return column()
            .apply {
                background = round(card, 18)
                clipToOutline = true
            }
            .also { page.addView(it, lp(-1, -2, 0f, 14, if (title == null) 12 else 0, 14, 0)) }
    }

    fun row(
        parent: ViewGroup,
        title: String,
        sub: CharSequence? = null,
        start: View? = null,
        end: View? = null,
        click: ((View) -> Unit)? = null,
    ): LinearLayout {
        val r = line(16, 11, 16, 11).apply { minimumHeight = dp(54) }
        if (start != null)
            r.addView(
                start,
                (start.layoutParams as? LinearLayout.LayoutParams ?: lp(24, 24)).apply { marginEnd = dp(14) },
            )
        r.addView(
            column().apply {
                addView(label(title, 15, text, true).apply { tag = "title" })
                addView(
                    label(sub ?: "", 13, dim).apply {
                        tag = "sub"
                        setPadding(0, dp(2), 0, 0)
                        visibility = if (sub.isNullOrEmpty()) View.GONE else View.VISIBLE
                    }
                )
            },
            lp(0, -2, 1f),
        )
        if (end != null)
            r.addView(
                end,
                (end.layoutParams as? LinearLayout.LayoutParams ?: lp(-2, -2)).apply { marginStart = dp(12) },
            )
        if (click != null) {
            r.background = ripple()
            r.setOnClickListener(click)
        }
        parent.addView(r, LinearLayout.LayoutParams(-1, -2))
        return r
    }

    fun go(value: String? = null) =
        line().apply {
            if (value != null)
                addView(
                    label(value, 14, dim).apply {
                        tag = "value"
                        maxWidth = dp(150)
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, 0, dp(4), 0)
                    }
                )
            addView(icon(R.drawable.ic_go, dim, 16))
        }

    fun toggle(
        parent: ViewGroup,
        title: String,
        sub: String? = null,
        on: Boolean,
        change: (Boolean) -> Unit,
    ): LinearLayout {
        val t = Toggle(this, on)
        val r =
            row(parent, title, sub, end = t.apply { layoutParams = lp(48, 28) }) {
                t.flip()
                change(t.on)
                it.stateDescriptionCompat(t.on)
            }
        r.stateDescriptionCompat(on)
        return r
    }

    private fun View.stateDescriptionCompat(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) stateDescription = if (on) str(R.string.on) else str(R.string.off)
    }

    fun pref(parent: ViewGroup, title: String, sub: String?, key: String, default: Boolean, then: () -> Unit = {}) =
        toggle(parent, title, sub, prefs.getBoolean(key, default)) {
            prefs.edit().putBoolean(key, it).apply()
            then()
        }

    fun input(hint: String, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT) =
        EditText(a).apply {
            setText(value)
            this.hint = hint
            inputType = type
            setTextColor(this@Ui.text)
            setHintTextColor(dim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = round(field, 12)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            minHeight = dp(40)
            minimumHeight = dp(40)
            if (Build.VERSION.SDK_INT >= 29) {
                setTextCursorDrawable(
                    GradientDrawable().apply {
                        setColor(accent)
                        setSize(dp(2), 0)
                    }
                )
            }
        }

    /** Bottom sheet. */
    fun sheet(title: String?, fill: (LinearLayout, Dialog) -> Unit): Dialog {
        var close = {}
        val d =
            object : Dialog(a, android.R.style.Theme_Material_NoActionBar) {
                @Deprecated("Deprecated in Java") override fun onBackPressed() = close()
            }
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val shade = ColorDrawable(0x73000000)
        val body = Sheet(this, d, shade).apply { setPadding(0, dp(10), 0, dp(14)) }
        close = { body.close() }
        body.background = dp(26).toFloat().let { Smooth(if (dark) 0xFF131416.toInt() else bg, it, it, 0f, 0f) }
        body.addView(
            View(a).apply { background = round(tint(dim, 0x66), 2) },
            lp(36, 4, 0f, 0, 0, 0, 6).apply { gravity = Gravity.CENTER_HORIZONTAL },
        )
        if (title != null) body.addView(label(title, 19, text, true).apply { setPadding(dp(28), dp(8), dp(28), dp(4)) })
        val inner = column()
        fill(inner, d)
        body.addView(
            ScrollView(a).apply {
                addView(inner)
                isVerticalScrollBarEnabled = false
            },
            LinearLayout.LayoutParams(-1, -2, 1f),
        )
        val frame =
            FrameLayout(a).apply {
                setOnClickListener { body.close() }
                addView(body, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            }
        frame.setOnApplyWindowInsetsListener { v, i ->
            v.setPadding(0, i.top() + dp(24), 0, 0)
            body.setPadding(0, dp(10), 0, dp(14) + i.bottom())
            i
        }
        d.setContentView(frame)
        d.window!!.apply {
            setLayout(-1, -1)
            setBackgroundDrawable(shade)
            setWindowAnimations(0)
            edge(this)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        d.setOnShowListener { body.open() }
        d.show()
        return d
    }

    fun pick(title: String, items: List<String>, selected: Int = -1, subs: List<String>? = null, done: (Int) -> Unit) =
        sheet(title) { p, d ->
            val g = group(p)
            items.forEachIndexed { i, s ->
                row(g, s, subs?.get(i), end = if (i == selected) label("✓", 18, accent, true) else null) {
                    d.dismiss()
                    done(i)
                }
            }
        }

    fun confirm(title: String, about: String, yes: String, done: () -> Unit) =
        sheet(title) { p, d ->
            p.addView(label(about, 15, dim).apply { setPadding(dp(28), dp(4), dp(28), dp(16)) })
            p.addView(
                line(16, 0, 16, 0).apply {
                    addView(pill(str(R.string.cancel), false) { d.dismiss() }, lp(0, 48, 1f, 0, 0, 5))
                    addView(
                        pill(yes) {
                            d.dismiss()
                            done()
                        },
                        lp(0, 48, 1f, 5),
                    )
                }
            )
        }

    fun prompt(
        title: String,
        hint: String,
        value: String,
        type: Int = InputType.TYPE_CLASS_TEXT,
        about: String? = null,
        done: (String) -> Unit,
    ) =
        sheet(title) { p, d ->
            if (about != null) p.addView(label(about, 14, dim).apply { setPadding(dp(28), dp(2), dp(28), dp(10)) })
            val e = input(hint, value, type)
            p.addView(e, lp(-1, -2, 0f, 16, 6, 16, 14))
            p.addView(
                line(16, 0, 16, 0).apply {
                    addView(pill(str(R.string.cancel), false) { d.dismiss() }, lp(0, 48, 1f, 0, 0, 5))
                    addView(
                        pill(str(R.string.save)) {
                            d.dismiss()
                            done(e.text.toString().trim())
                        },
                        lp(0, 48, 1f, 5),
                    )
                }
            )
            e.requestFocus()
            e.setSelection(e.text.length)
        }

    fun edge(w: Window) {
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false)
            val m =
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            w.decorView
            w.insetsController?.setSystemBarsAppearance(if (dark) 0 else m, m)
        } else
            @Suppress("DEPRECATION")
            {
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                w.decorView.systemUiVisibility =
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                        (if (dark) 0
                        else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
            }
        @Suppress("DEPRECATION")
        run {
            w.statusBarColor = 0
            w.navigationBarColor = 0
        }
        if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
    }

    fun copy(s: String) {
        // The clipboard goes through a 1 MB pipe: a bigger text would crash the app.
        if (s.length > 200_000) {
            toast(str(R.string.copy_too_long))
            return
        }
        a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", s))
        if (Build.VERSION.SDK_INT < 33) toast(str(R.string.copied))
    }

    companion object {
        val ACCENTS =
            listOf(
                    0xFF14161A to 0xFFE9EAEC,
                    0xFF1F6FEB to 0xFF5B9DFF,
                    0xFF1C8A3E to 0xFF4CD471,
                    0xFFB85C00 to 0xFFFFA23A,
                    0xFFC2255C to 0xFFFF6B9A,
                    0xFF7B3FC4 to 0xFFBE8CFF,
                    0xFF0B7C86 to 0xFF4FD0DA,
                )
                .map { it.first.toInt() to it.second.toInt() }
        val ACCENT_NAMES =
            intArrayOf(
                R.string.colour_black,
                R.string.colour_blue,
                R.string.colour_green,
                R.string.colour_orange,
                R.string.colour_pink,
                R.string.colour_purple,
                R.string.colour_teal,
            )
    }
}

@Suppress("DEPRECATION")
fun android.view.WindowInsets.top() =
    if (Build.VERSION.SDK_INT >= 30)
        getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()).top
    else systemWindowInsetTop

@Suppress("DEPRECATION")
fun android.view.WindowInsets.bottom() =
    if (Build.VERSION.SDK_INT >= 30)
        getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime()).bottom
    else systemWindowInsetBottom

fun EditText.onText(f: (String) -> Unit) =
    addTextChangedListener(
        object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun afterTextChanged(s: Editable) = f(s.toString())
        }
    )

/** Words in another language can be longer: they end in … and never run into their neighbours. */
fun TextView.oneLine() {
    isSingleLine = true
    ellipsize = TextUtils.TruncateAt.END
}

fun View.setSub(s: CharSequence) {
    findViewWithTag<TextView>("sub")?.let {
        it.text = s
        it.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
    }
}

fun View.setValue(s: CharSequence) {
    findViewWithTag<TextView>("value")?.text = s
}
