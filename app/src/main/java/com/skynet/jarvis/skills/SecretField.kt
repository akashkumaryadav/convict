/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.os.UiNode

/**
 * Password, PIN and OTP fields (FR-30, FR-40): never recorded, never learned, never typed by a replay.
 * `isPassword` from the framework, plus the field's hint / id / description (OTP and UPI PIN boxes
 * are often plain number fields).
 *
 * TODO(merge): WS1 adds `safety/SecretFields`; consolidate onto it when the workstreams merge
 * (one policy, one place), keeping these JVM tests.
 */
object SecretField {
    private val words = Regex(
        "password|passcode|passwd|pass\\s?word|one[\\s-]?time|verification\\s+code|security\\s+code|" +
            "(?<![a-z])(pin|mpin|upi\\s?pin|otp|cvv|cvc|pwd)(?![a-z])|पासवर्ड|पिन|ओटीपी|कोड डालें",
        RegexOption.IGNORE_CASE,
    )

    /** [password] = the node's isPassword flag. */
    fun isSecret(password: Boolean, hint: String, viewId: String, desc: String = ""): Boolean =
        password || words.containsMatchIn(hint) || words.containsMatchIn(viewId.replace('_', ' ')) || words.containsMatchIn(desc)

    fun isSecret(n: UiNode): Boolean = isSecret(n.password, n.hint, n.viewId, if (n.editable) n.desc else "")
}
