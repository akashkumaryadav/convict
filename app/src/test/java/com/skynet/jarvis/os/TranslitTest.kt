/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TranslitTest {
    @Test fun romanises() {
        assertEquals("yutyub", Translit.toRoman("यूट्यूब"))
        assertEquals("instagram", Translit.toRoman("इंस्टाग्राम"))
        assertEquals("na", Translit.toRoman("न"))
        assertEquals("zomaito", Translit.toRoman("ज़ोमैटो"))
        assertEquals("YouTube", Translit.toRoman("YouTube")) // Latin untouched
    }

    @Test fun phoneticKeysMatchAcrossScripts() {
        val pairs = listOf(
            "यूट्यूब" to "YouTube", "व्हाट्सएप" to "WhatsApp", "व्हाट्सऐप" to "WhatsApp", "इंस्टाग्राम" to "Instagram",
            "फेसबुक" to "Facebook", "स्पॉटिफाई" to "Spotify", "नेटफ्लिक्स" to "Netflix", "गूगल" to "Google",
            "ज़ोमैटो" to "Zomato", "जोमैटो" to "Zomato", "अमेज़न" to "Amazon", "फ्लिपकार्ट" to "Flipkart",
            "पेटीएम" to "Paytm", "फोनपे" to "PhonePe", "कैमरा" to "Camera", "सेटिंग्स" to "Settings",
            "टेलीग्राम" to "Telegram", "स्विगी" to "Swiggy", "क्रोम" to "Chrome", "एक्स" to "X", "मैप्स" to "Maps",
            "हॉटस्टार" to "Hotstar", "कैलकुलेटर" to "Calculator", "स्नैपचैट" to "Snapchat", "लिंक्डइन" to "LinkedIn",
        )
        for ((hi, en) in pairs) assertEquals("$hi vs $en", Translit.phonetic(en), Translit.phonetic(hi))
    }

    @Test fun phoneticKeepsDifferentNamesApart() {
        assertNotEquals(Translit.phonetic("Instagram"), Translit.phonetic("Telegram"))
        assertNotEquals(Translit.phonetic("Maps"), Translit.phonetic("Messages"))
    }

    @Test fun wordsSplitCamelCase() = assertEquals(listOf("you", "tube", "music"), Translit.words("YouTube Music"))
}
