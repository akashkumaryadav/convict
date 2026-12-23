/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

/**
 * Generic Devanagari → Roman transliteration plus a sound-alike key, so a Hindi-spoken name
 * ("यूट्यूब", "व्हाट्सएप", "इंस्टाग्राम") matches its Latin label ("YouTube", "WhatsApp", "Instagram")
 * without any per-app table. Pure Kotlin, no Android, allocation-light (runs on every match).
 */
object Translit {
    private const val VIRAMA = '\u094D'
    private const val NUKTA = '\u093C'

    private val consonants: Map<Char, String> = mapOf<Char, String>(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'ऩ' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ऱ' to "r", 'ल' to "l", 'ळ' to "l", 'ऴ' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        // Precomposed nukta letters (Unicode has both forms).
        '\u0958' to "q", '\u0959' to "kh", '\u095A' to "g", '\u095B' to "z", '\u095C' to "r", '\u095D' to "rh", '\u095E' to "f", '\u095F' to "y",
    )

    /** Base consonant + nukta (U+093C) as two code points. */
    private val nukta: Map<Char, String> = mapOf(
        'क' to "q", 'ख' to "kh", 'ग' to "g", 'ज' to "z", 'ड' to "r", 'ढ' to "rh", 'फ' to "f", 'य' to "y",
    )

    private val vowels: Map<Char, String> = mapOf(
        'अ' to "a", 'आ' to "a", 'इ' to "i", 'ई' to "i", 'उ' to "u", 'ऊ' to "u", 'ऋ' to "ri",
        'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऑ' to "o", 'ऍ' to "e", 'ऎ' to "e", 'ऒ' to "o",
    )

    private val matras: Map<Char, String> = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u", 'ृ' to "ri",
        'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ॉ' to "o", 'ॅ' to "e", 'ॆ' to "e", 'ॊ' to "o",
    )

    fun hasDevanagari(s: String) = s.any { it in '\u0900'..'\u097F' }

    /** One written syllable: consonant + vowel, a standalone vowel, or a non-letter char. */
    private class Syl(val cons: String?, var vowel: String?, val inherent: Boolean, val other: String? = null) {
        val isLetter get() = other == null
    }

    /**
     * Devanagari → lowercase Roman ("यूट्यूब" → "yutyub", "नेटफ्लिक्स" → "netphliks").
     * Non-Devanagari characters pass through unchanged, so mixed input ("गूगल pay") works.
     * Inherent "a" is dropped word-finally and in the common V·C(a)·CV position (schwa deletion).
     */
    fun toRoman(input: String): String {
        if (!hasDevanagari(input)) return input
        val units = ArrayList<Syl>(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            val cons = consonants[c]
            when {
                cons != null -> {
                    var roman = cons
                    if (input.getOrNull(i + 1) == NUKTA) { roman = nukta[c] ?: cons; i++ }
                    val n = input.getOrNull(i + 1)
                    when {
                        n == VIRAMA -> { units += Syl(roman, "", false); i++ }
                        n != null && matras.containsKey(n) -> { units += Syl(roman, matras.getValue(n), false); i++ }
                        else -> units += Syl(roman, "a", true)
                    }
                }
                vowels.containsKey(c) -> units += Syl(null, vowels.getValue(c), false)
                matras.containsKey(c) -> units += Syl(null, matras.getValue(c), false)
                c == 'ं' || c == 'ँ' -> {
                    val next = input.getOrNull(i + 1)?.let { consonants[it] }
                    units += Syl(if (next != null && next[0] in "pbm") "m" else "n", "", false)
                }
                c == 'ः' -> units += Syl("h", "", false)
                c == 'ऽ' || c == NUKTA || c == VIRAMA -> Unit
                c in '०'..'९' -> units += Syl(null, null, false, ('0' + (c - '०')).toString())
                c == '।' || c == '॥' -> units += Syl(null, null, false, " ")
                else -> units += Syl(null, null, false, c.toString())
            }
            i++
        }
        // Schwa deletion, word by word.
        for (k in units.indices) {
            val u = units[k]
            if (!u.inherent) continue
            val prev = units.getOrNull(k - 1)?.takeIf { it.isLetter }
            val next = units.getOrNull(k + 1)?.takeIf { it.isLetter }
            if (next == null) {
                if (prev != null) u.vowel = "" // word-final: "यूट्यूब" → yutyub, but "न" stays "na"
                continue
            }
            val prevEndsInVowel = prev != null && !prev.vowel.isNullOrEmpty()
            val afterNext = units.getOrNull(k + 2)?.takeIf { it.isLetter }
            val nextHasVowel = next.cons != null && !next.vowel.isNullOrEmpty() && !(next.inherent && afterNext == null)
            if (prevEndsInVowel && nextHasVowel) u.vowel = ""
        }
        val out = StringBuilder(input.length * 2)
        for (u in units) {
            if (u.other != null) out.append(u.other)
            else { u.cons?.let(out::append); u.vowel?.let(out::append) }
        }
        return out.toString().lowercase()
    }

    /** Lowercase letters and digits only, after transliteration. "You Tube!" → "youtube". */
    fun norm(s: String): String {
        val r = toRoman(s)
        val sb = StringBuilder(r.length)
        for (ch in r) if (ch.isLetterOrDigit()) sb.append(ch.lowercaseChar())
        return sb.toString()
    }

    /** Words (lowercase, transliterated). Splits CamelCase too: "YouTube Music" → [you, tube, music]. */
    fun words(s: String): List<String> {
        val r = toRoman(s)
        val parts = ArrayList<String>()
        val cur = StringBuilder()
        for ((i, ch) in r.withIndex()) {
            val boundary = !ch.isLetterOrDigit() ||
                (ch.isUpperCase() && i > 0 && r[i - 1].isLowerCase())
            if (boundary && cur.isNotEmpty()) { parts += cur.toString().lowercase(); cur.clear() }
            if (ch.isLetterOrDigit()) cur.append(ch)
        }
        if (cur.isNotEmpty()) parts += cur.toString().lowercase()
        return parts
    }

    /**
     * Sound-alike key: collapses spellings that sound the same across English and transliterated Hindi.
     * whatsapp / vhatsep → "vtsp", youtube / yutyub → "ytb", facebook / phesbuk → "fsbk", x / eks → "ks".
     */
    fun phonetic(s: String): String {
        val n = norm(s)
        if (n.isEmpty()) return n
        val b = StringBuilder(n.length)
        var i = 0
        fun at(k: Int) = if (k < n.length) n[k] else ' '
        while (i < n.length) {
            val c = n[i]
            val d = at(i + 1)
            when {
                c == 'p' && d == 'h' -> { b.append('f'); i += 2; continue }
                c == 'c' && d == 'h' -> { b.append('k'); i += if (at(i + 2) == 'h') 3 else 2; continue }
                c == 'c' && d == 'k' -> { b.append('k'); i += 2; continue }
                c == 's' && d == 'h' -> { b.append('s'); i += 2; continue }
                (c == 'k' || c == 'g' || c == 'b' || c == 'd' || c == 't' || c == 'j') && d == 'h' -> {
                    b.append(c); i += 2; continue
                }
                c == 'c' -> b.append(if (d == 'e' || d == 'i' || d == 'y') 's' else 'k')
                c == 'q' -> b.append('k')
                c == 'x' -> b.append("ks")
                c == 'w' -> b.append('v')
                c == 'z' -> b.append('j')
                else -> b.append(c)
            }
            i++
        }
        val out = StringBuilder(b.length)
        for ((k, c) in b.withIndex()) {
            val vowel = c in "aeiou" || (c == 'y' && k > 0) || (c == 'h' && k > 0)
            if (vowel) continue
            if (out.isNotEmpty() && out.last() == c) continue
            out.append(c)
        }
        return out.toString()
    }
}
