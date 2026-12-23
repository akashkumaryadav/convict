/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

/** Where the phone is, as far as cheap signals can tell (home = learned home Wi-Fi is connected). */
enum class Home { UNKNOWN, AT_HOME, AWAY }

/**
 * Everything the power policy looks at. Built only from cheap, event-driven signals
 * (broadcasts, callbacks, trigger sensors) — never from GPS or polling.
 */
data class Situation(
    val screenOn: Boolean = true,
    /** uptime-independent wall clock (ms) when the screen last went off; 0 if on. */
    val screenOffSince: Long = 0,
    val charging: Boolean = false,
    /** Wired / Bluetooth / USB headset or earbuds connected (not a car). */
    val headphones: Boolean = false,
    /** Bluetooth audio device that looks like (or was marked as) a car. */
    val carAudio: Boolean = false,
    /** Name of the connected Bluetooth audio device, if any (for "this is my car" in Setup). */
    val btAudioName: String? = null,
    val wifi: Boolean = false,
    val home: Home = Home.UNKNOWN,
    val locationOn: Boolean = false,
    /** Lying face down (only measured while gesture mode needs it). */
    val faceDown: Boolean = false,
)

enum class WakeMode(val label: String) { SMART("Smart"), ALWAYS("Always"), SCREEN_ON("Screen on only") }

data class Modes(
    val wake: WakeMode = WakeMode.SMART,
    val llmIdleMs: Long = 10 * 60_000L,
    val pauseGesturesFaceDown: Boolean = true,
)

/** What should be running right now, and a human reason for each (shown in Setup → Battery). */
data class Plan(
    val wakeWord: Boolean, val wakeWhy: String,
    val gestures: Boolean, val gesturesWhy: String,
    val llmResident: Boolean, val llmWhy: String,
    val geofences: Boolean, val geofencesWhy: String,
    /** Wall-clock time at which this plan changes by itself (e.g. LLM unload), so the engine re-decides then. */
    val reviewAt: Long? = null,
) {
    companion object {
        /** Used when the power engine isn't running: behave exactly as before (everything allowed). */
        val ALL_ON = Plan(true, "power engine idle", true, "power engine idle", true, "power engine idle", true, "power engine idle")
    }
}

/** Pure decisions: same situation in → same plan out. Unit-tested in PowerPolicyTest. */
object PowerPolicy {

    fun decide(s: Situation, m: Modes, hasPlaces: Boolean, now: Long): Plan {
        val (wake, wakeWhy) = wakeWord(s, m.wake)
        val (gest, gestWhy) = gestures(s, m)
        val llm = llm(s, m, now)
        val (geo, geoWhy) = geofences(hasPlaces, s.locationOn, s.home)
        return Plan(wake, wakeWhy, gest, gestWhy, llm.first, llm.second, geo, geoWhy, llm.third)
    }

    fun wakeWord(s: Situation, mode: WakeMode): Pair<Boolean, String> = when (mode) {
        WakeMode.ALWAYS -> true to "mode: always"
        WakeMode.SCREEN_ON -> if (s.screenOn) true to "screen on" else false to "screen off (mode: screen on only)"
        WakeMode.SMART -> when {
            s.screenOn -> true to "screen on"
            s.carAudio -> true to "in the car"
            s.headphones -> true to "headphones connected"
            s.charging -> true to "charging"
            else -> false to "screen off, on battery — tap Talk or unlock"
        }
    }

    fun gestures(s: Situation, m: Modes): Pair<Boolean, String> = when {
        !s.screenOn -> false to "screen off — camera released"
        s.faceDown && m.pauseGesturesFaceDown -> false to "phone face down — camera released"
        else -> true to "screen on"
    }

    /** @return resident?, why, time the decision flips by itself (or null). */
    fun llm(s: Situation, m: Modes, now: Long): Triple<Boolean, String, Long?> = when {
        s.screenOn -> Triple(true, "screen on", null)
        s.charging -> Triple(true, "charging", null)
        else -> {
            val unloadAt = s.screenOffSince + m.llmIdleMs
            if (now < unloadAt) Triple(true, "screen off — unloads in ${((unloadAt - now + 59_999) / 60_000)} min", unloadAt)
            else Triple(false, "unloaded — screen off > ${m.llmIdleMs / 60_000} min (reloads on wake word)", null)
        }
    }

    /** Geofences only make sense with saved places, location on, and when you're not already home. */
    fun geofences(hasPlaces: Boolean, locationOn: Boolean, home: Home): Pair<Boolean, String> = when {
        !hasPlaces -> false to "no saved places"
        !locationOn -> false to "location is off"
        home == Home.AT_HOME -> false to "at home — not needed"
        else -> true to "watching saved places"
    }
}
