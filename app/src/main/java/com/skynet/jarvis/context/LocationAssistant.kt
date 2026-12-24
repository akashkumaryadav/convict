/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Event
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.core.PendingActions
import com.skynet.jarvis.events.NotificationActionReceiver
import com.skynet.jarvis.rules.Trigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * "Leaving home — turn on location for place triggers?" and, once you're back, turning it off
 * again. Rules:
 *  - Only asks when location is off AND something actually needs it (a place rule, or a saved
 *    place with a UPI ID for "pay here") AND background location is granted.
 *  - Remembers that Skynet turned it on ([com.skynet.jarvis.core.Prefs.skynetLocationOn]); only
 *    then does it turn it off at home (after 2 minutes, and not while a navigation app is open).
 *  - Never switches off location that you turned on yourself — at most a once-a-day suggestion.
 *  - Every toggle goes to the access log (Location) and Debug log (POWER).
 */
class LocationAssistant(private val ctx: Context, private val armMotion: (Boolean) -> Unit, private val hasMotionSensor: Boolean) {
    private val tracker = PresenceTracker()
    private val main = Handler(Looper.getMainLooper())
    private val prefs get() = JarvisApp.graph.prefs
    private val scope get() = JarvisApp.graph.scope
    private var snoozed = false          // "Not now" → don't ask again until you've been home
    private var arrivalChecks = 0

    val presence get() = tracker.state

    init {
        // Note when a real geofence says "home", so arrival-by-Wi-Fi doesn't fire it twice. (Once per process.)
        if (subscribed.compareAndSet(false, true)) JarvisApp.graph.events.subscribe {
            if (it is Event.PlaceEntered && it.place == HOME_PLACE) lastHomePlaceEvent = System.currentTimeMillis()
        }
    }

    fun onSituation(old: Situation?, s: Situation) {
        val now = System.currentTimeMillis()
        if (s.home != Home.UNKNOWN && (old == null || old.home != s.home)) {
            handle(tracker.onHomeWifi(s.home == Home.AT_HOME, now))
        }
        if (old != null && old.carAudio != s.carAudio) {
            DebugLog.log("POWER", if (s.carAudio) "car audio connected (${s.btAudioName})" else "car audio disconnected")
            handle(tracker.onCar(s.carAudio, s.home == Home.AT_HOME, now))
        }
        if (old != null && old.locationOn != s.locationOn) onLocationChanged(s.locationOn)
        syncMotion()
    }

    fun onMotion() { handle(tracker.onMotion(System.currentTimeMillis())); syncMotion() }

    private fun syncMotion() {
        armMotion(tracker.wantsMotion)
        main.removeCallbacks(expiry)
        tracker.leavingDeadline()?.let { deadline ->
            // No motion sensor: treat 3 minutes away from home Wi-Fi as leaving.
            val at = if (hasMotionSensor) deadline else minOf(deadline, System.currentTimeMillis() + 3 * 60_000)
            main.postDelayed(expiry, (at - System.currentTimeMillis()).coerceAtLeast(1_000))
        }
    }

    private val expiry = Runnable {
        if (!hasMotionSensor) onMotion() else { tracker.expire(System.currentTimeMillis()); syncMotion() }
    }

    private fun handle(change: PresenceTracker.Change?) {
        change?.let(PowerEngine::notePresence)
        when (change) {
            PresenceTracker.Change.LEFT_HOME -> { DebugLog.log("POWER", "left home"); scope.launch { askTurnOn() } }
            PresenceTracker.Change.ARRIVED_HOME -> { DebugLog.log("POWER", "arrived home"); snoozed = false; onArrived() }
            null -> Unit
        }
    }

    // ── leaving ──

    private suspend fun needs(): List<String> {
        val g = JarvisApp.graph
        val now = System.currentTimeMillis()
        val rules = g.ruleStore.all().filter { (it.expiresAt ?: Long.MAX_VALUE) > now }
            .mapNotNull { (it.trigger as? Trigger.PlaceEnter)?.place }
        val pay = g.places.all().filter { it.upiId != null }.map { it.name }
        return (rules + pay).distinct()
    }

    private suspend fun askTurnOn() {
        if (!prefs.locationAssistant || snoozed || LocationControl.isOn(ctx)) return
        PowerEngine.plan.value.decision(Capability.LOCATION_ASSISTANT).takeIf { it.mode == CapMode.PAUSED }?.let {
            DebugLog.log("POWER", "leaving home: not asking — ${it.en}"); return
        }
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            DebugLog.log("POWER", "leaving home: background location not granted, not asking"); return
        }
        val needs = needs()
        if (needs.isEmpty()) { DebugLog.log("POWER", "leaving home: location off, nothing needs it — leaving it off"); return }
        val what = needs.take(3).joinToString(", ") + if (needs.size > 3) "…" else ""
        withContext(Dispatchers.Main) { notifyTurnOn(what) }
    }

    private fun notifyTurnOn(what: String) {
        prefs.locationSuggestedAt = System.currentTimeMillis()
        val turnOn: PendingIntent = if (LocationControl.canControl(ctx)) {
            receiverIntent(PendingActions.add { turnOn("leaving home — for $what") })
        } else {
            PendingIntent.getActivity(ctx, ID_PROMPT, LocationControl.settingsIntent(), PendingIntent.FLAG_IMMUTABLE)
        }
        val notNow = receiverIntent(PendingActions.add {
            snoozed = true
            DebugLog.log("POWER", "location prompt: not now (won't ask until you're home again)")
        })
        nm().notify(ID_PROMPT, Notification.Builder(ctx, Notifications.CH_ALERTS)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Leaving home — turn on location?")
            .setContentText("For place triggers: $what. Skynet will turn it off again when you're back.")
            .setStyle(Notification.BigTextStyle().bigText("For place triggers: $what. " +
                if (LocationControl.canControl(ctx)) "Skynet will turn it off again when you're back home."
                else "Turn it on in the next screen; Skynet will remind you to turn it off at home."))
            .addAction(Notification.Action.Builder(null, "Turn on", turnOn).build())
            .addAction(Notification.Action.Builder(null, "Not now", notNow).build())
            .setAutoCancel(true)
            .setTimeoutAfter(30 * 60_000L)
            .build())
        DebugLog.log("POWER", "asked: turn on location for $what")
    }

    private suspend fun turnOn(why: String) {
        prefs.skynetLocationOn = true // set first: the mode-change broadcast must see it as ours
        val ok = withContext(Dispatchers.IO) { LocationControl.set(ctx, true, why) }
        if (!ok) {
            prefs.skynetLocationOn = false
            prefs.locationSuggestedAt = System.currentTimeMillis()
            // Activities can't be started from a notification button's receiver: hand over a tappable one.
            withContext(Dispatchers.Main) {
                nm().notify(ID_PROMPT, Notification.Builder(ctx, Notifications.CH_ALERTS)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle("Couldn't switch location on")
                    .setContentText("Tap to turn it on in Settings.")
                    .setContentIntent(PendingIntent.getActivity(ctx, ID_PROMPT, LocationControl.settingsIntent(), PendingIntent.FLAG_IMMUTABLE))
                    .setAutoCancel(true)
                    .build())
            }
        }
    }

    // ── location changed (by anyone) ──

    private fun onLocationChanged(on: Boolean) {
        if (on) {
            nm().cancel(ID_PROMPT)
            val fromPrompt = System.currentTimeMillis() - prefs.locationSuggestedAt < 30 * 60_000L
            if (!prefs.skynetLocationOn && fromPrompt) {
                prefs.skynetLocationOn = true
                Audit.record(Category.LOCATION, "You turned location ON from Skynet's prompt", dedupeMs = 0)
            }
            DebugLog.log("POWER", "location ON" + if (prefs.skynetLocationOn) " (Skynet's — will turn off at home)" else " (yours — Skynet won't touch it)")
        } else {
            if (prefs.skynetLocationOn) DebugLog.log("POWER", "location OFF")
            prefs.skynetLocationOn = false
            prefs.locationSuggestedAt = 0
            nm().cancel(ID_HOME)
        }
    }

    // ── arriving ──

    private fun onArrived() {
        maybeFireHomePlace()
        arrivalChecks = 0
        main.removeCallbacks(arrivalCheck)
        main.postDelayed(arrivalCheck, 2 * 60_000L) // Wi-Fi can flap at the door; geofence may still be settling
    }

    private val arrivalCheck = Runnable { scope.launch { checkAtHome() } }

    private suspend fun checkAtHome() {
        if (tracker.state != PresenceTracker.State.AT_HOME || !LocationControl.isOn(ctx)) return
        val fg = JarvisAccessibilityService.instance?.foregroundPackage?.ifBlank { null }
        val navigating = fg != null && isNavigation(fg)
        if (navigating || (fg == null && arrivalChecks < 6)) {
            // Navigating (or can't tell which app is open): look again in 5 minutes, for up to half an hour.
            if (++arrivalChecks <= 6) main.postDelayed(arrivalCheck, 5 * 60_000L)
            DebugLog.log("POWER", "home, location on — waiting (${fg?.let { "navigation app open: $it" } ?: "foreground app unknown"})")
            return
        }
        if (prefs.skynetLocationOn) {
            if (withContext(Dispatchers.IO) { LocationControl.set(ctx, false, "back home — nothing needs it") }) {
                prefs.skynetLocationOn = false
            } else withContext(Dispatchers.Main) {
                notifyHome("You're home. Location is still on from your trip — turn it off to save battery?")
            }
        } else if (prefs.locationSuggestOff && prefs.once("loc_off_hint_${LocalDate.now()}")) {
            withContext(Dispatchers.Main) {
                notifyHome("You're home and location is on. Nothing in Skynet needs it here — turn it off to save battery?")
            }
        }
    }

    private fun notifyHome(text: String) {
        val action: PendingIntent = if (LocationControl.canControl(ctx)) {
            receiverIntent(PendingActions.add {
                withContext(Dispatchers.IO) { LocationControl.set(ctx, false, "you tapped Turn off (at home)") }
            }, ID_HOME)
        } else PendingIntent.getActivity(ctx, ID_HOME, LocationControl.settingsIntent(), PendingIntent.FLAG_IMMUTABLE)
        nm().notify(ID_HOME, Notification.Builder(ctx, Notifications.CH_ALERTS)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Skynet · battery")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .addAction(Notification.Action.Builder(null, "Turn off", action).build())
            .setAutoCancel(true)
            .setTimeoutAfter(60 * 60_000L)
            .build())
        DebugLog.log("POWER", "suggested turning location off at home")
    }

    /** Home Wi-Fi is also a perfectly good "arrived home" signal for a saved place called "home". */
    private fun maybeFireHomePlace() = scope.launch {
        val g = JarvisApp.graph
        if (System.currentTimeMillis() - lastHomePlaceEvent < 15 * 60_000L) return@launch
        if (g.places.find(HOME_PLACE)?.name != HOME_PLACE) return@launch
        DebugLog.log("POWER", "home Wi-Fi → place \"home\" entered")
        g.events.dispatch(Event.PlaceEntered(HOME_PLACE))
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        armMotion(false)
    }

    private fun receiverIntent(pendingId: Int, notifId: Int = ID_PROMPT): PendingIntent = PendingIntent.getBroadcast(
        ctx, pendingId,
        Intent(ctx, NotificationActionReceiver::class.java)
            .putExtra(NotificationActionReceiver.EXTRA_PENDING_ID, pendingId)
            .putExtra(NotificationActionReceiver.EXTRA_NOTIF_ID, notifId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun nm() = ctx.getSystemService(NotificationManager::class.java)

    companion object {
        const val ID_PROMPT = 40
        const val ID_HOME = 41
        const val HOME_PLACE = "home"
        private val subscribed = java.util.concurrent.atomic.AtomicBoolean(false)
        @Volatile private var lastHomePlaceEvent = 0L
        private val NAV = Regex("maps|waze|navigat|osmand|sygic|gearhead|mapmyindia|mappls|ubercab|olacabs|rapido|here\\.app", RegexOption.IGNORE_CASE)

        /** Pure: is this foreground package a navigation / ride app that needs location? */
        fun isNavigation(pkg: String) = NAV.containsMatchIn(pkg)
    }
}
