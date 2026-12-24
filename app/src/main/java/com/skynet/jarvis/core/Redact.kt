/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

/**
 * THE redactor (FR-22). The execution trace, the debug log (and logcat), the log export, the stored
 * receipts and the internet log all scrub private content through here; nothing keeps its own copy.
 * Pure Kotlin, JVM-tested (RedactTest).
 *
 * [text] hides everything private: phone numbers, UPI ids, e-mail addresses, amounts, quoted message
 * bodies / typed text, contact names you mark private, and URL query strings / credentials.
 * [content] hides only message bodies and typed text (receipts keep amounts and names: they are yours).
 */
object Redact {
    const val PHONE = "‹phone›"
    const val UPI = "‹upi›"
    const val EMAIL = "‹email›"
    const val AMOUNT = "‹amount›"
    const val TEXT = "‹text›"
    const val CONTACT = "‹contact›"

    private val ic = RegexOption.IGNORE_CASE

    private val urlRx = Regex("https?://[^\\s\"'<>]+", ic)
    private val emailRx = Regex("(?<![\\w.+-])[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+")
    /** UPI handle: name@bank, no dot after the @ (that would be an e-mail). */
    private val upiRx = Regex("(?<![\\w.+-])[\\w.-]{2,}@[a-z][a-z0-9]{1,}(?![\\w.@])", ic)
    private val amountRx = listOf(
        Regex("(?:₹|\\brs\\.?|\\binr)\\s?\\d[\\d,]*(?:\\.\\d+)?", ic),
        Regex("\\b\\d[\\d,]*(?:\\.\\d+)?\\s?(?:rupees?|rupaye|rupay|rupiya|rupiye)\\b", ic),
        Regex("\\d[\\d,]*(?:\\.\\d+)?\\s?(?:रुपये|रुपए|रूपये|रुपया)"),
    )
    /** 10–13 digits, optionally with a +country code and single spaces/hyphens; never part of a time or decimal. */
    private val phoneRx = Regex("(?<![\\w:.+])(?:\\+\\d{1,3}[\\s-]?)?(?:\\d[\\s-]?){9,12}\\d(?![\\w:])")
    private val quotedRx = listOf(Regex("\"[^\"\\n]*\""), Regex("“[^”\\n]*”"), Regex("‘[^’\\n]*’"), Regex("«[^»\\n]*»"))

    /** Everything private. [names] = contact names marked private (whole words, any case). */
    fun text(s: String, names: Collection<String> = emptyList()): String {
        if (s.isEmpty()) return s
        var out = urlRx.replace(s) { url(it.value) }
        out = emailRx.replace(out, EMAIL)
        out = upiRx.replace(out, UPI)
        amountRx.forEach { out = it.replace(out, AMOUNT) }
        out = phoneRx.replace(out) { m -> if (m.value.count(Char::isDigit) in 10..13) PHONE else m.value }
        out = content(out)
        return names(out, names)
    }

    /** Only message bodies and typed text (anything in quotes). */
    fun content(s: String): String {
        var out = s
        quotedRx.forEach { out = it.replace(out, TEXT) }
        return out
    }

    /** No query string (CDN URLs carry signatures) and no user:password@. */
    fun url(u: String): String {
        val noCreds = u.replace(Regex("^(https?://)[^/@\\s]*@", ic), "$1")
        val q = noCreds.indexOf('?')
        return if (q < 0) noCreds else noCreds.substring(0, q) + "?…"
    }

    private fun names(s: String, names: Collection<String>): String {
        var out = s
        names.map { it.trim() }.filter { it.length >= 2 }.distinct().sortedByDescending { it.length }.forEach { n ->
            out = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(n)}(?![\\p{L}\\p{N}])", ic).replace(out, CONTACT)
        }
        return out
    }
}
