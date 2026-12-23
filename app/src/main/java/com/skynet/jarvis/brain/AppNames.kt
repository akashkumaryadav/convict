/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

/**
 * Tiny override list, consulted before generic matching (os/AppMatcher).
 * Only for names that are NOT spelled or pronounced like the app's label — translated words
 * ("संदेश" = Messages) and renames (Twitter → X). Anything phonetic ("यूट्यूब", "व्हाट्सएप")
 * is handled generically by os/Translit; do not add those here.
 */
object AppNames {
    private val overrides = mapOf(
        "संदेश" to "messages", "घड़ी" to "clock", "घडी" to "clock", "पंचांग" to "calendar",
        "ट्विटर" to "x", "twitter" to "x",
        "fb" to "facebook", "insta" to "instagram", "wa" to "whatsapp",
    )

    fun override(name: String): String? = overrides[name.trim().lowercase()]

    /** Kept for callers of the old API: returns the override, else the name unchanged. */
    fun latin(name: String): String = override(name) ?: name.trim()
}
