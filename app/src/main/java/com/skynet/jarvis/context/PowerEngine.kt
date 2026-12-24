/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.KillSwitch
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.core.Resources
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.voice.JarvisService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The context-aware power engine. Runs while the voice service or gesture mode runs (they
 * [acquire] it), turns cheap signals ([SituationEngine]) into a [Plan] ([PowerPolicy]), and
 * publishes it. Services apply the plan themselves:
 *  - JarvisService: wake word on/off (mic released), LLM resident/unloaded
 *  - GestureService: camera on/off
 *  - Places (geofences) and [LocationAssistant] (location on/off) are driven from here.
 *
 * FR-26: thermal status (PowerManager listener) and memory pressure (onTrimMemory) are filtered
 * through [Sticky] (rise at once, fall after a hold, so nothing flaps) and overlaid on the
 * situation; [PowerPolicy.capabilities] turns them into run / degraded / paused per optional
 * feature. A pause of a feature you're using is announced once.
 * FR-25: while running, [Resources.checkLeaks] runs every minute.
 * All entry points except [shutdownForKillSwitch] and [onTrimMemory] are main-thread.
 */
object PowerEngine {
    private val main = Handler(Looper.getMainLooper())
    private val owners = mutableSetOf<String>()
    private var engine: SituationEngine? = null
    private var assistant: LocationAssistant? = null
    private var hasPlaces = false
    private var geoKey: Pair<Boolean, Home>? = null
    private var last: Situation? = null
    private var app: Context? = null

    private val thermal = Sticky(Thermal.NONE, THERMAL_HOLD_MS)
    private val memory = Sticky(MemoryPressure.NORMAL, MEMORY_HOLD_MS)
    private val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
        val t = Thermal.of(status)
        DebugLog.log("POWER", "thermal status: $t")
        thermal.update(t, System.currentTimeMillis())
        refreshPressure()
    }

    private val _situation = MutableStateFlow(Situation())
    val situation: StateFlow<Situation> = _situation.asStateFlow()
    private val _plan = MutableStateFlow(Plan.ALL_ON)
    val plan: StateFlow<Plan> = _plan.asStateFlow()

    /** Leaving / arriving home, as [LocationAssistant] decides it (the suggestion engine listens). */
    private val _presence = MutableSharedFlow<PresenceTracker.Change>(extraBufferCapacity = 4)
    val presenceChanges: SharedFlow<PresenceTracker.Change> = _presence.asSharedFlow()
    fun notePresence(change: PresenceTracker.Change) { _presence.tryEmit(change) }

    val running get() = engine != null
    fun presence(): PresenceTracker.State? = assistant?.presence

    /** Geofence count Places last registered (for Setup → Battery). */
    @Volatile var geofencesRegistered = 0
        private set

    const val OWNER_VOICE = "voice"
    const val OWNER_GESTURES = "gestures"

    fun acquire(ctx: Context, owner: String) {
        val app = ctx.applicationContext
        if (KillSwitch.isOff(app)) return
        owners += owner
        if (engine == null) start(app)
        engine?.watchFaceDown(OWNER_GESTURES in owners)
    }

    fun release(owner: String) {
        owners -= owner
        engine?.watchFaceDown(OWNER_GESTURES in owners)
        if (owners.isEmpty()) stop()
    }

    /** Kill switch: stop listening to everything, and undo a location switch-on Skynet made. */
    suspend fun shutdownForKillSwitch(ctx: Context) {
        withContext(Dispatchers.Main) { owners.clear(); stop() }
        val prefs = JarvisApp.graph.prefs
        if (prefs.skynetLocationOn && LocationControl.isOn(ctx)) {
            withContext(Dispatchers.IO) {
                if (LocationControl.set(ctx, false, "kill switch — restoring how it was")) prefs.skynetLocationOn = false
            }
        }
    }

    private fun start(app: Context) {
        val prefs = JarvisApp.graph.prefs
        val e = SituationEngine(
            app,
            homes = { WifiFingerprint.decodeAll(prefs.homeWifi) },
            carNames = { prefs.carDevices },
            onChange = ::onSituation,
            onUnlock = { DebugLog.log("POWER", "unlocked") },
            onMotion = { assistant?.onMotion() },
        )
        engine = e
        last = null
        this.app = app
        app.getSystemService(PowerManager::class.java)?.let { pm ->
            thermal.update(Thermal.of(pm.currentThermalStatus), System.currentTimeMillis())
            runCatching { pm.addThermalStatusListener(app.mainExecutor, thermalListener) }
        }
        main.postDelayed(leakTick, LEAK_CHECK_MS)
        assistant = LocationAssistant(app, armMotion = { e.armMotion(it) }, hasMotionSensor = e.hasMotionSensor)
        DebugLog.log("POWER", "engine started (${owners.joinToString()})")
        e.start()
        refreshPlaces()
    }

    private fun stop() {
        val e = engine ?: return
        engine = null
        assistant?.stop(); assistant = null
        e.stop()
        app?.getSystemService(PowerManager::class.java)?.let { runCatching { it.removeThermalStatusListener(thermalListener) } }
        app = null
        main.removeCallbacks(review)
        main.removeCallbacks(leakTick)
        geoKey = null
        last = null
        _plan.value = Plan.ALL_ON
        DebugLog.log("POWER", "engine stopped")
    }

    private fun onSituation(s: Situation) {
        if (engine == null) return
        val old = last
        last = s
        _situation.value = withPressure(s, System.currentTimeMillis())
        assistant?.onSituation(old, s)
        replan()
        syncGeofences(s)
    }

    /** Re-decide now (modes changed in Setup, places changed, timer). */
    fun replan() {
        if (engine == null) return
        val prefs = JarvisApp.graph.prefs
        val modes = Modes(prefs.wakeMode, prefs.llmIdleMinutes * 60_000L, prefs.gesturePauseFaceDown)
        val now = System.currentTimeMillis()
        val s = withPressure(_situation.value, now)
        _situation.value = s
        val p = PowerPolicy.decide(s, modes, hasPlaces, now)
        val old = _plan.value
        if (p != old) {
            Capability.entries.filter { p.decision(it) != old.decision(it) }.forEach { c ->
                DebugLog.log("POWER", p.decision(c).en.ifEmpty { "${c.en}: back to normal" })
            }
            val paused = PowerPolicy.newlyPaused(old, p)
            if (Capability.NEURAL_TTS in paused) JarvisApp.graph.speaker.releaseNeural()
            announcePauses(paused, p)
            if (p.wakeWord != old.wakeWord) DebugLog.log("POWER", "wake word ${onOff(p.wakeWord)}: ${p.wakeWhy}")
            if (p.gestures != old.gestures) DebugLog.log("POWER", "gesture camera ${onOff(p.gestures)}: ${p.gesturesWhy}")
            if (p.llmResident != old.llmResident) DebugLog.log("POWER", "AI model ${if (p.llmResident) "resident" else "unload"}: ${p.llmWhy}")
            _plan.value = p
        }
        main.removeCallbacks(review)
        listOfNotNull(p.reviewAt, thermal.reviewAt, memory.reviewAt).minOrNull()
            ?.let { main.postDelayed(review, (it - now).coerceAtLeast(1_000) + 500) }
    }

    private val review = Runnable { replan() }

    // ── FR-26: thermal + memory ──

    private fun withPressure(s: Situation, now: Long) = s.copy(thermal = thermal.value(now), memory = memory.value(now))

    private fun refreshPressure() = main.post { if (engine != null) replan() }

    /** From Application.onTrimMemory (any thread). */
    fun onTrimMemory(level: Int) {
        val m = MemoryPressure.fromTrim(level) ?: return
        main.post {
            DebugLog.log("POWER", "memory pressure: $m (trim level $level)")
            memory.pulse(m, System.currentTimeMillis())
            if (engine != null) replan()
        }
    }

    /** Is the owner actually using [c] right now? Only then is a pause worth telling them about. */
    private fun inUse(c: Capability): Boolean {
        val g = JarvisApp.graph
        return when (c) {
            Capability.WAKE_WORD -> JarvisService.running
            Capability.GESTURES -> GestureService.running
            Capability.LLM -> g.llm.isLoaded
            Capability.NEURAL_TTS -> g.prefs.neuralVoice
            Capability.SUGGESTIONS -> g.prefs.proactiveCards || g.prefs.proactiveNotifications
            Capability.LOCATION_ASSISTANT -> g.prefs.locationAssistant
        }
    }

    /** Each pause once (hysteresis keeps it from repeating): a notification, and the first one spoken if the screen is on. */
    private fun announcePauses(paused: Set<Capability>, p: Plan) {
        val ctx = app ?: return
        val used = paused.filter(::inUse)
        if (used.isEmpty()) return
        val lang = if (JarvisApp.graph.prefs.speechLang.startsWith("hi")) "hi" else "en"
        val text = used.joinToString("\n") { p.decision(it).reason(lang) }
        Notifications.info(ctx, text, Lang.t(lang, "Skynet is holding back", "स्काईनेट कुछ काम रोक रहा है"))
        if (_situation.value.screenOn) JarvisApp.graph.speaker.say(p.decision(used.first()).reason(lang))
    }

    // ── FR-25: leak check ──

    private val leakTick: Runnable = object : Runnable {
        override fun run() {
            Resources.checkLeaks()
            if (engine != null) main.postDelayed(this, LEAK_CHECK_MS)
        }
    }

    private const val THERMAL_HOLD_MS = 2 * 60_000L
    private const val MEMORY_HOLD_MS = 5 * 60_000L
    private const val LEAK_CHECK_MS = 60_000L

    private fun onOff(b: Boolean) = if (b) "on" else "off"

    private fun syncGeofences(s: Situation) {
        val key = s.locationOn to s.home
        if (key == geoKey) return
        geoKey = key
        JarvisApp.graph.scope.launch { JarvisApp.graph.places.registerAll() }
    }

    /** Places tells us what it registered (and whether any places exist). */
    fun onGeofences(placeCount: Int, registered: Int) {
        geofencesRegistered = registered
        main.post {
            val had = hasPlaces
            hasPlaces = placeCount > 0
            if (had != hasPlaces) replan()
        }
    }

    private fun refreshPlaces() = JarvisApp.graph.scope.launch {
        val n = JarvisApp.graph.places.all().size
        main.post { hasPlaces = n > 0; replan() }
    }

    /** Should geofences be registered now? Before the engine knows anything, yes (old behaviour). */
    fun geofencesWanted(ctx: Context, hasPlaces: Boolean): Pair<Boolean, String> =
        PowerPolicy.geofences(hasPlaces, LocationControl.isOn(ctx), if (running) _situation.value.home else Home.UNKNOWN)

    // ── Setup → Battery actions ──

    /** "I'm home now": remember the current Wi-Fi's fingerprint. @return a message for the owner. */
    fun rememberHome(ctx: Context): String {
        val now = engine?.currentWifi ?: currentWifiDirect(ctx)
            ?: return "Not connected to Wi-Fi. Connect to your home Wi-Fi and try again."
        val prefs = JarvisApp.graph.prefs
        val homes = WifiFingerprint.decodeAll(prefs.homeWifi).toMutableList()
        val i = WifiFingerprint.bestMatch(homes, now)
        if (i >= 0) homes[i] = homes[i].merge(now) else homes += now
        prefs.homeWifi = WifiFingerprint.encodeAll(homes.takeLast(3))
        Audit.record(Category.LOCATION, "Remembered home Wi-Fi (network fingerprint, no location used)", dedupeMs = 0)
        DebugLog.log("POWER", "home Wi-Fi remembered (${now.strength}): ${now.encode()}")
        engine?.refreshWifi()
        return "Home Wi-Fi remembered (${now.strength} fingerprint)." +
            if (now.strength != "strong") " Your router has no IPv6, so another network with the same factory settings could look like home." else ""
    }

    fun forgetHome() {
        JarvisApp.graph.prefs.homeWifi = ""
        DebugLog.log("POWER", "home Wi-Fi forgotten")
        engine?.refreshWifi()
    }

    fun markCar(name: String, isCar: Boolean) {
        val prefs = JarvisApp.graph.prefs
        prefs.carDevices = if (isCar) prefs.carDevices + name else prefs.carDevices - name
        engine?.refreshAudio()
    }

    @SuppressLint("MissingPermission") // ACCESS_NETWORK_STATE is declared
    @Suppress("DEPRECATION")
    private fun currentWifiDirect(ctx: Context): WifiFingerprint? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        return cm.allNetworks.firstNotNullOfOrNull { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@firstNotNullOfOrNull null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@firstNotNullOfOrNull null
            cm.getLinkProperties(n)?.let(SituationEngine::fingerprint)?.takeIf { !it.isEmpty }
        }
    }
}
