/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.events

import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.skynet.jarvis.core.Event
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.core.PendingActions
import com.skynet.jarvis.core.dispatchAsync

/** Bank SMS → spending ledger (and SMS rules). */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        val from = parts.firstOrNull()?.originatingAddress.orEmpty()
        val body = parts.joinToString("") { it.messageBody.orEmpty() }
        Audit.record(Category.SMS, "Read an incoming SMS", "from $from")
        dispatchAsync {
            finance.ingest(body, "sms:$from")
            events.dispatch(Event.SmsReceived(from, body))
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_RULE_ID) ?: return
        com.skynet.jarvis.core.Power.count(com.skynet.jarvis.core.PowerFeature.SUGGESTIONS) // a routine's alarm woke Skynet
        dispatchAsync { events.dispatch(Event.TimeFired(id)) }
    }

    companion object { const val EXTRA_RULE_ID = "rule_id" }
}

class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ev = GeofencingEvent.fromIntent(intent) ?: return
        com.skynet.jarvis.core.Power.count(com.skynet.jarvis.core.PowerFeature.LOCATION)
        if (ev.hasError() || ev.geofenceTransition != Geofence.GEOFENCE_TRANSITION_ENTER) return
        val names = ev.triggeringGeofences.orEmpty().map { it.requestId }
        dispatchAsync { names.forEach { events.dispatch(Event.PlaceEntered(it)) } }
    }
}

/** Runs a queued [PendingActions] item when you tap its notification button. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(EXTRA_PENDING_ID, -1)
        Notifications.cancel(context, intent.getIntExtra(EXTRA_NOTIF_ID, -1))
        if (intent.getBooleanExtra(EXTRA_A11Y_RETURN, false)) { com.skynet.jarvis.safety.BankingMode.returnFromNotice(context); return }
        val job = PendingActions.take(id) ?: run {
            Notifications.info(context, "That action expired (Skynet restarted). Ask again.")
            return
        }
        dispatchAsync { job() }
    }

    companion object {
        const val EXTRA_PENDING_ID = "pending_id"
        const val EXTRA_NOTIF_ID = "notif_id"
        /** Banking mode's "Turn back on" (core/Notifications.bankingPaused). */
        const val EXTRA_A11Y_RETURN = "a11y_return"
    }
}

/**
 * Android 14+ forbids starting a microphone foreground service from boot,
 * so we restore alarms/geofences and ask you to tap once to start listening.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        dispatchAsync {
            ruleControl.rescheduleAll() // active time rules only: paused ones stay silent
            places.registerAll()
            com.skynet.jarvis.suggest.SuggestionEngine.refresh("boot") // re-arms the suggestion alarm
            Notifications.info(app, "Tap to start listening for \"Convict\".")
        }
    }
}
