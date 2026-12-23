/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("skynet", Context.MODE_PRIVATE)

    /** Language for the on-device speech recognizer: "en-IN" or "hi-IN". */
    var speechLang: String
        get() = sp.getString("speech_lang", "en-IN")!!
        set(v) = sp.edit().putString("speech_lang", v).apply()

    /** Prepended to 10-digit numbers for WhatsApp deep links. */
    var countryCode: String
        get() = sp.getString("country_code", "91")!!
        set(v) = sp.edit().putString("country_code", v).apply()

    /** Flip if gesture swipe/knob directions feel reversed on your phone. */
    var gestureMirrored: Boolean
        get() = sp.getBoolean("gesture_mirrored", true)
        set(v) = sp.edit().putBoolean("gesture_mirrored", v).apply()

    /** Gesture sensitivity: 0 = strict (fewer accidents), 1 = normal, 2 = relaxed. See GestureConfig.forSensitivity. */
    var gestureSensitivity: Int
        get() = sp.getInt("gesture_sensitivity", 1).coerceIn(0, 2)
        set(v) = sp.edit().putInt("gesture_sensitivity", v.coerceIn(0, 2)).apply()

    /** Optional preferred UPI app package (e.g. com.phonepe.app). Empty = system chooser/default. */
    var upiPackage: String
        get() = sp.getString("upi_pkg", "")!!
        set(v) = sp.edit().putString("upi_pkg", v).apply()

    /** Hugging Face read token (for gated Gemma downloads). Stays in app-private storage; never logged. */
    var hfToken: String
        get() = sp.getString("hf_token", "")!!
        set(v) = sp.edit().putString("hf_token", v.trim()).apply()

    /** Off by default: if on-device recognition is missing, allow Google's cloud recognizer (audio leaves the phone). */
    var allowCloudSpeech: Boolean
        get() = sp.getBoolean("allow_cloud_speech", false)
        set(v) = sp.edit().putBoolean("allow_cloud_speech", v).apply()

    /** Display name of the installed LLM. */
    var llmName: String
        get() = sp.getString("llm_name", "")!!
        set(v) = sp.edit().putString("llm_name", v).apply()

    fun getDouble(key: String): Double? =
        if (sp.contains(key)) java.lang.Double.longBitsToDouble(sp.getLong(key, 0)) else null

    fun putDouble(key: String, value: Double?) {
        if (value == null) sp.edit().remove(key).apply()
        else sp.edit().putLong(key, java.lang.Double.doubleToRawLongBits(value)).apply()
    }

    /** One-shot flags, e.g. "budget alert at 80% already sent for 2026-12". */
    fun once(key: String): Boolean {
        if (sp.getBoolean("once_$key", false)) return false
        sp.edit().putBoolean("once_$key", true).apply()
        return true
    }
}
