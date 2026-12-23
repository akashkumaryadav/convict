/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.net

import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category

/**
 * Skynet never goes online unless you just said yes. Each "Allow" in the consent dialog opens a
 * short window for one named purpose; [Net] refuses (and logs a BLOCKED event) without it.
 * Grants live in memory only, so a restart always asks again.
 */
object NetConsent {
    data class Grant(val purpose: String, val until: Long)

    @Volatile private var grants: List<Grant> = emptyList()

    /** Called only from the consent dialog's Allow button. */
    fun grant(purpose: String, minutes: Int = 240) {
        val g = Grant(purpose, System.currentTimeMillis() + minutes * 60_000L)
        grants = grants.filter { it.until > System.currentTimeMillis() && it.purpose != purpose } + g
        Audit.record(Category.NETWORK, "You allowed: $purpose", "for $minutes min")
    }

    fun isGranted(purpose: String): Boolean =
        grants.any { it.purpose == purpose && it.until > System.currentTimeMillis() }

    fun revokeAll() {
        if (grants.isNotEmpty()) Audit.record(Category.NETWORK, "All internet permissions revoked")
        grants = emptyList()
    }

    fun active(): List<Grant> = grants.filter { it.until > System.currentTimeMillis() }

    /** What a model download sends, shown in the consent dialog. */
    fun disclosure(host: String, sendsToken: Boolean): String = buildString {
        append("Connects to: $host (HTTPS)\n")
        append("Sends: the file request")
        if (sendsToken) append(" + your Hugging Face token (to huggingface.co only)")
        append(", and the generic app name \"Skynet-ModelDownloader\".\n")
        append("Never sends: contacts, messages, location, transactions, your name or anything else about you.\n")
        append("Every request is written to the internet log.")
    }

    /** Large gaps between Android's traffic counter and the internet log mean traffic that bypassed [Net]. */
    suspend fun checkTraffic(dao: NetLogDao) {
        val a = dao.audit()
        val gap = (a.osRx - a.loggedRx) + (a.osTx - a.loggedTxApprox)
        val allowed = 2_000_000L + (a.loggedRx + a.loggedTxApprox) / 10 // TLS/header overhead
        if (gap > allowed && gap > lastReportedGap + 1_000_000L) {
            lastReportedGap = gap
            Audit.suspicious(Category.NETWORK, "Unlogged internet traffic",
                "${gap / 1000} KB more than the internet log accounts for since boot")
        }
    }

    @Volatile private var lastReportedGap = 0L
}
