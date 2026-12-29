package com.lazyexec.sift.record

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lazyexec.sift.BuildConfig
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.length
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.str
import com.lazyexec.sift.logs.Levels
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.MEDIUM

/** A small window with the newest recorded lines, on top of whatever app is being tested. */
object Floating {
    private var wm = app.getSystemService(WindowManager::class.java)
    private var box: LinearLayout? = null
    private lateinit var title: TextView
    private lateinit var text: TextView
    private lateinit var pause: ImageView
    private lateinit var at: WindowManager.LayoutParams

    val allowed
        get() = Settings.canDrawOverlays(app)

    val isShown
        get() = box != null

    fun ask(a: MainActivity) = runCatching {
        a.startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${BuildConfig.APPLICATION_ID}"))
        )
    }
        .onFailure { toast(str(R.string.float_ask)) }

    private fun dp(v: Int) = (v * app.resources.displayMetrics.density + .5f).toInt()

    private fun icon(res: Int, name: String, color: Int = 0xFFE9EAEC.toInt(), f: () -> Unit) =
        ImageView(app).apply {
            setImageResource(res)
            setColorFilter(color)
            contentDescription = name
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setOnClickListener { f() }
        }

    @Suppress("ClickableViewAccessibility")
    fun show(on: Context = app) {
        if (box != null || !allowed) return
        // Shown on the screen it was asked from: that may be a second display.
        val d = if (android.os.Build.VERSION.SDK_INT >= 30) runCatching { on.display }.getOrNull() else null
        wm =
            (if (d == null || android.os.Build.VERSION.SDK_INT < 30) app
                else
                    app.createDisplayContext(d)
                        .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null))
                .getSystemService(WindowManager::class.java)
        val b =
            LinearLayout(app).apply {
                orientation = LinearLayout.VERTICAL
                clipToOutline = true
                background =
                    GradientDrawable().apply {
                        setColor(0xE617181B.toInt())
                        cornerRadius = dp(16).toFloat()
                        setStroke(dp(1), 0x33FFFFFF)
                    }
            }
        title =
            TextView(app).apply {
                setTextColor(0xFFE9EAEC.toInt())
                textSize = 12f
                typeface = MEDIUM
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(14), 0, dp(4), 0)
            }
        text =
            TextView(app).apply {
                setTextColor(0xFFC9CDD3.toInt())
                textSize = 10f
                typeface = Typeface.MONOSPACE
                setPadding(dp(14), 0, dp(12), dp(10))
                minLines = 9
                maxLines = 9
                setHorizontallyScrolling(true)
                gravity = Gravity.BOTTOM
            }
        pause =
            icon(R.drawable.ic_pause, str(R.string.pause)) {
                Recorder.pause(!Recorder.paused)
                update()
            }
        val s = LinearLayout.LayoutParams(dp(38), dp(38))
        b.addView(
            LinearLayout(app).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                addView(
                    icon(R.drawable.ic_flag, str(R.string.mark)) {
                        Recorder.mark()
                        update()
                    },
                    s,
                )
                addView(pause, s)
                addView(
                    icon(R.drawable.ic_stop, str(R.string.stop_recording), 0xFFFF6961.toInt()) {
                        Recorder.stop()
                        toast(str(R.string.recording_saved))
                        hide()
                    },
                    s,
                )
                addView(icon(R.drawable.ic_close, str(R.string.float_hide)) { hide() }, s)
            }
        )
        b.addView(text, LinearLayout.LayoutParams(-1, -2))
        val wide = app.resources.displayMetrics.widthPixels
        at =
            WindowManager.LayoutParams(
                    minOf(wide - dp(24), dp(380)),
                    -2,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                )
                .apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = dp(12)
                    y = dp(90)
                }
        // Drag it by the title or the text; a tap on the text folds it away.
        var dx = 0f
        var dy = 0f
        var moved = false
        val drag = View.OnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = at.x - e.rawX
                    dy = at.y - e.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val nx = (e.rawX + dx).toInt()
                    val ny = (e.rawY + dy).toInt()
                    if (moved || Math.abs(nx - at.x) + Math.abs(ny - at.y) > dp(6)) {
                        moved = true
                        at.x = nx
                        at.y = maxOf(0, ny)
                        box?.let { wm.updateViewLayout(it, at) }
                    }
                }
                MotionEvent.ACTION_UP ->
                    if (!moved) {
                        text.visibility = if (text.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        v.performClick()
                        update()
                    }
            }
            true
        }
        title.setOnTouchListener(drag)
        text.setOnTouchListener(drag)
        runCatching {
            wm.addView(b, at)
            box = b
            update()
        }
            .onFailure { toast(str(R.string.float_refused)) }
    }

    fun hide() {
        box?.let { runCatching { wm.removeView(it) } }
        box = null
    }

    /** Called by the recorder, at most twice a second. */
    fun update() {
        if (box == null) return
        if (Recorder.file == null) {
            hide()
            return
        }
        title.text =
            Recorder.problem.ifEmpty {
                listOfNotNull(
                        if (Recorder.paused) str(R.string.paused) else length(Recorder.took),
                        many(R.plurals.lines, Recorder.count),
                        if (Recorder.errors > 0) many(R.plurals.errors, Recorder.errors) else null,
                    )
                    .joinToString("  ·  ")
            }
        pause.setImageResource(if (Recorder.paused) R.drawable.ic_play else R.drawable.ic_pause)
        if (text.visibility != View.VISIBLE) return
        val l = Recorder.recent().takeLast(9)
        text.text =
            if (l.isEmpty()) Recorder.problem.ifEmpty { str(R.string.float_waiting, Recorder.plan.label) }
            else
                android.text.SpannableStringBuilder().apply {
                    l.forEachIndexed { i, x ->
                        if (i > 0) append('\n')
                        val s = length
                        append(Levels.letter(x.prio))
                            .append(' ')
                            .append(x.tag.take(16))
                            .append(": ")
                            .append(x.msg.replace('\n', ' ').take(90))
                        if (x.prio >= 5)
                            setSpan(
                                android.text.style.ForegroundColorSpan(
                                    if (x.prio == 5) 0xFFFFB340.toInt() else 0xFFFF6961.toInt()
                                ),
                                s,
                                length,
                                0,
                            )
                    }
                }
    }
}
