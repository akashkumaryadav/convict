/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.agent

import android.app.KeyguardManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.ui.neo.Motion
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.exit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

/**
 * Lock-screen panel: shown over the keyguard when the wake word / Talk fires on a locked phone.
 * The same task card (listening waveform, transcript, steps, reply, your-turn buttons) at the bottom
 * of a dimmed lock screen. Quick requests run here; sensitive ones ask for an unlock through
 * [requestUnlock] (see [LockScreen]). Dismisses itself when the conversation is over, when the
 * screen goes off, after a successful unlock, and in any case after [MAX_LIFETIME_MS].
 */
class LockPanelActivity : ComponentActivity() {
    private lateinit var card: TaskCardView
    private val main = Handler(Looper.getMainLooper())
    private var closing = false
    private var unlocking = false
    private val autoClose = Runnable { close() }
    private val hardCap = Runnable { DebugLog.log("LOCK", "panel lifetime cap"); close() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setDimAmount(0.45f)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)

        val root = FrameLayout(this)
        // Tap outside the card: hide the panel (the conversation itself carries on by voice).
        root.setOnClickListener { if (!unlocking) close() }
        card = TaskCardView(this, panel = true, onDismiss = ::close,
            onAnswer = { id, yes -> TaskTracker.shared.resolve(id, yes) })
        card.isClickable = true // touches on the card never fall through to "tap outside"
        val m = Neo.dp(this, 12)
        root.addView(card, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(m, m, m, m)
        })
        root.setOnApplyWindowInsetsListener { v, insets ->
            val nav = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            v.setPadding(0, 0, 0, nav)
            insets
        }
        setContentView(root)
        card.alpha = 0f
        card.post { card.enter(riseDp = 12) }

        current = this
        visible = true
        TaskOverlay.refresh() // the panel replaces the floating card while it is up
        getSystemService(android.app.NotificationManager::class.java)?.cancel(Notifications.ID_LOCK_LAUNCH)
        main.postDelayed(hardCap, MAX_LIFETIME_MS)
        created.complete(this)

        // A result from before the panel opened is not this conversation's: don't flash it.
        val stale = TaskTracker.shared.current?.takeIf { it.phase.terminal }?.id
        lifecycleScope.launch {
            TaskTracker.shared.state.collect { s ->
                s.task?.takeUnless { it.id == stale }?.let(card::bind)
                main.removeCallbacks(autoClose)
                val t = s.task
                when {
                    unlocking -> Unit
                    t?.phase == Phase.YOUR_TURN || t?.phase == Phase.WORKING -> Unit
                    !s.sessionActive && t == null -> main.postDelayed(autoClose, 600)
                    !s.sessionActive && t != null && (t.phase.terminal || t.phase == Phase.LISTENING) ->
                        main.postDelayed(autoClose, TaskOverlay.COLLAPSE_MS)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed.complete(Unit)
    }

    /**
     * Shows the keyguard's unlock prompt. True only after a successful unlock; false if the user
     * backed out or it failed. The panel closes after a successful unlock (the floating card takes over).
     */
    suspend fun requestUnlock(): Boolean {
        resumed.await()
        val km = getSystemService(KeyguardManager::class.java) ?: return false
        if (!km.isKeyguardLocked) return true
        val result = CompletableDeferred<Boolean>()
        unlocking = true
        main.post {
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { result.complete(true) }
                override fun onDismissCancelled() { result.complete(false) }
                override fun onDismissError() { result.complete(false) }
            })
        }
        val ok = try { result.await() } finally { unlocking = false }
        DebugLog.log("LOCK", "unlock ${if (ok) "succeeded" else "cancelled"}")
        if (ok) main.post { close() }
        return ok
    }

    override fun onStop() {
        super.onStop()
        // Screen off or the user moved on: never linger on the lock screen.
        if (!unlocking && !isChangingConfigurations) close(animate = false)
    }

    private fun close(animate: Boolean = true) {
        if (closing) return
        closing = true
        main.removeCallbacks(autoClose)
        main.removeCallbacks(hardCap)
        if (current === this) { current = null; visible = false }
        TaskOverlay.refresh()
        if (!animate || !Motion.enabled(this)) { finish(); noTransition(); return }
        card.stopAnimations()
        card.exit(sinkDp = 12, durationMs = Motion.MEDIUM) { finish(); noTransition() }
    }

    @Suppress("DEPRECATION")
    private fun noTransition() = overridePendingTransition(0, 0)

    override fun onDestroy() {
        main.removeCallbacks(autoClose)
        main.removeCallbacks(hardCap)
        if (current === this) { current = null; visible = false; TaskOverlay.refresh() }
        super.onDestroy()
    }

    private val resumed = CompletableDeferred<Unit>()

    companion object {
        /** Never stays on top of the lock screen longer than this. */
        const val MAX_LIFETIME_MS = 120_000L

        @Volatile var current: LockPanelActivity? = null
            private set
        /** True while the panel is up (the floating overlay card stays hidden meanwhile). */
        @Volatile var visible = false
            private set

        /** Completed by the next panel that opens (LockScreen waits on it to ask for an unlock). */
        @Volatile var created = CompletableDeferred<LockPanelActivity>()
            internal set
    }
}
