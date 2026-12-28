/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.LayoutTransition
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator

/**
 * Skynet's motion language: short, eased, never bouncy-for-show. Everything here is subtle
 * (≤ 260 ms, ≤ 12 dp of travel) and is skipped entirely when the phone's
 * "Remove animations" / animator scale is 0.
 */
object Motion {
    /** Material "standard" easing: quick start, soft landing. */
    val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
    /** Things leaving: accelerate out. */
    val EXIT = PathInterpolator(0.3f, 0f, 1f, 1f)

    const val SHORT = Tokens.Motion.SHORT
    const val MEDIUM = Tokens.Motion.MEDIUM
    const val STAGGER = Tokens.Motion.STAGGER
    /** Nothing in Skynet's own UI animates longer than this (FR-44). */
    const val MAX = Tokens.Motion.MAX

    /**
     * False when the user turned animations off in Settings (accessibility / battery saver).
     * Read at most every 2 s (a Settings read is a binder call; this is asked on every enter()).
     */
    fun enabled(ctx: Context): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - checkedAt > 2_000 || checkedAt == 0L) {
            cached = runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }
                .getOrDefault(1f) > 0f
            checkedAt = now
        }
        return cached
    }
    @Volatile private var cached = true
    @Volatile private var checkedAt = 0L
}

/** Fade in while rising a few dp. Use for cards, rows, overlays appearing. */
fun View.enter(delayMs: Long = 0, riseDp: Int = Tokens.Motion.RISE_DP, durationMs: Long = Motion.MEDIUM) {
    animate().cancel()
    if (!Motion.enabled(context)) { alpha = 1f; translationY = 0f; visibility = View.VISIBLE; return }
    alpha = 0f
    translationY = Neo.dp(context, riseDp).toFloat()
    visibility = View.VISIBLE
    animate().alpha(1f).translationY(0f).setStartDelay(delayMs).setDuration(durationMs)
        .setInterpolator(Motion.EASE).withLayer().start()
}

/** Fade out while sinking slightly, then [after] (e.g. remove the view). */
fun View.exit(sinkDp: Int = 6, durationMs: Long = Motion.SHORT, after: () -> Unit = {}) {
    animate().cancel()
    if (!Motion.enabled(context)) { alpha = 0f; after(); return }
    animate().alpha(0f).translationY(Neo.dp(context, sinkDp).toFloat()).setStartDelay(0).setDuration(durationMs)
        .setInterpolator(Motion.EXIT).withLayer().withEndAction(after).start()
}

/** Children of this group enter one after another (a gentle cascade). */
fun ViewGroup.enterChildren(startDelayMs: Long = 0, maxStaggered: Int = 8) {
    for (i in 0 until childCount) {
        getChildAt(i).enter(delayMs = startDelayMs + Motion.STAGGER * minOf(i, maxStaggered))
    }
}

/** A small "landed" pop for check marks and confirmations. */
fun View.pop() {
    if (!Motion.enabled(context)) return
    scaleX = 0.6f; scaleY = 0.6f; alpha = 0f
    animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(Motion.MEDIUM)
        .setInterpolator(OvershootInterpolator(2f)).start()
}

/**
 * Slow "breathing" opacity for something that's working (a status dot, the agent's orb).
 * Returns the animator so the caller can [Animator.cancel] it; cancel restores full opacity.
 */
fun View.breathe(min: Float = 0.45f, periodMs: Long = 1400): Animator? {
    if (!Motion.enabled(context)) return null
    val a = ObjectAnimator.ofFloat(this, View.ALPHA, 1f, min).apply {
        duration = periodMs / 2
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        interpolator = Motion.EASE
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) { alpha = 1f }
        })
    }
    a.start()
    return a
}

/** Smoothly animate size/position changes when children are added, removed or resized. */
fun ViewGroup.smoothLayout() {
    if (!Motion.enabled(context)) return
    layoutTransition = LayoutTransition().apply {
        enableTransitionType(LayoutTransition.CHANGING)
        setDuration(Motion.MEDIUM)
        setInterpolator(LayoutTransition.CHANGING, Motion.EASE)
        setInterpolator(LayoutTransition.CHANGE_APPEARING, Motion.EASE)
        setInterpolator(LayoutTransition.CHANGE_DISAPPEARING, Motion.EASE)
        setInterpolator(LayoutTransition.APPEARING, Motion.EASE)
        setInterpolator(LayoutTransition.DISAPPEARING, Motion.EXIT)
    }
}

/** Swap [old] for [new] in place with a quick crossfade (tabs, status text). */
fun crossfade(old: View?, new: View) {
    old?.exit(sinkDp = 0, durationMs = Motion.SHORT) { old.visibility = View.GONE }
    new.enter(delayMs = if (old != null) Motion.SHORT / 2 else 0, riseDp = 6)
}
