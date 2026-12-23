/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

/**
 * A system TTS voice, decoupled from android.speech.tts.Voice so the ranking is unit-tested.
 * [quality] / [latency] use the android.speech.tts.Voice constants (100…500).
 */
data class VoiceInfo(
    val name: String,
    val language: String,       // "en", "hi" (ISO 639-1 or -2, any case)
    val country: String,        // "IN", "US", "GB"… (may be empty)
    val quality: Int,
    val latency: Int = LATENCY_NORMAL,
    val networkRequired: Boolean = false,
    val notInstalled: Boolean = false,
) {
    val tag: String get() = if (country.isBlank()) language.lowercase() else "${language.lowercase()}-${country.uppercase()}"

    val qualityLabel: String get() = when {
        quality >= QUALITY_VERY_HIGH -> "very high"
        quality >= QUALITY_HIGH -> "high"
        quality >= QUALITY_NORMAL -> "normal"
        else -> "low"
    }

    /** "en-IN · high · ene" — a short label for the picker. */
    val label: String get() {
        var n = name.lowercase()
        listOf("${language.lowercase()}-${country.lowercase()}-", "${language.lowercase()}_${country.lowercase()}_", "x-")
            .forEach { if (n.startsWith(it)) n = n.removePrefix(it) }
        n = n.removePrefix("x-").removeSuffix("-local").removeSuffix("-embedded")
        return "$tag · $qualityLabel" + if (n.isNotBlank() && n != tag.lowercase()) " · $n" else ""
    }

    companion object {
        const val QUALITY_VERY_LOW = 100
        const val QUALITY_LOW = 200
        const val QUALITY_NORMAL = 300
        const val QUALITY_HIGH = 400
        const val QUALITY_VERY_HIGH = 500
        const val LATENCY_VERY_LOW = 100
        const val LATENCY_LOW = 200
        const val LATENCY_NORMAL = 300
        const val LATENCY_HIGH = 400
        const val LATENCY_VERY_HIGH = 500
    }
}

/**
 * Picks the most human-sounding voice that runs entirely on the phone.
 *  • never a voice that needs the network (privacy: replies never leave the device)
 *  • never a voice whose data isn't downloaded, or a "legacy" voice
 *  • high/very-high quality first; within that, the preferred accent: English → en-IN, then en-US,
 *    en-GB, other English; Hindi → hi-IN. A high-quality en-US beats a low-quality en-IN.
 *  • ties: lower latency, then name (deterministic)
 */
object VoiceRanking {

    /** True if [v] may ever be used by Skynet. */
    fun usable(v: VoiceInfo): Boolean {
        val n = v.name.lowercase()
        return !v.networkRequired && !v.notInstalled && "network" !in n && "legacy" !in n
    }

    fun matches(v: VoiceInfo, lang: String): Boolean = normLang(v.language) == normLang(lang)

    /** Usable voices for [lang] ("en" / "hi"), best first. */
    fun rank(voices: List<VoiceInfo>, lang: String): List<VoiceInfo> =
        voices.filter { usable(it) && matches(it, lang) }
            .sortedWith(compareByDescending<VoiceInfo> { score(it, lang) }.thenBy { it.latency }.thenBy { it.name })

    fun best(voices: List<VoiceInfo>, lang: String): VoiceInfo? = rank(voices, lang).firstOrNull()

    /**
     * The voice to use: the owner's pick if it's still installed and usable, else the best one.
     * A network voice is never returned, even if it was picked.
     */
    fun choose(voices: List<VoiceInfo>, lang: String, preferred: String?): VoiceInfo? {
        if (!preferred.isNullOrBlank()) {
            voices.firstOrNull { it.name == preferred && usable(it) && matches(it, lang) }?.let { return it }
        }
        return best(voices, lang)
    }

    /** No high-quality on-device voice for [lang]: suggest installing Google's high-quality voice data. */
    fun needsBetterVoice(voices: List<VoiceInfo>, lang: String): Boolean =
        (best(voices, lang)?.quality ?: 0) < VoiceInfo.QUALITY_HIGH

    internal fun score(v: VoiceInfo, lang: String): Int {
        val tier = if (v.quality >= VoiceInfo.QUALITY_HIGH) 1 else 0
        return tier * 10_000 + accent(v, lang) * 1_000 + v.quality
    }

    private fun accent(v: VoiceInfo, lang: String): Int {
        val c = when (val x = v.country.uppercase()) { "IND" -> "IN"; "USA" -> "US"; "GBR" -> "GB"; else -> x }
        return when (normLang(lang)) {
            "en" -> when (c) { "IN" -> 4; "US" -> 3; "GB" -> 2; else -> 1 }
            "hi" -> if (c == "IN") 4 else 1
            else -> 1
        }
    }

    private fun normLang(l: String) = when (val x = l.lowercase().substringBefore('-').substringBefore('_')) {
        "eng" -> "en"
        "hin" -> "hi"
        else -> x
    }
}
