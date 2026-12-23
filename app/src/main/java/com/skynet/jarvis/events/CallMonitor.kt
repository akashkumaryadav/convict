/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.events

import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import android.content.Context
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import com.skynet.jarvis.core.Event
import com.skynet.jarvis.core.EventBus

/**
 * Emits CallStarted / CallEnded. A missed call (RINGING → IDLE) does NOT count as "call ended".
 * Also tells the voice service to release the mic during calls.
 */
class CallMonitor(
    private val ctx: Context,
    private val events: EventBus,
    private val onInCallChanged: (Boolean) -> Unit,
) {
    private val tm = ctx.getSystemService(TelephonyManager::class.java)
    @Volatile var inCall = false
        private set
    private var wasOffHook = false

    private val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            when (state) {
                TelephonyManager.CALL_STATE_RINGING -> setInCall(true)
                TelephonyManager.CALL_STATE_OFFHOOK -> {
                    if (!wasOffHook) events.emit(Event.CallStarted)
                    wasOffHook = true
                    setInCall(true)
                }
                TelephonyManager.CALL_STATE_IDLE -> {
                    if (wasOffHook) { events.emit(Event.CallEnded); Audit.record(Category.PHONE, "Saw a call end", dedupeMs = 0) }
                    wasOffHook = false
                    setInCall(false)
                }
            }
        }
    }

    private fun setInCall(v: Boolean) {
        if (inCall != v) {
            inCall = v
            onInCallChanged(v)
        }
    }

    fun start() {
        try {
            tm.registerTelephonyCallback(ctx.mainExecutor, callback)
        } catch (e: SecurityException) {
            Log.w("Skynet", "READ_PHONE_STATE not granted; call triggers disabled", e)
        }
    }

    fun stop() = runCatching { tm.unregisterTelephonyCallback(callback) }
}
