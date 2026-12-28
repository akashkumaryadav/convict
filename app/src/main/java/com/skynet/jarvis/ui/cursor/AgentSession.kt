/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.Resources
import com.skynet.jarvis.exec.Coordinator
import com.skynet.jarvis.exec.SessionEnd
import com.skynet.jarvis.exec.SessionHooks

/**
 * The phone side of an agent session (FR-32, FR-33): while the Coordinator drives the screen,
 * the [TouchWatch] is armed and an ACTION_SCREEN_OFF receiver is registered — both only for the
 * session (zero idle cost). The pair is one OVERLAY handle in [Resources], so a stop or the kill
 * switch tears it down too. Screen off (which also locks) ends the session.
 */
class AgentSession(private val ctx: Context, private val coordinator: () -> Coordinator) : SessionHooks {
    private val main = Handler(Looper.getMainLooper())
    private val slot = Resources.slot(ResKind.OVERLAY, "Agent session (touch watch, screen-off)")
    private var receiver: BroadcastReceiver? = null

    override fun started() {
        main.post {
            TouchWatch.arm {
                if (coordinator().takeover()) DebugLog.log("TAKEOVER", "you touched the screen: agent paused")
            }
            if (receiver == null) {
                val r = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, i: Intent) {
                        if (i.action == Intent.ACTION_SCREEN_OFF && coordinator().endSession(SessionEnd.SCREEN_OFF)) {
                            DebugLog.log("SESSION", "screen off: agent session ended")
                        }
                    }
                }
                ContextCompat.registerReceiver(ctx, r, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
                receiver = r
            }
            slot.acquire(task = TASK) { main.post { teardown() } }
        }
    }

    override fun ended() {
        main.post { teardown(); slot.release() }
    }

    private fun teardown() {
        TouchWatch.disarm()
        receiver?.let { runCatching { ctx.unregisterReceiver(it) } }
        receiver = null
    }

    companion object {
        const val TASK = "agent"
    }
}
