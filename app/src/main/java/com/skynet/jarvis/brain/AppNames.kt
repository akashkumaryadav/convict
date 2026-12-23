/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

/** Hindi speech gives app names in Devanagari ("यूट्यूब"); app labels are Latin ("YouTube"). */
object AppNames {
    private val known = mapOf(
        "यूट्यूब" to "YouTube", "यूट्यूब म्यूजिक" to "YouTube Music", "व्हाट्सएप" to "WhatsApp", "व्हाट्सऐप" to "WhatsApp",
        "इंस्टाग्राम" to "Instagram", "इन्स्टाग्राम" to "Instagram", "फेसबुक" to "Facebook", "ट्विटर" to "X", "एक्स" to "X",
        "कैमरा" to "Camera", "गैलरी" to "Gallery", "सेटिंग्स" to "Settings", "सेटिंग" to "Settings", "घड़ी" to "Clock",
        "क्लॉक" to "Clock", "कैलकुलेटर" to "Calculator", "कैलेंडर" to "Calendar", "क्रोम" to "Chrome", "गूगल" to "Google",
        "जीमेल" to "Gmail", "मैप्स" to "Maps", "मैप" to "Maps", "गूगल मैप्स" to "Maps", "गूगल पे" to "GPay", "जीपे" to "GPay",
        "फोनपे" to "PhonePe", "फ़ोनपे" to "PhonePe", "पेटीएम" to "Paytm", "स्पॉटिफाई" to "Spotify", "नेटफ्लिक्स" to "Netflix",
        "अमेज़न" to "Amazon", "अमेजन" to "Amazon", "फ्लिपकार्ट" to "Flipkart", "ज़ोमैटो" to "Zomato", "जोमैटो" to "Zomato",
        "स्विगी" to "Swiggy", "टेलीग्राम" to "Telegram", "संदेश" to "Messages", "मैसेजेस" to "Messages", "फोन" to "Phone",
        "कॉन्टैक्ट्स" to "Contacts", "प्ले स्टोर" to "Play Store", "हॉटस्टार" to "Hotstar", "जियो सिनेमा" to "JioCinema",
    )

    fun latin(name: String): String = known[name.trim()] ?: name.trim()
}
