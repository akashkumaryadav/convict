/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.os.Translit
import kotlin.math.roundToInt

/** Did the step take effect? */
sealed interface Verification {
    /** It did; [en]/[hi] say what was observed when worth saying ("Volume is 5 of 15."). */
    data class Verified(val en: String? = null, val hi: String? = null) : Verification
    /** It didn't show up in time; what was seen instead. */
    data class NotObserved(val en: String, val hi: String) : Verification
    /** Can't be checked right now (accessibility off, unknown app): no claim either way. */
    data object Unchecked : Verification
}

/**
 * Observes the phone until an [Expectation] holds or its timeout passes (FR-03, FR-15). Replaces the
 * old fixed "settle" sleeps: returns as soon as the outcome is visible, so it is usually faster.
 */
class Verifier(private val probe: DeviceProbe, private val clock: Clock = Clock.System, private val pollMs: Long = POLL_MS) {

    /** State before the step, for "changed" expectations. */
    data class Baseline(val volume: Int? = null, val hash: Int? = null)

    fun baseline(e: Expectation): Baseline = when (e) {
        is Expectation.VolumeChanged -> Baseline(volume = probe.volume()?.level)
        Expectation.ScreenChanged -> Baseline(hash = if (probe.a11yOn) probe.screenHash() else null)
        else -> Baseline()
    }

    suspend fun verify(e: Expectation, before: Baseline = Baseline()): Verification {
        if (e is Expectation.Nothing) return Verification.Verified()
        val needsScreen = e !is Expectation.VolumeIs && e !is Expectation.VolumeChanged
        if (needsScreen && !probe.a11yOn) return Verification.Unchecked
        val pkg = (e as? Expectation.AppInFront)?.let { probe.packageFor(it.app) ?: return Verification.Unchecked }
        if (e is Expectation.ScreenChanged && before.hash == null) return Verification.Unchecked

        val deadline = clock.now() + e.timeoutMs
        var lastHash: Int? = null
        var last: Verification = Verification.Unchecked
        while (true) {
            last = when (e) {
                is Expectation.AppInFront -> if (probe.foregroundPkg() == pkg) return Verification.Verified()
                    else Verification.NotObserved("${e.app} didn't come to the front.", "${e.app} सामने नहीं आया।")
                is Expectation.QueryVisible -> if (shows(probe.screenText(), e.query)) return Verification.Verified()
                    else Verification.NotObserved("I couldn't confirm the results on screen.", "स्क्रीन पर नतीजे पक्के नहीं दिखे।")
                is Expectation.TextEntered -> if (probe.focusedText()?.contains(e.text, ignoreCase = true) == true) return Verification.Verified()
                    else Verification.NotObserved("I couldn't see the text in the field.", "फ़ील्ड में लिखा हुआ नहीं दिखा।")
                is Expectation.VolumeIs -> {
                    val v = probe.volume() ?: return Verification.Unchecked
                    val target = if (e.percent) (e.target.coerceIn(0, 100) / 100f * v.max).roundToInt() else e.target.coerceIn(0, v.max)
                    if (v.level == target) return volumeSaid(v, ::Verified) else volumeSaid(v, ::NotObserved)
                }
                is Expectation.VolumeChanged -> {
                    val v = probe.volume() ?: return Verification.Unchecked
                    val base = before.volume
                    val moved = base == null || (if (e.direction > 0) v.level > base else v.level < base)
                    val atEnd = if (e.direction > 0) v.level >= v.max else v.level <= 0
                    if (moved || atEnd) return volumeSaid(v, ::Verified) else volumeSaid(v, ::NotObserved)
                }
                Expectation.ScreenChanged -> {
                    val h = probe.screenHash()
                    val changed = h != null && h != before.hash
                    if (changed && h == lastHash) return Verification.Verified() // changed and settled
                    lastHash = h
                    if (changed) Verification.Verified() else Verification.NotObserved("The screen didn't change.", "स्क्रीन नहीं बदली।")
                }
                Expectation.Nothing -> return Verification.Verified()
            }
            if (clock.now() >= deadline) return last
            clock.sleep(pollMs)
        }
    }

    private fun shows(text: String?, query: String): Boolean {
        val q = Translit.norm(query)
        return text != null && q.isNotEmpty() && Translit.norm(text).contains(q)
    }

    private fun <T : Verification> volumeSaid(v: DeviceProbe.Volume, make: (String, String) -> T): T =
        make("Volume is ${v.level} of ${v.max}.", "आवाज़ ${v.max} में से ${v.level} है।")

    private fun Verified(en: String, hi: String) = Verification.Verified(en, hi)
    private fun NotObserved(en: String, hi: String) = Verification.NotObserved(en, hi)

    companion object {
        const val POLL_MS = 100L
    }
}
