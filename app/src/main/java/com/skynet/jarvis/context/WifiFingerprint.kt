/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

/**
 * Identifies the home Wi-Fi without its name. With location off Android hides the SSID/BSSID, but
 * a network's link properties stay readable: default gateway, DHCP server, DNS servers, search
 * domains and the IPv6 /64 prefix the router hands out. Together they are a good fingerprint;
 * the IPv6 prefix (unique per ISP line) is the strongest part.
 *
 * Pure Kotlin (no Android types) so matching is unit-tested.
 */
data class WifiFingerprint(
    val gateways: Set<String> = emptySet(),
    val dhcp: Set<String> = emptySet(),
    val dns: Set<String> = emptySet(),
    val domains: Set<String> = emptySet(),
    /** IPv6 /64 prefixes of global/ULA addresses, e.g. "2401:4900:1c2a:5b10". */
    val v6: Set<String> = emptySet(),
) {
    val isEmpty get() = gateways.isEmpty() && dhcp.isEmpty() && dns.isEmpty() && v6.isEmpty()

    /** "strong" if an IPv6 prefix is present; IPv4-only fingerprints can collide with another router on factory defaults. */
    val strength: String get() = when {
        v6.isNotEmpty() -> "strong"
        gateways.isNotEmpty() && (dhcp.isNotEmpty() || dns.isNotEmpty()) -> "medium"
        else -> "weak"
    }

    fun encode(): String = listOf("g" to gateways, "h" to dhcp, "n" to dns, "d" to domains, "6" to v6)
        .joinToString(";") { (k, v) -> k + "=" + v.joinToString(",") }

    /** Learn: keep what's new (e.g. a rotated IPv6 prefix), capped so it can't grow forever. */
    fun merge(newer: WifiFingerprint): WifiFingerprint = WifiFingerprint(
        cap(gateways, newer.gateways), cap(dhcp, newer.dhcp), cap(dns, newer.dns),
        cap(domains, newer.domains), cap(v6, newer.v6),
    )

    companion object {
        const val MATCH_SCORE = 3
        private const val CAP = 4

        /** Newest first, then older entries, at most [CAP]. */
        private fun cap(old: Set<String>, new: Set<String>): Set<String> = LinkedHashSet<String>().apply {
            addAll(new); addAll(old)
        }.take(CAP).toCollection(LinkedHashSet())

        fun decode(s: String): WifiFingerprint? {
            if (s.isBlank()) return null
            val m = s.split(';').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else part.substring(0, i) to part.substring(i + 1).split(',').filter { it.isNotBlank() }.toSet()
            }.toMap()
            return WifiFingerprint(m["g"].orEmpty(), m["h"].orEmpty(), m["n"].orEmpty(), m["d"].orEmpty(), m["6"].orEmpty())
                .takeIf { !it.isEmpty }
        }

        fun decodeAll(s: String): List<WifiFingerprint> = s.split('|').mapNotNull(::decode)
        fun encodeAll(list: List<WifiFingerprint>): String = list.joinToString("|") { it.encode() }

        /** First 64 bits of an IPv6 address as 4 lowercase hex groups; null for link-local/invalid. */
        fun v6Prefix(bytes: ByteArray): String? {
            if (bytes.size != 16) return null
            val first = bytes[0].toInt() and 0xff
            val second = bytes[1].toInt() and 0xff
            if (first == 0xfe && (second and 0xc0) == 0x80) return null // fe80::/10 link-local: same everywhere
            return (0 until 4).joinToString(":") { i ->
                Integer.toHexString(((bytes[2 * i].toInt() and 0xff) shl 8) or (bytes[2 * i + 1].toInt() and 0xff))
            }
        }

        /**
         * Similarity of [now] to a remembered [home] fingerprint.
         * The gateway must match (if both know one). Points: IPv6 prefix 3, gateway 2,
         * DHCP server 1, DNS 1, search domain 1. A different IPv6 prefix costs 1 (prefixes can rotate).
         */
        fun score(home: WifiFingerprint, now: WifiFingerprint): Int {
            val gwKnown = home.gateways.isNotEmpty() && now.gateways.isNotEmpty()
            val gw = home.gateways.intersect(now.gateways).isNotEmpty()
            if (gwKnown && !gw) return 0
            var s = 0
            if (gw) s += 2
            if (home.v6.isNotEmpty() && now.v6.isNotEmpty()) s += if (home.v6.intersect(now.v6).isNotEmpty()) 3 else -1
            if (home.dhcp.intersect(now.dhcp).isNotEmpty()) s += 1
            if (home.dns.intersect(now.dns).isNotEmpty()) s += 1
            if (home.domains.intersect(now.domains).isNotEmpty()) s += 1
            return s.coerceAtLeast(0)
        }

        fun matches(home: WifiFingerprint, now: WifiFingerprint) = score(home, now) >= MATCH_SCORE

        /** Index of the best-matching remembered fingerprint, or -1. */
        fun bestMatch(homes: List<WifiFingerprint>, now: WifiFingerprint): Int =
            homes.indices.filter { matches(homes[it], now) }.maxByOrNull { score(homes[it], now) } ?: -1
    }
}
