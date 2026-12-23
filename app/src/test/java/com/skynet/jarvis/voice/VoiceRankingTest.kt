/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import com.skynet.jarvis.voice.VoiceInfo.Companion.QUALITY_HIGH
import com.skynet.jarvis.voice.VoiceInfo.Companion.QUALITY_LOW
import com.skynet.jarvis.voice.VoiceInfo.Companion.QUALITY_NORMAL
import com.skynet.jarvis.voice.VoiceInfo.Companion.QUALITY_VERY_HIGH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceRankingTest {
    // Shaped like real Google / Samsung engine voice lists.
    private val google = listOf(
        VoiceInfo("en-in-x-ene-network", "en", "IN", QUALITY_VERY_HIGH, networkRequired = true),
        VoiceInfo("en-in-x-ene-local", "en", "IN", QUALITY_HIGH),
        VoiceInfo("en-in-x-end-local", "en", "IN", QUALITY_HIGH, latency = VoiceInfo.LATENCY_LOW),
        VoiceInfo("en-us-x-tpf-local", "en", "US", QUALITY_VERY_HIGH),
        VoiceInfo("en-gb-x-gba-local", "en", "GB", QUALITY_HIGH),
        VoiceInfo("en-au-x-aub-local", "en", "AU", QUALITY_HIGH),
        VoiceInfo("en-IN-language", "en", "IN", QUALITY_NORMAL, notInstalled = true),
        VoiceInfo("hi-in-x-hia-network", "hi", "IN", QUALITY_VERY_HIGH, networkRequired = true),
        VoiceInfo("hi-in-x-hid-local", "hi", "IN", QUALITY_HIGH),
        VoiceInfo("hi-in-x-hie-legacy", "hi", "IN", QUALITY_VERY_HIGH),
    )

    @Test fun neverPicksANetworkVoice() {
        listOf("en", "hi").forEach { lang ->
            VoiceRanking.rank(google, lang).forEach { assertFalse(it.name, it.networkRequired || "network" in it.name) }
        }
        // even when it's the only one, or the owner picked it
        val onlyNetwork = listOf(VoiceInfo("x", "en", "IN", QUALITY_VERY_HIGH, networkRequired = true))
        assertNull(VoiceRanking.best(onlyNetwork, "en"))
        assertNull(VoiceRanking.choose(onlyNetwork, "en", "x"))
        assertEquals("en-in-x-end-local", VoiceRanking.choose(google, "en", "en-in-x-ene-network")?.name)
    }

    @Test fun prefersIndianEnglishAmongHighQualityVoices() {
        val ranked = VoiceRanking.rank(google, "en").map { it.name }
        // en-IN (lower latency first), then en-US, en-GB, others
        assertEquals(listOf("en-in-x-end-local", "en-in-x-ene-local", "en-us-x-tpf-local", "en-gb-x-gba-local", "en-au-x-aub-local"), ranked)
    }

    @Test fun skipsLegacyAndNotInstalledVoices() {
        val names = VoiceRanking.rank(google, "hi").map { it.name }
        assertEquals(listOf("hi-in-x-hid-local"), names)
        assertFalse(VoiceRanking.rank(google, "en").any { it.name == "en-IN-language" })
    }

    @Test fun qualityBeatsAccentWhenTheAccentOnlyHasBasicVoices() {
        val voices = listOf(
            VoiceInfo("samsung-en-IN-low", "en", "IN", QUALITY_LOW),
            VoiceInfo("samsung-en-US-high", "en", "US", QUALITY_HIGH),
        )
        assertEquals("samsung-en-US-high", VoiceRanking.best(voices, "en")?.name)
        // both basic → accent decides
        val basic = listOf(VoiceInfo("a", "en", "US", QUALITY_NORMAL), VoiceInfo("b", "en", "IN", QUALITY_LOW))
        assertEquals("b", VoiceRanking.best(basic, "en")?.name)
    }

    @Test fun honoursTheOwnersPick() {
        assertEquals("en-gb-x-gba-local", VoiceRanking.choose(google, "en", "en-gb-x-gba-local")?.name)
        // a stale pick (voice removed) or one from the other language falls back to the best
        assertEquals("en-in-x-end-local", VoiceRanking.choose(google, "en", "gone")?.name)
        assertEquals("en-in-x-end-local", VoiceRanking.choose(google, "en", "hi-in-x-hid-local")?.name)
        assertEquals("en-in-x-end-local", VoiceRanking.choose(google, "en", "")?.name)
    }

    @Test fun handlesThreeLetterLanguageCodes() {
        val samsung = listOf(VoiceInfo("SMTl01", "hin", "IND", QUALITY_HIGH), VoiceInfo("SMTm02", "eng", "USA", QUALITY_HIGH))
        assertEquals("SMTl01", VoiceRanking.best(samsung, "hi")?.name)
        assertEquals("SMTm02", VoiceRanking.best(samsung, "en")?.name)
    }

    @Test fun suggestsBetterVoicesOnlyWhenNeeded() {
        assertFalse(VoiceRanking.needsBetterVoice(google, "en"))
        assertFalse(VoiceRanking.needsBetterVoice(google, "hi"))
        assertTrue(VoiceRanking.needsBetterVoice(listOf(VoiceInfo("a", "hi", "IN", QUALITY_NORMAL)), "hi"))
        assertTrue(VoiceRanking.needsBetterVoice(emptyList(), "hi"))
    }

    @Test fun labelsAreShort() {
        assertEquals("en-IN · high · ene", VoiceInfo("en-in-x-ene-local", "en", "IN", QUALITY_HIGH).label)
        assertEquals("hi-IN · very high · smtl01", VoiceInfo("SMTl01", "hi", "IN", QUALITY_VERY_HIGH).label)
    }
}
