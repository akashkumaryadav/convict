/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.actions

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.skynet.jarvis.core.Prefs
import kotlinx.coroutines.delay

/**
 * Proactive WhatsApp sending (personal accounts have no API):
 * deep link opens the chat with text pre-filled → accessibility taps Send → Back.
 * Replies to an incoming message use the notification's Reply action instead (see ReplyCache),
 * which works even when locked.
 */
object WhatsApp {
    const val PKG = "com.whatsapp"

    fun canAutomate(ctx: Context): Boolean {
        val km = ctx.getSystemService(KeyguardManager::class.java)
        return !km.isKeyguardLocked && JarvisAccessibilityService.instance != null
    }

    suspend fun send(ctx: Context, prefs: Prefs, phone: String, text: String) {
        val digits = phone.filter(Char::isDigit).let {
            when {
                it.length == 10 -> prefs.countryCode + it
                it.length == 11 && it.startsWith("0") -> prefs.countryCode + it.drop(1)
                it.startsWith("00") -> it.drop(2)
                else -> it
            }
        }
        val uri = Uri.parse("https://api.whatsapp.com/send?phone=$digits&text=${Uri.encode(text)}")
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, uri)
                .setPackage(PKG)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
        val a11y = JarvisAccessibilityService.instance ?: error("Accessibility service is off")
        val sent = a11y.clickWhenAvailable(
            packageName = PKG,
            viewIds = listOf("$PKG:id/send", "$PKG:id/send_container"),
            descriptions = listOf("Send", "भेजें"),
            timeoutMs = 10_000,
        )
        delay(700)
        a11y.back()
        delay(400)
        if (!sent) error("Couldn't find WhatsApp's Send button")
    }
}
