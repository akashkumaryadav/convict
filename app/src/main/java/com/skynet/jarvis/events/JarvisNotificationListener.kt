/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.events

import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.skynet.jarvis.core.Event
import com.skynet.jarvis.core.JarvisApp
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

object MessagingApps {
    private val byName = mapOf(
        "whatsapp" to setOf("com.whatsapp", "com.whatsapp.w4b"),
        "sms" to setOf("com.samsung.android.messaging", "com.google.android.apps.messaging"),
        "telegram" to setOf("org.telegram.messenger"),
        "instagram" to setOf("com.instagram.android"),
    )
    val all: Set<String> = byName.values.flatten().toSet()

    fun matches(app: String, pkg: String): Boolean =
        if (app == "any") pkg in all else pkg in (byName[app.lowercase()] ?: setOf(app))
}

object PaymentApps {
    /** UPI / bank apps whose notifications we parse for the spending ledger. Add your bank's app here. */
    val all = setOf(
        "com.google.android.apps.nbu.paisa.user", // GPay
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp",                     // BHIM
        "com.dreamplug.androidapp",               // CRED
        "com.snapwork.hdfc", "com.csam.icici.bank.imobile", "com.sbi.lotusintouch", "com.axis.mobile",
    )
}

/** Latest Reply (RemoteInput) action per conversation, so rules can answer without opening the app. */
object ReplyCache {
    private data class Entry(val action: Notification.Action, val sender: String, val at: Long)
    private val byKey = ConcurrentHashMap<String, Entry>()

    fun put(key: String, sender: String, action: Notification.Action) {
        val now = System.currentTimeMillis()
        byKey.entries.removeIf { now - it.value.at > 60 * 60_000 }
        byKey[key] = Entry(action, sender, now)
    }

    fun find(key: String?, sender: String?): Notification.Action? =
        key?.let { byKey[it]?.action }
            ?: sender?.let { s -> byKey.values.filter { it.sender == s }.maxByOrNull { it.at }?.action }

    fun send(ctx: Context, action: Notification.Action, text: String) {
        val inputs = action.remoteInputs ?: error("no remote input")
        val intent = Intent()
        val results = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } }
        RemoteInput.addResultsToIntent(inputs, intent, results)
        try {
            action.actionIntent.send(ctx, 0, intent)
        } catch (e: PendingIntent.CanceledException) {
            error("the message notification was dismissed")
        }
    }
}

/** Sees every notification: WhatsApp/SMS messages (→ rules) and UPI/bank alerts (→ ledger). */
class JarvisNotificationListener : NotificationListenerService() {

    private fun appName(pkg: String) = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private val recent = ConcurrentHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()

        // Messaging apps re-post the same notification as it updates; skip exact repeats.
        val sig = "${sbn.key}|$text"
        val now = System.currentTimeMillis()
        recent.entries.removeIf { now - it.value > 10 * 60_000 }
        if (recent.putIfAbsent(sig, now) != null) return

        val graph = JarvisApp.graph
        when (sbn.packageName) {
            in MessagingApps.all -> {
                Audit.record(Category.NOTIFICATIONS, "Read a message notification", "${appName(sbn.packageName)} · from $title")
                n.actions?.firstOrNull { it.remoteInputs?.isNotEmpty() == true }
                    ?.let { ReplyCache.put(sbn.key, title, it) }
                graph.events.emit(Event.NotificationPosted(sbn.packageName, title, text, sbn.key))
            }
            in PaymentApps.all -> graph.scope.launch {
                Audit.record(Category.NOTIFICATIONS, "Read a payment notification", appName(sbn.packageName)); graph.finance.ingest("$title. $text", sbn.packageName) }
        }
    }
}
