/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.LocationManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.Resources
import java.net.Inet4Address
import java.net.Inet6Address

/**
 * Collects cheap, event-driven signals into a [Situation]. No polling, no GPS:
 *  - screen on/off/unlock, power connected/disconnected, location mode: broadcasts
 *  - headphones / car Bluetooth: AudioDeviceCallback (no Bluetooth permission needed)
 *  - Wi-Fi: NetworkCallback + LinkProperties → [WifiFingerprint] (works with location off)
 *  - movement: TYPE_SIGNIFICANT_MOTION, a one-shot hardware trigger sensor, armed only while
 *    confirming that you're leaving home
 *  - face down: accelerometer, batched, only while gesture mode runs with the screen on
 *  - battery saver and battery low/okay: broadcasts (FR-26)
 *
 * Both sensors are sticky SENSOR handles in [Resources] while registered (FR-25).
 *
 * Everything runs on the main thread.
 */
class SituationEngine(
    private val ctx: Context,
    private val homes: () -> List<WifiFingerprint>,
    private val carNames: () -> Set<String>,
    private val onChange: (Situation) -> Unit,
    private val onUnlock: () -> Unit,
    private val onMotion: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val sensors = ctx.getSystemService(SensorManager::class.java)
    private val pm = ctx.getSystemService(PowerManager::class.java)
    private val motionHandle = Resources.slot(ResKind.SENSOR, "significant motion")
    private val accelHandle = Resources.slot(ResKind.SENSOR, "face-down accelerometer")
    private var started = false

    var situation = Situation()
        private set

    private fun update(f: (Situation) -> Situation) {
        val n = f(situation)
        if (n != situation) { situation = n; onChange(n) }
    }

    // ── broadcasts ──
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> update { it.copy(screenOn = true, screenOffSince = 0) }
                Intent.ACTION_SCREEN_OFF -> update { it.copy(screenOn = false, screenOffSince = System.currentTimeMillis(), faceDown = false) }
                Intent.ACTION_USER_PRESENT -> onUnlock()
                Intent.ACTION_POWER_CONNECTED -> update { it.copy(charging = true) }
                Intent.ACTION_POWER_DISCONNECTED -> update { it.copy(charging = false) }
                LocationManager.MODE_CHANGED_ACTION -> update { it.copy(locationOn = LocationControl.isOn(ctx)) }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> update { it.copy(powerSave = pm.isPowerSaveMode) }
                Intent.ACTION_BATTERY_LOW -> update { it.copy(batteryLow = true) }
                Intent.ACTION_BATTERY_OKAY -> update { it.copy(batteryLow = false) }
            }
            if (i.action == Intent.ACTION_SCREEN_ON || i.action == Intent.ACTION_SCREEN_OFF) syncFaceDown()
        }
    }

    // ── audio devices ──
    private val audioCb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = refreshAudio()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = refreshAudio()
    }

    fun refreshAudio() {
        val outs = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
        val bt = outs.firstOrNull { it.type in BT_TYPES }
        val btName = bt?.productName?.toString()?.trim()?.ifBlank { null }
        val car = btName != null && isCar(btName, carNames())
        val phones = outs.any { it.type in WIRED_TYPES } || (bt != null && !car)
        update { it.copy(headphones = phones, carAudio = car, btAudioName = btName) }
    }

    // ── Wi-Fi ──
    private val wifiNets = HashMap<Network, WifiFingerprint>()
    @Volatile var currentWifi: WifiFingerprint? = null
        private set
    private val netCb = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
            main.post { wifiNets[network] = fingerprint(lp); refreshWifi() }
        }
        override fun onLost(network: Network) {
            main.post { wifiNets.remove(network); refreshWifi() }
        }
    }

    fun refreshWifi() {
        val fps = wifiNets.values.filter { !it.isEmpty }
        currentWifi = fps.firstOrNull()
        val learned = homes()
        val home = when {
            learned.isEmpty() -> Home.UNKNOWN
            fps.any { WifiFingerprint.bestMatch(learned, it) >= 0 } -> Home.AT_HOME
            else -> Home.AWAY
        }
        update { it.copy(wifi = fps.isNotEmpty(), home = home) }
    }

    // ── significant motion (one-shot, re-armed on demand) ──
    private val motionSensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    val hasMotionSensor get() = motionSensor != null
    private var motionArmed = false
    private val motionCb = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            main.post { motionArmed = false; motionHandle.release(); DebugLog.log("POWER", "significant motion"); onMotion() }
        }
    }

    fun armMotion(on: Boolean) {
        val s = motionSensor ?: return
        if (on && !motionArmed && started) {
            motionArmed = runCatching { sensors.requestTriggerSensor(motionCb, s) }.getOrDefault(false)
            if (motionArmed) motionHandle.acquire(sticky = true) { main.post { armMotion(false) } }
        } else if (!on && motionArmed) {
            runCatching { sensors.cancelTriggerSensor(motionCb, s) }; motionArmed = false; motionHandle.release()
        }
    }

    // ── face down (only while gesture mode wants it, screen on) ──
    private var faceDownWanted = false
    private var accelOn = false
    private var downSince = 0L
    private val accel: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val accelCb = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val z = e.values[2]
            val now = System.currentTimeMillis()
            when {
                z < -7.5f -> { if (downSince == 0L) downSince = now; if (now - downSince > 1500) update { it.copy(faceDown = true) } }
                z > -5f -> { downSince = 0L; update { it.copy(faceDown = false) } }
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun watchFaceDown(on: Boolean) { faceDownWanted = on; syncFaceDown() }

    private fun syncFaceDown() {
        val want = started && faceDownWanted && situation.screenOn && accel != null
        if (want && !accelOn) {
            // ~5 Hz, batched up to 1 s: the sensor hub wakes the CPU about once a second at most.
            accelOn = sensors.registerListener(accelCb, accel, 200_000, 1_000_000, main)
            if (accelOn) accelHandle.acquire(sticky = true) { main.post { stopAccel() } }
        } else if (!want && accelOn) {
            stopAccel()
            update { it.copy(faceDown = false) }
        }
    }

    private fun stopAccel() {
        if (!accelOn) return
        sensors.unregisterListener(accelCb); accelOn = false; downSince = 0L
        accelHandle.release()
        update { it.copy(faceDown = false) }
    }

    fun start() {
        if (started) return
        started = true
        val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val pct = battery?.let { b ->
            val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) level * 100 / scale else null
        }
        situation = Situation(
            screenOn = pm.isInteractive,
            screenOffSince = if (pm.isInteractive) 0 else System.currentTimeMillis(),
            charging = plugged,
            locationOn = LocationControl.isOn(ctx),
            powerSave = pm.isPowerSaveMode,
            batteryLow = pct != null && pct <= LOW_BATTERY_PCT, // matches the system's ACTION_BATTERY_LOW level
        )
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(LocationManager.MODE_CHANGED_ACTION)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_BATTERY_LOW); addAction(Intent.ACTION_BATTERY_OKAY)
        }
        ContextCompat.registerReceiver(ctx, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        audio.registerAudioDeviceCallback(audioCb, main)
        refreshAudio()
        runCatching {
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) // home Wi-Fi counts even if the internet is down
                .build()
            cm.registerNetworkCallback(req, netCb, main)
        }.onFailure { DebugLog.log("POWER", "Wi-Fi callback unavailable: ${it.message}") }
        // No callback within 2 s = no Wi-Fi right now.
        main.postDelayed({ if (started) refreshWifi() }, 2_000)
        syncFaceDown()
        onChange(situation)
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { ctx.unregisterReceiver(receiver) }
        runCatching { audio.unregisterAudioDeviceCallback(audioCb) }
        runCatching { cm.unregisterNetworkCallback(netCb) }
        armMotion(false)
        stopAccel()
        main.removeCallbacksAndMessages(null)
        wifiNets.clear()
    }

    companion object {
        private const val LOW_BATTERY_PCT = 15
        private val BT_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID,
        )
        private val WIRED_TYPES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        private val CAR = Regex(
            "\\b(car|auto|vehicle|carplay|android auto|uconnect|bluelink|mbux|idrive|my ?ford|sync|" +
                "hyundai|kia|maruti|suzuki|tata|mahindra|honda|toyota|skoda|volkswagen|vw|mg|bmw|audi|mercedes|" +
                "ford|renault|nissan|jeep|volvo|lexus|byd|tesla)\\b",
            RegexOption.IGNORE_CASE,
        )

        /** Pure: does this Bluetooth audio device name look like a car (or was it marked as one)? */
        fun isCar(name: String, marked: Set<String>): Boolean =
            marked.any { it.equals(name, ignoreCase = true) } || CAR.containsMatchIn(name)

        fun fingerprint(lp: LinkProperties): WifiFingerprint = WifiFingerprint(
            // IPv6 gateways are usually link-local (fe80::1, identical everywhere), so they're skipped.
            gateways = lp.routes.filter { it.hasGateway() }
                .mapNotNull { r -> r.gateway?.takeIf { it is Inet4Address || !it.isLinkLocalAddress }?.hostAddress?.substringBefore('%') }
                .toSet(),
            dhcp = setOfNotNull(lp.dhcpServerAddress?.hostAddress?.takeIf { it != "0.0.0.0" }),
            dns = lp.dnsServers.mapNotNull { it.hostAddress?.substringBefore('%') }.toSet(),
            domains = lp.domains?.split(' ', ',')?.map { it.trim().lowercase() }?.filter { it.isNotBlank() }?.toSet().orEmpty(),
            v6 = lp.linkAddresses.mapNotNull { la -> (la.address as? Inet6Address)?.let { WifiFingerprint.v6Prefix(it.address) } }.toSet(),
        )
    }
}
