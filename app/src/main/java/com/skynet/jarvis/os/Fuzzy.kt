/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

/**
 * Language-agnostic "does what the user said look like this label" scoring, 0..100.
 * Shared by app matching and on-screen element matching. Pure Kotlin.
 */
object Fuzzy {
    /** Precomputed forms of a label, so matching hundreds of labels stays well under a millisecond each. */
    class Key(val raw: String) {
        val norm: String = Translit.norm(raw)
        val words: List<String> = Translit.words(raw)
        val phonetic: String = Translit.phonetic(raw)
        val wordKeys: List<String> = words.map(Translit::phonetic)
        val devanagari: Boolean = Translit.hasDevanagari(raw)
    }

    fun key(s: String) = Key(s)

    /** Higher is better; 0 = no resemblance. Thresholds: >=80 confident, >=55 plausible. */
    fun score(q: Key, c: Key): Int {
        val qn = q.norm
        val cn = c.norm
        if (qn.isEmpty() || cn.isEmpty()) return 0
        if (qn == cn) return 100
        val qp = q.phonetic
        val cp = c.phonetic
        // Sound-alike is strong evidence across scripts ("व्हाट्सएप" vs WhatsApp), weaker within Latin ("calc" vs Clock).
        if (qp.length >= 2 && qp == cp) return if (q.devanagari) 90 else 72
        // Whole words: "music" in "YouTube Music", or the query's words all present.
        if (q.words.size > 1 && q.words.all { w -> c.words.any { it == w } }) return 86
        if (qn.length >= 3 && cn.startsWith(qn)) return 80 + (10 * qn.length / cn.length).coerceAtMost(9)
        if (c.words.any { it == qn }) return 78
        if (qn.length >= 3 && c.words.any { it.startsWith(qn) }) return 74
        if (qn.length >= 4 && qn in cn) return 68
        if (qp.length >= 3 && cp.startsWith(qp)) return 64
        if (qp.length >= 2 && c.wordKeys.any { it == qp }) return 62
        if (cn.length >= 4 && qn.length > cn.length && qn.startsWith(cn)) return 60 // "instagramapp" vs "instagram"
        if (qn.length >= 4) {
            val d = editDistance(qn, cn, maxOf(1, qn.length / 4))
            if (d >= 0) return 58 - d * 4
        }
        if (qp.length >= 3) {
            val d = editDistance(qp, cp, 1)
            // Long sound keys one sound apart ("यूट्यूब म्यूजिक" ytbmjk vs YouTube Music ytbmsk) are plausible.
            if (d >= 0) return if (qp.length >= 5) 57 else 50 - d * 4
        }
        if (qn.length in 2..5 && isSubsequence(qn, cn) && qn[0] == cn[0]) return 40 + 10 * qn.length / cn.length
        return 0
    }

    fun score(query: String, candidate: String) = score(Key(query), Key(candidate))

    /** Levenshtein distance, or -1 if it exceeds [max] (early exit keeps it cheap). */
    fun editDistance(a: String, b: String, max: Int = Int.MAX_VALUE): Int {
        if (kotlin.math.abs(a.length - b.length) > max) return -1
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            var rowMin = d[0]
            for (j in 1..b.length) {
                val t = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = t
                if (d[j] < rowMin) rowMin = d[j]
            }
            if (rowMin > max) return -1
        }
        return d[b.length].takeIf { it <= max } ?: -1
    }

    fun isSubsequence(q: String, s: String): Boolean {
        var i = 0
        for (ch in s) if (i < q.length && q[i] == ch) i++
        return i == q.length
    }
}
