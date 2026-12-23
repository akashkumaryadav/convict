/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import com.skynet.jarvis.os.Fuzzy
import com.skynet.jarvis.os.Translit

/**
 * Finds the contact a spoken name means when the plain "name contains" lookup fails: names spoken in
 * Devanagari ("विश्वा"), misheard by the recognizer ("बैसा" for Vishwa) or nicknamed by first name.
 * Pure function over display names so it can be unit-tested. Calls are always confirmed with the
 * resolved name, so a loose match can never dial silently.
 */
object ContactMatch {
    /** @return the best display name, or null if nothing is a clear, unique match. */
    fun best(query: String, names: List<String>): String? {
        val q = query.trim()
        if (q.isEmpty() || names.isEmpty()) return null
        val qk = Fuzzy.key(q)
        val scored = names.distinct().map { n ->
            val whole = Fuzzy.score(qk, Fuzzy.key(n))
            val word = Translit.words(n).maxOfOrNull { Fuzzy.score(qk, Fuzzy.key(it)) } ?: 0
            n to maxOf(whole, word)
        }.sortedByDescending { it.second }
        val top = scored.first()
        if (top.second >= 55 && (scored.getOrNull(1)?.second ?: 0) < top.second) return top.first

        // Last resort: Indian-English sound confusions the recognizer makes (b/v/w, s/sh, dropped vowels).
        val lk = loose(q)
        if (lk.length < 2) return null
        val hits = names.distinct().filter { n ->
            Translit.words(n).firstOrNull()?.let { first ->
                val fk = loose(first)
                fk.length >= 2 && Fuzzy.editDistance(lk, fk, 1) in 0..1 && fk[0] == lk[0]
            } ?: false
        }
        return hits.singleOrNull()
    }

    /** Consonant skeleton with b/v/w merged: "vishwa" → "vsv", "बैसा" → "vs". */
    fun loose(s: String): String = Translit.phonetic(s).replace('b', 'v').replace('w', 'v')
        .fold(StringBuilder()) { b, c -> if (b.isEmpty() || b.last() != c) b.append(c) else b }.toString()
}
