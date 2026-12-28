/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.safety

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretFieldsTest {
    private fun field(hint: String = "", viewId: String = "", desc: String = "", password: Boolean = false, editable: Boolean = true) =
        SecretFields.isSecret(password = password, editable = editable, hint = hint, viewId = viewId, desc = desc)

    @Test fun passwordFieldsAreAlwaysSecret() {
        assertTrue(field(password = true))
        assertTrue(field(password = true, editable = false)) // some apps draw PIN dots in a non-editable view
    }

    @Test fun englishHintsIdsAndLabels() {
        listOf("Password", "Enter password", "Passcode", "Enter OTP", "One-time password", "6-digit code (OTP)",
            "Verification code", "Enter UPI PIN", "MPIN", "4 digit PIN", "CVV", "Card security code", "ATM PIN")
            .forEach { assertTrue(it, field(hint = it)) }
        listOf("et_password", "otpView", "pinEntry", "mpinEditText", "upi_pin_input", "cvv", "txtPwd", "etOtp1")
            .forEach { assertTrue(it, field(viewId = it)) }
        assertTrue(field(desc = "Enter your 6 digit UPI PIN"))
    }

    @Test fun hindiAndHinglish() {
        listOf("पासवर्ड डालें", "ओटीपी दर्ज करें", "यूपीआई पिन", "अपना पिन डालें", "सीवीवी", "otp daalein", "pin daalo")
            .forEach { assertTrue(it, field(hint = it)) }
    }

    @Test fun ordinaryFieldsAreNot() {
        listOf("Search", "Message", "Name", "Amount", "Enter UPI ID", "Shipping address", "Pinned chats", "Spinner",
            "Pincode", "PIN code", "Area PIN code", "पिन कोड", "Mobile number", "Pinterest")
            .forEach { assertFalse(it, field(hint = it)) }
        assertFalse(field(viewId = "search_src_text"))
        assertFalse(field(viewId = "spinnerView"))
        assertFalse(field(viewId = "pincode_input"))
    }

    @Test fun labelsOutsideAFieldAreNotSecret() {
        // The text "Enter UPI PIN" above the keypad is a label, not a field: it is the auth prompt (Preflight).
        assertFalse(field(hint = "Enter UPI PIN", editable = false))
    }

    @Test fun maskHidesContentButKeepsEmptiness() {
        assertEquals(SecretFields.MASK, SecretFields.mask("123456"))
        assertEquals("", SecretFields.mask(""))
    }
}
