/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.safety

/**
 * FR-30, the one classification of secret fields: password boxes (`isPassword`) and fields whose hint,
 * view id or label asks for an OTP, PIN, UPI PIN, CVV or passcode (English, Hinglish, Hindi).
 * Skynet never types into, taps into, reads, records or speaks their contents. Used by the screen
 * snapshot (os/Screen), Preflight and anything that records what is on screen.
 */
object SecretFields {
    /** What a secret field's text becomes in every snapshot. */
    const val MASK = "•••"

    /**
     * @param editable only editable fields are classified by their words; the text "Enter UPI PIN" above
     *                 a keypad is a label (the auth-prompt check in Preflight covers that screen).
     */
    fun isSecret(password: Boolean, editable: Boolean, hint: String, viewId: String, desc: String): Boolean {
        if (password) return true
        if (!editable) return false
        return sequenceOf(hint, viewId, desc).any { it.isNotBlank() && secretWords(it) }
    }

    fun mask(text: String): String = if (text.isEmpty()) text else MASK

    private val en = Regex(
        "\\b(password|passwd|passcode|pass code|pwd|otp|one time (password|code|pin)|verification code|security code|" +
            "cvv2?|cvc|mpin|tpin|upi pin|atm pin|pin)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val hi = Regex("पासवर्ड|ओटीपी|पासकोड|सीवीवी|एमपिन|गुप्त (कोड|संख्या|पिन)|पिन")
    /** "PIN code" / "pincode" in India is the postal code. */
    private val postal = Regex("\\bpin ?codes?\\b|पिन ?कोड", RegexOption.IGNORE_CASE)

    private fun secretWords(raw: String): Boolean {
        val s = postal.replace(words(raw), " ")
        return en.containsMatchIn(s) || hi.containsMatchIn(s)
    }

    /** "mpinEditText" → "mpin Edit Text", "et_otp1" → "et otp 1", "One-time" → "One time". */
    private fun words(s: String): String = s
        .replace(Regex("([a-z])([A-Z])"), "$1 $2")
        .replace(Regex("([A-Za-z])([0-9])|([0-9])([A-Za-z])")) { m ->
            if (m.groupValues[1].isNotEmpty()) "${m.groupValues[1]} ${m.groupValues[2]}" else "${m.groupValues[3]} ${m.groupValues[4]}"
        }
        .replace(Regex("[_\\-./:]+"), " ")
}
