package com.lazyexec.sift.ui

import android.view.View

/** Content that takes the place of a [Loading] rises in softly. */
fun View.appear(wait: Long = 0) {
    alpha = 0f
    translationY = 8 * resources.displayMetrics.density
    animate()
        .alpha(1f)
        .translationY(0f)
        .setStartDelay(wait)
        .setDuration(240)
        .setInterpolator(EASE)
        .withEndAction { animate().startDelay = 0 }
        .start()
}

/** Gives in a little under the finger. Works beside any click listener. */
fun View.dip(to: Float = .96f) {
    fun scale(v: Float, ms: Long) =
        android.animation.ObjectAnimator.ofPropertyValuesHolder(
                null as Any?,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, v),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, v),
            )
            .apply {
                duration = ms
                interpolator = EASE
            }
    stateListAnimator =
        android.animation.StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed), scale(to, 110))
            addState(intArrayOf(), scale(1f, 260))
        }
}

fun View.tick() {
    performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
}

/** One icon shrinks away, the next one springs out. */
fun android.widget.ImageView.swap(res: Int, color: Int) {
    animate()
        .scaleX(.4f)
        .scaleY(.4f)
        .alpha(0f)
        .setDuration(90)
        .withEndAction {
            setImageResource(res)
            imageTintList = android.content.res.ColorStateList.valueOf(color)
            animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(240)
                .setInterpolator(android.view.animation.OvershootInterpolator(2.5f))
                .withEndAction(null)
                .start()
        }
        .start()
}
