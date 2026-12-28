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

    /**
     * Conversation mode: after Skynet answers, keep listening for a follow-up without the wake word
     * until [conversationWindowMs] of silence, or "bas / thanks / that's all".
     */
    var conversationMode: Boolean
        get() = sp.getBoolean("conversation_mode", true)
        set(v) = sp.edit().putBoolean("conversation_mode", v).apply()

    /** How long the follow-up window waits for you to start speaking (3–15 s, default 7 s). */
    var conversationWindowMs: Long
        get() = sp.getLong("conversation_window_ms", 7_000L).coerceIn(3_000L, 15_000L)
        set(v) = sp.edit().putLong("conversation_window_ms", v.coerceIn(3_000L, 15_000L)).apply()

    /**
     * On by default: media is ducked while Skynet listens, and follow-ups during media only act on
     * commands the instant grammar understands (background dialogue is ignored).
     */
    var conversationDuringMedia: Boolean
        get() = sp.getBoolean("conversation_during_media", true)
        set(v) = sp.edit().putBoolean("conversation_during_media", v).apply()

    /** Display name of the installed LLM. */
    var llmName: String
        get() = sp.getString("llm_name", "")!!
        set(v) = sp.edit().putString("llm_name", v).apply()

    /** FR-35: screens a screen task looks at before asking "Keep going?" (4–20). */
    var agentScreenBudget: Int
        get() = sp.getInt("agent_screen_budget", 8).coerceIn(4, 20)
        set(v) = sp.edit().putInt("agent_screen_budget", v.coerceIn(4, 20)).apply()

    /** FR-38: describe unlabelled icons from a crop with the vision model (Gemma 3n only). Off by default. */
    var agentVision: Boolean
        get() = sp.getBoolean("agent_vision", false)
        set(v) = sp.edit().putBoolean("agent_vision", v).apply()

    // ── Battery / power engine (context/) ──

    /** Wake word mode: SMART (default), ALWAYS, SCREEN_ON. See context.PowerPolicy. */
    var wakeMode: com.skynet.jarvis.context.WakeMode
        get() = runCatching { com.skynet.jarvis.context.WakeMode.valueOf(sp.getString("wake_mode", "SMART")!!) }
            .getOrDefault(com.skynet.jarvis.context.WakeMode.SMART)
        set(v) = sp.edit().putString("wake_mode", v.name).apply()

    /** Minutes the AI model stays in memory after the screen goes off (on battery). */
    var llmIdleMinutes: Int
        get() = sp.getInt("llm_idle_min", 10).coerceIn(1, 120)
        set(v) = sp.edit().putInt("llm_idle_min", v.coerceIn(1, 120)).apply()

    /** Release the gesture camera while the phone lies face down. */
    var gesturePauseFaceDown: Boolean
        get() = sp.getBoolean("gesture_pause_face_down", true)
        set(v) = sp.edit().putBoolean("gesture_pause_face_down", v).apply()

    /** Remembered home Wi-Fi fingerprints (context.WifiFingerprint.encodeAll). */
    var homeWifi: String
        get() = sp.getString("home_wifi", "")!!
        set(v) = sp.edit().putString("home_wifi", v).apply()

    /** Bluetooth audio device names you marked as your car. */
    var carDevices: Set<String>
        get() = sp.getStringSet("car_devices", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("car_devices", v).apply()

    /** Ask "turn on location?" when leaving home with location off and place triggers saved. */
    var locationAssistant: Boolean
        get() = sp.getBoolean("location_assistant", true)
        set(v) = sp.edit().putBoolean("location_assistant", v).apply()

    /** Once a day at most: suggest turning location off when you get home and nothing needs it. */
    var locationSuggestOff: Boolean
        get() = sp.getBoolean("location_suggest_off", true)
        set(v) = sp.edit().putBoolean("location_suggest_off", v).apply()

    /** True while location is on because Skynet turned it on (or you did, from Skynet's prompt). */
    var skynetLocationOn: Boolean
        get() = sp.getBoolean("skynet_location_on", false)
        set(v) = sp.edit().putBoolean("skynet_location_on", v).commit().let { }

    /** When Skynet last suggested turning location on (to recognise "you did it from the prompt"). */
    var locationSuggestedAt: Long
        get() = sp.getLong("location_suggested_at", 0)
        set(v) = sp.edit().putLong("location_suggested_at", v).apply()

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

    // ── Voice (Setup → Voice) ──

    /** Text-to-speech engine package (Samsung / Google…). Empty = the phone's default engine. */
    var ttsEngine: String
        get() = sp.getString("tts_engine", "")!!
        set(v) = sp.edit().putString("tts_engine", v).apply()

    /** Chosen English system voice name. Empty = best installed on-device voice (see voice.VoiceRanking). */
    var ttsVoiceEn: String
        get() = sp.getString("tts_voice_en", "")!!
        set(v) = sp.edit().putString("tts_voice_en", v).apply()

    /** Chosen Hindi system voice name. Empty = best installed on-device voice. */
    var ttsVoiceHi: String
        get() = sp.getString("tts_voice_hi", "")!!
        set(v) = sp.edit().putString("tts_voice_hi", v).apply()

    /** Speaking speed (1.0 = natural). */
    var ttsRate: Float
        get() = sp.getFloat("tts_rate", 1.0f).coerceIn(0.6f, 1.6f)
        set(v) = sp.edit().putFloat("tts_rate", v.coerceIn(0.6f, 1.6f)).apply()

    /** Voice pitch (1.0 = natural). System voices only. */
    var ttsPitch: Float
        get() = sp.getFloat("tts_pitch", 1.0f).coerceIn(0.7f, 1.3f)
        set(v) = sp.edit().putFloat("tts_pitch", v.coerceIn(0.7f, 1.3f)).apply()

    /** Use the downloaded neural (Piper) voice when one is installed for the reply's language. */
    var neuralVoice: Boolean
        get() = sp.getBoolean("neural_voice", true)
        set(v) = sp.edit().putBoolean("neural_voice", v).apply()

    /** FR-41 Voice ID mode (exec.VoiceIdMode): OFF / SENSITIVE (default) / EVERYTHING. Inactive until you enrol. */
    var voiceIdMode: com.skynet.jarvis.exec.VoiceIdMode
        get() = com.skynet.jarvis.exec.VoiceIdMode.of(sp.getString("voice_id_mode", null))
        set(v) = sp.edit().putString("voice_id_mode", v.name).apply()

    /** Spoken confirmations for quick actions: ALWAYS / SHORT / NEEDED (core.Confirmations). */
    var confirmations: String
        get() = sp.getString("confirmations", "SHORT")!!
        set(v) = sp.edit().putString("confirmations", v).apply()

    /** How Skynet addresses you now and then ("Akash", "boss"). Empty = never. */
    var preferredAddress: String
        get() = sp.getString("preferred_address", "")!!
        set(v) = sp.edit().putString("preferred_address", v.trim().take(24)).apply()

    // ── Proactive suggestions (suggest/) ──

    /** "For you" cards on Home, learned on the phone from what you do. */
    var proactiveCards: Boolean
        get() = sp.getBoolean("proactive_cards", true)
        set(v) = sp.edit().putBoolean("proactive_cards", v).apply()

    /** Quiet heads-up notifications for time-sensitive suggestions (max 3 a day, never in quiet hours). */
    var proactiveNotifications: Boolean
        get() = sp.getBoolean("proactive_notifications", true)
        set(v) = sp.edit().putBoolean("proactive_notifications", v).apply()

    /** Opt-in: read upcoming calendar events to offer Do Not Disturb before meetings. Off by default. */
    var suggestCalendar: Boolean
        get() = sp.getBoolean("suggest_calendar", false)
        set(v) = sp.edit().putBoolean("suggest_calendar", v).apply()

    /** Quiet hours for suggestion notifications, minutes of the day (default 23:00–07:00). */
    var quietStartMin: Int
        get() = sp.getInt("quiet_start_min", 23 * 60).coerceIn(0, 1439)
        set(v) = sp.edit().putInt("quiet_start_min", v.coerceIn(0, 1439)).apply()

    var quietEndMin: Int
        get() = sp.getInt("quiet_end_min", 7 * 60).coerceIn(0, 1439)
        set(v) = sp.edit().putInt("quiet_end_min", v.coerceIn(0, 1439)).apply()

    // ── Live task card / lock screen (agent/) ──

    /** Floating live task card over other apps while a command runs (the notification shows either way). */
    var taskCard: Boolean
        get() = sp.getBoolean("task_card", true)
        set(v) = sp.edit().putBoolean("task_card", v).apply()

    /** FR-31: the agent cursor glides to each target before Skynet taps, types or scrolls. */
    var agentCursor: Boolean
        get() = sp.getBoolean("agent_cursor", true)
        set(v) = sp.edit().putBoolean("agent_cursor", v).apply()

    /** Wake word / Talk while locked: show the lock-screen panel (sensitive commands still ask you to unlock). */
    var lockScreenPanel: Boolean
        get() = sp.getBoolean("lock_screen_panel", true)
        set(v) = sp.edit().putBoolean("lock_screen_panel", v).apply()
}
