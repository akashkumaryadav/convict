/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiFingerprintTest {
    private val home = WifiFingerprint(
        gateways = setOf("192.168.29.1"), dhcp = setOf("192.168.29.1"), dns = setOf("192.168.29.1"),
        domains = emptySet(), v6 = setOf("2405:201:5c0a:1b2c"),
    )

    @Test fun sameNetworkMatches() = assertTrue(WifiFingerprint.matches(home, home))

    @Test fun rotatedIpv6PrefixStillMatchesOnIpv4() {
        val now = home.copy(v6 = setOf("2405:201:5c0a:9999"))
        assertTrue(WifiFingerprint.matches(home, now))
        assertTrue(WifiFingerprint.score(home, now) < WifiFingerprint.score(home, home))
    }

    @Test fun differentGatewayNeverMatches() {
        val office = WifiFingerprint(setOf("10.0.0.1"), setOf("10.0.0.1"), setOf("192.168.29.1"), v6 = home.v6)
        assertEquals(0, WifiFingerprint.score(home, office))
        assertFalse(WifiFingerprint.matches(home, office))
    }

    @Test fun gatewayAloneIsNotEnough() {
        val cafe = WifiFingerprint(gateways = setOf("192.168.29.1"), dns = setOf("8.8.8.8"))
        assertFalse(WifiFingerprint.matches(home, cafe))
    }

    @Test fun encodeDecodeRoundTrip() {
        val list = listOf(home, home.copy(gateways = setOf("10.0.0.1"), domains = setOf("lan")))
        assertEquals(list, WifiFingerprint.decodeAll(WifiFingerprint.encodeAll(list)))
        assertNull(WifiFingerprint.decode(""))
        assertEquals(1, WifiFingerprint.bestMatch(list, list[1]))
        assertEquals(-1, WifiFingerprint.bestMatch(list, WifiFingerprint(gateways = setOf("172.16.0.1"), dhcp = setOf("172.16.0.1"))))
    }

    @Test fun mergeKeepsNewestCapped() {
        var f = home
        (1..6).forEach { f = f.merge(home.copy(v6 = setOf("2405:201:5c0a:000$it"))) }
        assertEquals(4, f.v6.size)
        assertTrue("2405:201:5c0a:0006" in f.v6)
    }

    @Test fun v6PrefixSkipsLinkLocal() {
        val ll = ByteArray(16).also { it[0] = 0xfe.toByte(); it[1] = 0x80.toByte() }
        assertNull(WifiFingerprint.v6Prefix(ll))
        val g = byteArrayOf(0x24, 0x05, 0x02, 0x01, 0x5c, 0x0a, 0x1b, 0x2c, 0, 0, 0, 0, 0, 0, 0, 1)
        assertEquals("2405:201:5c0a:1b2c", WifiFingerprint.v6Prefix(g))
    }

    @Test fun strength() {
        assertEquals("strong", home.strength)
        assertEquals("medium", home.copy(v6 = emptySet()).strength)
    }
}
