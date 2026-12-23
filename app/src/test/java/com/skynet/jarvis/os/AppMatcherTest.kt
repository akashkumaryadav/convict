/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMatcherTest {
    private val installed = listOf(
        "YouTube" to "com.google.android.youtube", "YouTube Music" to "com.google.android.apps.youtube.music",
        "WhatsApp" to "com.whatsapp", "WhatsApp Business" to "com.whatsapp.w4b", "Instagram" to "com.instagram.android",
        "Telegram" to "org.telegram.messenger", "Spotify" to "com.spotify.music", "Google Pay" to "com.google.android.apps.nbu.paisa.user",
        "PhonePe" to "com.phonepe.app", "Paytm" to "net.one97.paytm", "X" to "com.twitter.android", "Camera" to "com.sec.android.app.camera",
        "Settings" to "com.android.settings", "Calculator" to "com.sec.android.app.popupcalculator", "Chrome" to "com.android.chrome",
        "Gmail" to "com.google.android.gm", "Maps" to "com.google.android.apps.maps", "Messages" to "com.samsung.android.messaging",
        "Netflix" to "com.netflix.mediaclient", "Zomato" to "com.application.zomato", "Swiggy" to "in.swiggy.android",
        "Facebook" to "com.facebook.katana", "Snapchat" to "com.snapchat.android", "Samsung Notes" to "com.samsung.android.app.notes",
        "Clock" to "com.sec.android.app.clockpackage", "Play Store" to "com.android.vending",
    ).map { (l, p) -> AppEntry(p, l) }
    private val m = AppMatcher(installed)
    private fun best(q: String) = m.match(q)?.app?.label

    @Test fun exactAndCase() {
        assertEquals("YouTube", best("youtube"))
        assertEquals("YouTube", best("You Tube"))
        assertEquals("YouTube Music", best("youtube music"))
        assertEquals("Camera", best("the camera app"))
    }

    @Test fun devanagari() {
        assertEquals("YouTube", best("यूट्यूब"))
        assertEquals("WhatsApp", best("व्हाट्सएप"))
        assertEquals("Instagram", best("इंस्टाग्राम"))
        assertEquals("Spotify", best("स्पॉटिफाई"))
        assertEquals("Settings", best("सेटिंग्स"))
        assertEquals("Zomato", best("जोमैटो"))
        assertEquals("YouTube Music", best("यूट्यूब म्यूजिक"))
        assertEquals("Messages", best("संदेश")) // override list
    }

    @Test fun abbreviationsAndPartials() {
        assertEquals("Instagram", best("insta"))
        assertEquals("Google Pay", best("gpay"))
        assertEquals("YouTube", best("yt"))
        assertEquals("X", best("twitter"))       // package-name word
        assertEquals("Samsung Notes", best("notes"))
        assertEquals("Calculator", best("calc"))
    }

    @Test fun misspellings() {
        assertEquals("WhatsApp", best("watsapp"))
        assertEquals("Instagram", best("instagarm"))
        assertEquals("Spotify", best("spotifi"))
        assertEquals("Netflix", best("netflics"))
    }

    @Test fun noFalsePositives() {
        assertNull(best("door"))
        assertNull(best("goa"))
    }

    @Test fun fastOnHundredsOfApps() {
        val many = (0 until 400).map { AppEntry("com.example.app$it", "Example App Number $it") } + installed
        val big = AppMatcher(many)
        big.match("warmup")
        val t0 = System.nanoTime()
        repeat(20) { big.match("व्हाट्सएप"); big.match("instagarm") }
        val perMatchMs = (System.nanoTime() - t0) / 40 / 1e6
        assertTrue("match took $perMatchMs ms", perMatchMs < 5.0)
    }
}
