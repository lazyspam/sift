package com.lazyexec.sift.ui

import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * The moving part of a bottom sheet. Pull it down from anywhere to close it. A list inside scrolls first: only once it
 * is at its top does a pull move the sheet.
 */
class Sheet(private val ui: Ui, private val dialog: Dialog, private val shade: ColorDrawable) : LinearLayout(ui.a) {
    private val slop = ViewConfiguration.get(ui.a).scaledTouchSlop
    private var speed: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var from = 0f
    private var free = false
    private var dragging = false
    private var closing = false

    init {
        orientation = VERTICAL
        isClickable = true
    }

    override fun setTranslationY(y: Float) {
        super.setTranslationY(y)
        shade.alpha = if (height == 0) 255 else (255 * (1 - y / height)).toInt().coerceIn(0, 255)
    }

    fun open() {
        translationY = height.toFloat()
        animate()
            .translationY(0f)
            .setDuration(320)
            .setInterpolator(EASE)
            .withLayer()
            .setUpdateListener { translationY = translationY }
            .start()
    }

    fun close(velocity: Float = 0f) {
        if (closing) return
        closing = true
        val left = height - translationY
        // A quick flick leaves as quickly as the finger moved.
        val time = if (velocity > 0) (left / velocity * 1500).toLong().coerceIn(90, 240) else 220
        animate()
            .translationY(height.toFloat())
            .setDuration(time)
            .setInterpolator(EASE)
            .setUpdateListener { translationY = translationY }
            .withEndAction { runCatching { dialog.dismiss() } }
            .start()
    }

    /** Raw positions: the sheet moves under the finger, so its own would jump. */
    private fun track(e: MotionEvent) {
        val c = MotionEvent.obtain(e)
        c.setLocation(e.rawX, e.rawY)
        (speed ?: VelocityTracker.obtain().also { speed = it }).addMovement(c)
        c.recycle()
    }

    private fun start(e: MotionEvent): Boolean {
        val dy = e.rawY - downY
        if (dragging || !free || closing || dy < slop || dy < Math.abs(e.rawX - downX)) return dragging
        animate().cancel()
        dragging = true
        from = translationY
        downY = e.rawY
        parent.requestDisallowInterceptTouchEvent(true)
        return true
    }

    private fun down(e: MotionEvent) {
        downX = e.rawX
        downY = e.rawY
        dragging = false
        free = !scrolled(this, e.x, e.y)
        speed?.clear()
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) down(e)
        track(e)
        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) free = false
        return e.actionMasked == MotionEvent.ACTION_MOVE && start(e)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE ->
                if (start(e)) translationY = (from + e.rawY - downY).coerceIn(0f, height.toFloat())
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    val v =
                        speed!!.run {
                            computeCurrentVelocity(1000)
                            yVelocity
                        }
                    val fling = ui.dp(700)
                    if (
                        e.actionMasked == MotionEvent.ACTION_UP &&
                            (v > fling || translationY > height * .35f && v > -fling)
                    )
                        close(v)
                    else
                        animate()
                            .translationY(0f)
                            .setDuration(280)
                            .setInterpolator(EASE)
                            .setUpdateListener { translationY = translationY }
                            .withEndAction(null)
                            .start()
                }
                dragging = false
                speed?.recycle()
                speed = null
            }
        }
        return true
    }

    /** Is there something under the finger that can still scroll up? */
    private fun scrolled(v: View, x: Float, y: Float): Boolean {
        if (v !== this && v.canScrollVertically(-1)) return true
        if (v !is ViewGroup) return false
        for (i in v.childCount - 1 downTo 0) {
            val c = v.getChildAt(i)
            val cx = x + v.scrollX - c.left
            val cy = y + v.scrollY - c.top
            if (c.visibility == VISIBLE && cx >= 0 && cy >= 0 && cx < c.width && cy < c.height && scrolled(c, cx, cy))
                return true
        }
        return false
    }
}
