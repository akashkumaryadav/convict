/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

/**
 * The user's turn (FR-08, FR-14): something only they can do, or a choice Skynet must not guess.
 * Shown on the card as "Your turn" with [en]/[hi] as the reason, and spoken.
 */
sealed interface Handoff {
    val en: String
    val hi: String

    data object Unlock : Handoff {
        override val en = "Unlock the phone to continue."
        override val hi = "आगे बढ़ने के लिए फ़ोन अनलॉक करें।"
    }

    data object Auth : Handoff {
        override val en = "This screen wants your PIN, password or fingerprint. Your turn."
        override val hi = "यह स्क्रीन आपका पिन, पासवर्ड या फिंगरप्रिंट माँग रही है। अब आपकी बारी।"
    }

    data class AmbiguousTarget(val target: String, val options: List<String>) : Handoff {
        private val list get() = options.distinct().take(4).joinToString(", ") { "“${it.take(30)}”" }
        override val en get() = "I see more than one “$target” ($list). Tap the one you want."
        override val hi get() = "स्क्रीन पर एक से ज़्यादा “$target” हैं ($list)। जो चाहिए उस पर टैप करें।"
    }

    data object UnsupportedScreen : Handoff {
        override val en = "I can't read this screen. Your turn."
        override val hi = "यह स्क्रीन मैं पढ़ नहीं सकता। अब आपकी बारी।"
    }

    /** FR-41: the wake word wasn't said by the enrolled voice. */
    data object VoiceNotRecognised : Handoff {
        override val en = "Sorry, I don't recognise your voice, so I won't do that. You can do it on the phone yourself."
        override val hi = "माफ़ कीजिए, मैं आपकी आवाज़ नहीं पहचान पाया, इसलिए यह नहीं करूँगा। आप इसे फ़ोन पर खुद कर सकते हैं।"
    }

    data class Permission(val permission: String) : Handoff {
        override val en get() = if (permission == ACCESSIBILITY) "Turn on Skynet in Settings → Accessibility, then try again."
            else "Skynet needs the ${permission.substringAfterLast('.').lowercase().replace('_', ' ')} permission. Allow it in Settings."
        override val hi get() = if (permission == ACCESSIBILITY) "Settings → Accessibility में Skynet चालू करें, फिर दोबारा कहें।"
            else "Skynet को ${permission.substringAfterLast('.').lowercase().replace('_', ' ')} की अनुमति चाहिए। Settings में दें।"
    }

    /** FR-27: a banking / UPI app is in front or targeted. Skynet never reads, taps or types inside it. */
    data class ProtectedApp(val app: String) : Handoff {
        override val en get() = "$app is a protected app: Skynet steps aside while it's open. Do this part yourself."
        override val hi get() = "$app एक सुरक्षित ऐप है: जब यह खुला हो, Skynet हट जाता है। यह हिस्सा आप खुद करें।"
    }

    /** FR-30: a password, OTP or PIN field. Skynet never types into it or reads it. */
    data object SecretField : Handoff {
        override val en = "That's a password, OTP or PIN field. Please type it yourself."
        override val hi = "यह पासवर्ड, OTP या पिन की जगह है। इसे आप खुद लिखें।"
    }

    companion object {
        /** Not a runtime permission: Skynet's accessibility service. */
        const val ACCESSIBILITY = "accessibility"
        const val CALL_PHONE = "android.permission.CALL_PHONE"
    }
}
