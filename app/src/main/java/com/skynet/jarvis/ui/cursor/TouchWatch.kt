/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.agent.TaskOverlay
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.exec.SelfTouches

/**
 * FR-32 "touch to take over": notices that YOU touched the screen while an agent session runs.
 *
 * How: a 1×1 px, transparent accessibility-overlay window with FLAG_WATCH_OUTSIDE_TOUCH (+
 * NOT_TOUCH_MODAL, NOT_FOCUSABLE). Android sends it one ACTION_OUTSIDE for every touch that starts
 * anywhere else, and the touch itself still goes to the app below — normal touch is untouched. It
 * exists only while a session runs ([arm] / [disarm] from the session hooks).
 *
 * Not used: the accessibility event TYPE_TOUCH_INTERACTION_START, which Android only sends in
 * touch-exploration mode (TalkBack-style) — turning that on would change how every touch works.
 *
 * Exclusions: Skynet's own dispatched taps/swipes ([own], marked by the accessibility service);
 * touches on Skynet's own task card (same app, so the event carries real coordinates — the
 * Resume / Stop / Cancel buttons must not count). Touches on other apps' windows arrive with
 * coordinates zeroed by Android, which is fine: any of them is the user's.
 */
object TouchWatch {
    /** Skynet's own synthetic touches (the accessibility service marks each dispatch). */
    val own = SelfTouches(SystemClock::uptimeMillis)

    private var view: View? = null
    private var wm: WindowManager? = null

    val armed: Boolean get() = view != null

    /** Main thread. [onTouch] runs on the main thread for each touch by the user. */
    @SuppressLint("ClickableViewAccessibility")
    fun arm(onTouch: () -> Unit) {
        if (view != null) return
        val svc = JarvisAccessibilityService.instance ?: return
        val w = svc.getSystemService(WindowManager::class.java) ?: return
        val v = Watcher(svc) {
            if (own.isUser()) onTouch() else DebugLog.log("TAKEOVER", "ignored our own synthetic touch")
        }
        val p = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; title = "Skynet touch watch"; windowAnimations = 0 }
        runCatching { w.addView(v, p); view = v; wm = w }
            .onFailure { DebugLog.log("TAKEOVER", "touch watch failed: ${it.message}") }
    }

    fun disarm() {
        val v = view ?: return
        view = null
        runCatching { wm?.removeViewImmediate(v) }
        wm = null
    }

    private class Watcher(ctx: Context, private val onOutside: () -> Unit) : View(ctx) {
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                val onOwnCard = (e.rawX != 0f || e.rawY != 0f) && TaskOverlay.covers(e.rawX, e.rawY)
                if (!onOwnCard) onOutside()
            }
            return false
        }
    }
}
