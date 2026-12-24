/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.events

import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.util.Log
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.skynet.jarvis.actions.Upi
import com.skynet.jarvis.context.PowerEngine
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.Resources
import com.skynet.jarvis.data.PlaceDao
import com.skynet.jarvis.data.PlaceEntity
import kotlinx.coroutines.tasks.await

/** Saved places ("regular shop", "office", "home") + geofences that fire PlaceEntered. */
class Places(private val ctx: Context, private val dao: PlaceDao) {
    private val fused = LocationServices.getFusedLocationProviderClient(ctx)
    private val geo = LocationServices.getGeofencingClient(ctx)

    private fun key(name: String) = name.lowercase().trim().removePrefix("my ").trim()

    @SuppressLint("MissingPermission")
    suspend fun current(): Location? {
        // FR-25: a one-shot fix, registered while it runs; cancelled if Skynet is stopped meanwhile.
        val cancel = com.google.android.gms.tasks.CancellationTokenSource()
        val token = Resources.acquire(ResKind.LOCATION, "current location") { cancel.cancel() }
        return try {
            runCatching { fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cancel.token).await() }.getOrNull()
        } finally {
            Resources.release(token)
        }
    }

    suspend fun saveHere(name: String, upiId: String?, payeeName: String?): PlaceEntity? {
        Audit.record(Category.LOCATION, "Read current location", "to save place \"$name\"", dedupeMs = 0)
        val loc = current() ?: return null
        val p = PlaceEntity(key(name), loc.latitude, loc.longitude, 75f,
            upiId?.trim()?.ifBlank { null }, payeeName?.trim()?.ifBlank { null })
        dao.upsert(p)
        registerAll()
        return p
    }

    suspend fun all() = dao.all()
    suspend fun delete(name: String) { dao.delete(key(name)); registerAll() }
    suspend fun names(): String = dao.all().joinToString(", ") { it.name }

    suspend fun find(name: String): PlaceEntity? {
        val k = key(name)
        return dao.get(k) ?: dao.all().firstOrNull { k.contains(it.name) || it.name.contains(k) }
    }

    suspend fun nearest(maxMeters: Float = 250f): PlaceEntity? {
        val here = current() ?: return null
        return dao.all()
            .map { p -> p to FloatArray(1).also { Location.distanceBetween(here.latitude, here.longitude, p.lat, p.lng, it) }[0] }
            .filter { it.second <= maxMeters }
            .minByOrNull { it.second }?.first
    }

    @SuppressLint("MissingPermission")
    suspend fun registerAll() {
        val granted = ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return
        runCatching {
            geo.removeGeofences(pendingIntent()).await()
            val all = dao.all()
            // Battery: only with saved places, location on, and not while at home (context.PowerPolicy.geofences).
            val (wanted, why) = PowerEngine.geofencesWanted(ctx, all.isNotEmpty())
            if (!wanted) {
                PowerEngine.onGeofences(all.size, 0)
                if (all.isNotEmpty()) DebugLog.log("POWER", "geofences off: $why")
                return
            }
            val request = GeofencingRequest.Builder()
                .setInitialTrigger(0) // don't fire for places you're already at
                .addGeofences(all.map {
                    Geofence.Builder()
                        .setRequestId(it.name)
                        .setCircularRegion(it.lat, it.lng, it.radiusM)
                        .setExpirationDuration(Geofence.NEVER_EXPIRE)
                        .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                        .build()
                })
                .build()
            geo.addGeofences(request, pendingIntent()).await()
            PowerEngine.onGeofences(all.size, all.size)
            DebugLog.log("POWER", "geofences on: ${all.size} place(s)")
        }.onFailure { Log.w("Skynet", "geofence registration failed", it) }
    }

    /** Proactive: arriving at a place with a UPI ID → one-tap "Pay" notification. */
    suspend fun onEntered(name: String) {
        Audit.record(Category.LOCATION, "Arrived at a saved place", name, dedupeMs = 0)
        val p = dao.get(name) ?: return
        val upi = p.upiId ?: return
        val prefs = JarvisApp.graph.prefs
        val pi = PendingIntent.getActivity(
            ctx, name.hashCode(), Upi.intent(prefs, upi, p.payeeName ?: p.name, null),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        ctx.getSystemService(NotificationManager::class.java).notify(
            name.hashCode(),
            Notification.Builder(ctx, Notifications.CH_ALERTS)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("At ${p.name}")
                .setContentText("Tap to pay ${p.payeeName ?: p.name}, or say \"Convict, pay 200 here\".")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setTimeoutAfter(30 * 60_000L)
                .build()
        )
    }

    private fun pendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        ctx, 7, Intent(ctx, GeofenceReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE // geofencing fills in extras
    )
}
