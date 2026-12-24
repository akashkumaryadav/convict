/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.content.Context
import android.net.Uri
import android.os.Build
import com.skynet.jarvis.BuildConfig
import com.skynet.jarvis.actions.A11y
import com.skynet.jarvis.audit.Audit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes the debug log, access log and internet log to a file YOU pick (Android's save dialog).
 * Skynet itself never uploads it. Tokens are never logged, so they can't end up in the file.
 * Private details (phone numbers, UPI ids, amounts, message bodies, typed text, saved contact names)
 * are redacted through [Redact] unless you tick "include private details" (FR-22).
 */
object LogExport {
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun suggestedName() = "skynet-logs-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"

    suspend fun build(ctx: Context, includePrivate: Boolean = false): String = withContext(Dispatchers.IO) {
        val g = JarvisApp.graph
        val names = DebugLog.privateNames
        fun p(s: String) = if (includePrivate) s else Redact.text(s, names)
        buildString {
            appendLine("Skynet ${BuildConfig.VERSION_NAME} · log export · ${fmt.format(Date())}")
            appendLine(Author.COPYRIGHT)
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Accessibility: ${A11y.state(ctx)} · self-heal permission: ${A11y.canSelfHeal(ctx)}")
            appendLine("Kill switch off: ${KillSwitch.isOff(ctx)}")
            appendLine(if (includePrivate) "Note: INCLUDES private details (names, numbers, message previews). Share carefully."
                else "Private details redacted (phone numbers, UPI ids, amounts, message text, saved contact names).")
            appendLine()

            appendLine("===== DEBUG LOG (this session, newest first) =====")
            DebugLog.entries.value.forEach { appendLine("${fmt.format(Date(it.time))}  ${it.tag.padEnd(8)} ${it.text(includePrivate)}") }
            appendLine()

            appendLine("===== ACCESS LOG (newest first) =====")
            if (Audit.ready) Audit.dao().observe(5000).first().forEach {
                appendLine("${fmt.format(Date(it.time))}  ${it.severity.padEnd(10)} ${it.category.padEnd(13)} ${p(it.what)}" +
                    (it.detail?.let { d -> " — ${p(d)}" } ?: "") + (it.source?.let { s -> "  [by $s]" } ?: ""))
            }
            appendLine()

            appendLine("===== INTERNET LOG (newest first) =====")
            g.netLog.observe(2000).first().forEach {
                appendLine("${fmt.format(Date(it.time))}  ${it.status}  ${it.method} ${it.url}  ↓${it.bytesIn}B ↑≈${it.bytesOutApprox}B " +
                    "${it.durationMs}ms · ${it.purpose}${it.note?.let { n -> " · ${p(n)}" } ?: ""}")
            }
        }
    }

    suspend fun writeTo(ctx: Context, uri: Uri, includePrivate: Boolean = false): Int = withContext(Dispatchers.IO) {
        val text = build(ctx, includePrivate)
        ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
            ?: error("Couldn't open the file")
        com.skynet.jarvis.audit.Audit.record(com.skynet.jarvis.audit.Category.OTHER, "You exported the logs", "${text.length / 1024} KB" + if (includePrivate) " · with private details" else "", dedupeMs = 0)
        text.length
    }
}
