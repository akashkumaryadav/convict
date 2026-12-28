/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.actions

import android.content.Intent
import android.net.Uri
import com.skynet.jarvis.core.Prefs
import java.util.Locale

/**
 * Opens your UPI app with payee + amount pre-filled. The UPI app itself asks for
 * PIN / biometric — Skynet never confirms a payment on its own, by design.
 */
object Upi {
    fun intent(prefs: Prefs, vpa: String, name: String, amount: Double?, note: String? = null): Intent {
        val uri = Uri.Builder().scheme("upi").authority("pay")
            .appendQueryParameter("pa", vpa)
            .appendQueryParameter("pn", name)
            .appendQueryParameter("cu", "INR")
            .apply {
                amount?.let { appendQueryParameter("am", String.format(Locale.US, "%.2f", it)) }
                note?.let { appendQueryParameter("tn", it) }
            }
            .build()
        return Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
            prefs.upiPackage.takeIf { it.isNotBlank() }?.let { setPackage(it) }
        }
    }

    /** FR-28: if it opens a protected app (BHIM), Skynet steps aside (accessibility off) first. */
    suspend fun launch(prefs: Prefs, vpa: String, name: String, amount: Double?, note: String? = null) =
        com.skynet.jarvis.safety.BankingMode.launch(intent(prefs, vpa, name, amount, note))
}
