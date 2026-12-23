/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

/** Tiny English / Hindi / Hinglish helper. "hi" covers both Devanagari Hindi and Roman Hinglish. */
object Lang {
    private val hinglishMarkers = setOf(
        "karo", "kar", "karna", "karo", "kardo", "krdo", "kya", "hai", "hain", "ko", "mein", "mujhe",
        "kitna", "kitne", "bhejo", "bhej", "nahi", "haan", "aur", "se", "pe", "par", "wala", "wali",
        "bolo", "batao", "mera", "meri", "mere", "jab", "agar", "baad", "roz", "har", "subah", "shaam",
        "kharcha", "kharch", "dedo", "lagao", "band", "chalu", "yaad", "rakho", "abhi", "aaj", "kal",
        "bhai", "mummy", "kaunse", "hatao", "khatam",
    )

    fun isDevanagari(text: String) = text.any { it in '\u0900'..'\u097F' }

    fun detect(text: String): String {
        if (isDevanagari(text)) return "hi"
        val words = text.lowercase().split(Regex("[^a-z]+"))
        return if (words.any { it in hinglishMarkers }) "hi" else "en"
    }

    /** Spoken replies: Hindi strings are Devanagari so the hi-IN TTS voice pronounces them properly. */
    fun t(lang: String, en: String, hi: String) = if (lang == "hi") hi else en

    private val yes = setOf(
        "yes", "yeah", "yep", "yup", "ok", "okay", "sure", "do it", "go ahead", "confirm",
        "haan", "han", "ha", "haa", "haanji", "ji", "theek", "thik", "kar do", "kardo", "bilkul",
        "हाँ", "हां", "हा", "ठीक", "जी", "कर दो", "बिल्कुल",
    )

    fun isYes(answer: String?): Boolean {
        val a = answer?.lowercase()?.trim() ?: return false
        if (a.startsWith("no") || a.contains("nahi") || a.contains("नहीं") || a.contains("mat ")) return false
        return yes.any { a == it || a.startsWith("$it ") || a.contains(" $it") }
    }
}
