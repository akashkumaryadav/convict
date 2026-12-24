/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

import android.content.ComponentCallbacks2
import com.skynet.jarvis.core.Lang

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
    /** PowerManager thermal status, after hysteresis ([Sticky]). */
    val thermal: Thermal = Thermal.NONE,
    /** Memory pressure from onTrimMemory, decaying after a while ([Sticky.pulse]). */
    val memory: MemoryPressure = MemoryPressure.NORMAL,
    /** Android battery saver is on. */
    val powerSave: Boolean = false,
    /** The system says the battery is low (ACTION_BATTERY_LOW … OKAY). Ignored while charging. */
    val batteryLow: Boolean = false,
)

/** PowerManager.THERMAL_STATUS_NONE … SHUTDOWN (0…6), in order. */
enum class Thermal {
    NONE, LIGHT, MODERATE, SEVERE, CRITICAL, EMERGENCY, SHUTDOWN;

    companion object {
        fun of(status: Int): Thermal = entries[status.coerceIn(0, entries.size - 1)]
    }
}

enum class MemoryPressure {
    NORMAL, LOW, CRITICAL;

    companion object {
        /** onTrimMemory level → pressure, or null if the level isn't about memory being short. */
        @Suppress("DEPRECATION")
        fun fromTrim(level: Int): MemoryPressure? = when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> CRITICAL
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, ComponentCallbacks2.TRIM_MEMORY_MODERATE -> LOW
            else -> null
        }
    }
}

/** Optional features the power policy may hold back (FR-26). Labels are user-facing (EN, HI). */
enum class Capability(val en: String, val hi: String, internal val plural: Boolean = false) {
    WAKE_WORD("Wake word", "वेक वर्ड"),
    GESTURES("Gestures", "जेस्चर", plural = true),
    NEURAL_TTS("Natural voice", "नैचुरल आवाज़"),
    SUGGESTIONS("Suggestions", "सुझाव", plural = true),
    LLM("AI model", "AI मॉडल"),
    LOCATION_ASSISTANT("Location assistant", "लोकेशन असिस्टेंट"),
}

/** RUN = normal; DEGRADED = runs with less (lower frame rate, not kept in memory); PAUSED = off for now. */
enum class CapMode { RUN, DEGRADED, PAUSED }

/** One capability's decision and its short reason (empty when it just runs). */
data class CapDecision(val mode: CapMode, val en: String = "", val hi: String = "") {
    fun reason(lang: String) = Lang.t(lang, en, hi)

    companion object { val RUN = CapDecision(CapMode.RUN) }
}

/**
 * Hysteresis for a pressure level: a higher reading takes effect at once; a lower one only after
 * it has held for [holdMs] (going back up cancels the cool-down). Pure; time is passed in.
 */
class Sticky<T : Comparable<T>>(private val rest: T, private val holdMs: Long) {
    private var current = rest
    private var lower: T? = null
    private var lowerSince = 0L

    fun update(raw: T, now: Long): T {
        value(now)
        if (raw >= current) { current = raw; lower = null }
        else if (lower == null) { lower = raw; lowerSince = now }
        else lower = raw
        return current
    }

    /**
     * A momentary signal (onTrimMemory has no "recovered" callback): jump to at least [level], then
     * cool down to the resting value after [holdMs] from now.
     */
    fun pulse(level: T, now: Long): T {
        update(level, now)
        if (rest < current) { lower = rest; lowerSince = now }
        return current
    }

    fun value(now: Long): T {
        val l = lower
        if (l != null && now - lowerSince >= holdMs) { current = l; lower = null }
        return current
    }

    /** When the cool-down ends (re-decide then), or null if not cooling. */
    val reviewAt: Long? get() = lower?.let { lowerSince + holdMs }
}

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
    /** FR-26: per optional capability, run / degraded / paused and why. Missing = RUN. */
    val caps: Map<Capability, CapDecision> = emptyMap(),
) {
    fun decision(c: Capability): CapDecision = caps[c] ?: CapDecision.RUN
    fun mode(c: Capability): CapMode = decision(c).mode
    /** False only when paused; degraded still runs. */
    fun allows(c: Capability): Boolean = mode(c) != CapMode.PAUSED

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
        val caps = capabilities(s)
        fun gate(c: Capability, on: Boolean, why: String, offWhen: CapMode = CapMode.PAUSED): Pair<Boolean, String> {
            val d = caps.getValue(c)
            return if (on && d.mode >= offWhen) false to d.en else on to why
        }
        val (w, ww) = gate(Capability.WAKE_WORD, wake, wakeWhy)
        val (gs, gw) = gate(Capability.GESTURES, gest, gestWhy)
        // A degraded model is not kept in memory between commands (still loads on demand).
        val (l, lw) = gate(Capability.LLM, llm.first, llm.second, offWhen = CapMode.DEGRADED)
        return Plan(w, ww, gs, gw, l, lw, geo, geoWhy, if (l) llm.third else null, caps)
    }

    // ── FR-26: thermal / memory / battery → optional capabilities ──

    private class Cause(val en: String, val hi: String)

    private val WARM = Cause("phone is warm", "फ़ोन गरम है")
    private val HOT = Cause("phone is hot", "फ़ोन बहुत गरम है")
    private val OVERHEATING = Cause("phone is overheating", "फ़ोन ज़्यादा गरम है")
    private val MEM_LOW = Cause("memory is low", "मेमोरी कम है")
    private val MEM_CRITICAL = Cause("memory is very low", "मेमोरी बहुत कम है")
    private val SAVER = Cause("battery saver is on", "बैटरी सेवर चालू है")
    private val BATTERY_LOW = Cause("battery is low", "बैटरी कम है")

    private val P = CapMode.PAUSED
    private val D = CapMode.DEGRADED

    /**
     * Each active condition, in priority order (thermal explains ties), with what it holds back.
     * The table lives here and nowhere else. The AI model is held back only for memory and real heat:
     * an idle resident model costs RAM, not battery, and reloading it per command would add heat.
     */
    private fun conditions(s: Situation): List<Pair<Cause, Map<Capability, CapMode>>> = buildList {
        when {
            s.thermal >= Thermal.CRITICAL -> add(OVERHEATING to Capability.entries.associateWith { P })
            s.thermal == Thermal.SEVERE -> add(HOT to mapOf(
                Capability.GESTURES to P, Capability.LLM to P, Capability.NEURAL_TTS to P, Capability.SUGGESTIONS to P))
            s.thermal == Thermal.MODERATE -> add(WARM to mapOf(Capability.GESTURES to D, Capability.NEURAL_TTS to P))
            else -> Unit
        }
        when (s.memory) {
            MemoryPressure.CRITICAL -> add(MEM_CRITICAL to mapOf(
                Capability.LLM to P, Capability.NEURAL_TTS to P, Capability.GESTURES to D))
            MemoryPressure.LOW -> add(MEM_LOW to mapOf(Capability.LLM to D))
            MemoryPressure.NORMAL -> Unit
        }
        if (s.batteryLow && !s.charging) add(BATTERY_LOW to mapOf(Capability.GESTURES to P, Capability.NEURAL_TTS to P))
        if (s.powerSave) add(SAVER to mapOf(Capability.GESTURES to D))
    }

    /** Pure: the most restrictive condition wins for each capability; its cause is the reason. */
    fun capabilities(s: Situation): Map<Capability, CapDecision> {
        val conds = conditions(s)
        return Capability.entries.associateWith { c ->
            var best: Pair<CapMode, Cause>? = null
            for ((cause, modes) in conds) {
                val m = modes[c] ?: continue
                if (best == null || m > best.first) best = m to cause
            }
            best?.let { (m, cause) -> decision(c, m, cause) } ?: CapDecision.RUN
        }
    }

    private fun decision(c: Capability, m: CapMode, cause: Cause): CapDecision {
        val (en, hi) = when (m) {
            CapMode.PAUSED -> "paused" to if (c.plural) "रोके गए" else "रोका गया"
            else -> "limited" to "सीमित"
        }
        return CapDecision(m, "${c.en} $en: ${cause.en}", "${c.hi} $hi: ${cause.hi}")
    }

    /** Capabilities paused in [new] that were not paused in [old] (announce each pause once). */
    fun newlyPaused(old: Plan, new: Plan): Set<Capability> =
        Capability.entries.filter { !new.allows(it) && old.allows(it) }.toSet()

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
