/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

import com.skynet.jarvis.os.Fuzzy
import com.skynet.jarvis.os.Translit

/**
 * Spoken-trigger routines, the pure part (unit-tested in RoutinePhrasesTest):
 *  - [parseDefinition]: "when I say movie night, open YouTube and set volume to 8" /
 *    "jab main bolu movie night to YouTube kholo" / "जब मैं बोलूँ मूवी नाइट तो …" → a [Trigger.Phrase] rule.
 *    The steps are parsed by the caller's chain grammar (FastParser), so every command that works on
 *    its own works as a step.
 *  - [score] / [best]: does an utterance say one of a routine's phrases? Transliteration-aware
 *    ("मूवी नाइट" = "movie night"), tolerant of wrappers ("start movie night", "movie night mode",
 *    "movie night shuru karo"), and strict about everything else ("open YouTube" never matches).
 */
object RoutinePhrases {
    private val ic = RegexOption.IGNORE_CASE

    // ── definition grammar ──

    private val headEn = Regex(
        "^(?:(?:ok|okay|hey)\\s+)?(?:when(?:ever)?|if|once)\\s+i\\s+(?:say|tell\\s+you|speak)\\s+(?:the\\s+words?\\s+)?(.+)$", ic,
    )
    private val headRoutine = Regex(
        "^(?:create|make|add|set\\s+up|new)\\s+(?:a\\s+|new\\s+)?routine\\s+(?:called\\s+|named\\s+|for\\s+)?(.+)$", ic,
    )
    private val headHinglish = Regex(
        "^(?:jab|jab\\s+bhi|jabhi)\\s+(?:main|mai|mein|me|mai\\s+ne|hum)\\s+" +
            "(?:bolu|bolun|boloon|bolu\\s+ki|kahu|kahun|kahoon|bolta\\s+hoon|bolta\\s+hu|bolti\\s+hoon|bolti\\s+hu|" +
            "bolunga|bolungi|bolenge|kahunga|kahungi|bole|bolo|say\\s+karu)\\s+(?:ki\\s+)?(.+)$", ic,
    )
    private val headHindi = Regex(
        "^जब\\s+(?:भी\\s+)?(?:मैं|मै|में|हम)\\s+" +
            "(?:बोलूँ|बोलूं|बोलू|बोलूँगा|बोलूंगा|बोलूँगी|बोलूंगी|कहूँ|कहूं|कहू|बोलता हूँ|बोलता हूं|बोलती हूँ|बोलती हूं|बोलें|कहें)\\s+(?:कि\\s+)?(.+)$",
    )

    /** Between the phrase and the steps. Tried left to right; the first split whose steps parse wins. */
    private val separator = Regex(
        "\\s*[,:;—–]\\s*(?:(?:then|to|toh|tho|tab|तो|तब)\\s+)?|\\s+-\\s+" +
            "|\\s+(?:then|that\\s+will|which|to|toh|tho|tab|phir|तो|तब|फिर)\\s+",
        ic,
    )
    private val quoted = Regex("^[\"“'‘](.+?)[\"”'’]\\s*(.*)$")
    private val phraseJoin = Regex("\\s+(?:or|ya|या)\\s+|\\s*/\\s*", ic)
    private val leadingConnector = Regex("^(?:and|then|aur|phir|fir|और|फिर)\\s", ic)
    private val commandVerb = Regex(
        "^(?:open|launch|start|play|pause|resume|set|turn|switch|search|find|call|dial|message|text|send|tell|take|lock|mute|unmute|" +
            "go|show|enable|disable|increase|decrease|raise|lower|put|stream|skip|next|scroll|tap|type|remind|notify|say)\\b",
        ic,
    )

    /**
     * @param steps the chain grammar: text → actions (all understood) or null.
     * @return a routine rule, or null if this isn't a routine definition or its steps aren't all understood
     *   (then the on-device LLM gets the whole sentence).
     */
    fun parseDefinition(input: String, steps: (String) -> List<Action>?): Rule? {
        val text = input.trim().trimEnd('.', '!', '?', '।').replace(Regex("\\s+"), " ")
        val body = sequenceOf(headEn, headRoutine, headHinglish, headHindi)
            .firstNotNullOfOrNull { it.matchEntire(text)?.groupValues?.get(1)?.trim() } ?: return null
        val (phrase, actions) = split(body, steps) ?: return null
        val phrases = phrases(phrase)
        if (phrases.isEmpty() || actions.isEmpty()) return null
        return Rule(trigger = Trigger.Phrase(phrases), actions = actions, once = false)
    }

    /** "movie night or film time" → ["movie night", "film time"]; quotes and filler stripped. */
    fun phrases(s: String): List<String> =
        s.split(phraseJoin).map { clean(it) }.filter { Translit.norm(it).length >= 2 }.distinct()

    private fun clean(p: String) = p.trim().trim('"', '“', '”', '\'', '‘', '’', ',').trim()
        .removeSuffix(" bolu").removeSuffix(" kahu").trim()

    private fun split(body: String, steps: (String) -> List<Action>?): Pair<String, List<Action>>? {
        quoted.matchEntire(body)?.let { m ->
            val rest = separator.find(m.groupValues[2])?.takeIf { it.range.first == 0 }
                ?.let { m.groupValues[2].substring(it.range.last + 1) } ?: m.groupValues[2]
            return steps(rest.trim())?.let { m.groupValues[1] to it }
        }
        for (sep in separator.findAll(body)) {
            val phrase = body.substring(0, sep.range.first).trim()
            val rest = body.substring(sep.range.last + 1).trim()
            if (phrase.isEmpty() || rest.isEmpty() || phrase.split(' ').size > 6) continue
            steps(rest)?.let { return phrase to it }
        }
        // No separator heard ("when I say movie night open YouTube"): try 1–4 word phrases. A split whose
        // steps start with a command verb wins; otherwise the longest phrase whose steps still parse.
        val words = body.split(' ')
        var fallback: Pair<String, List<Action>>? = null
        for (k in 1..minOf(4, words.size - 1)) {
            val rest = words.drop(k).joinToString(" ")
            if (leadingConnector.containsMatchIn(rest)) continue
            val a = steps(rest) ?: continue
            val phrase = words.take(k).joinToString(" ")
            if (commandVerb.containsMatchIn(rest)) return phrase to a
            fallback = phrase to a
        }
        return fallback
    }

    // ── matching ──

    /** Wrapper words around a spoken phrase ("start …", "… mode", "… shuru karo"); removed from both sides. */
    private val filler = setOf(
        "start", "begin", "run", "activate", "trigger", "let", "lets", "s", "it", "its", "the", "a", "my",
        "routine", "mode", "mod", "scene", "please", "plz", "now", "abhi", "karo", "kar", "do", "dijiye",
        "chalu", "chaalu", "shuru", "ok", "okay", "hey", "wala", "wali", "waala", "time", "for", "go",
    )

    private fun words(s: String): List<String> = Translit.words(s.lowercase())

    private fun core(ws: List<String>): List<String> = ws.filter { it !in filler }.ifEmpty { ws }

    private fun wordMatch(a: String, b: String): Boolean {
        if (a == b) return true
        val pa = Translit.phonetic(a)
        val pb = Translit.phonetic(b)
        if (pa.isEmpty() || pb.isEmpty()) return false
        if (pa == pb) return true
        // Longer words may be one sound apart ("night" / "nait", "netflix" / "netphliks"), same first sound.
        return maxOf(a.length, b.length) >= 5 && pa[0] == pb[0] && minOf(pa.length, pb.length) >= 2 &&
            Fuzzy.editDistance(pa, pb, 1) == 1
    }

    /** 0 = no match; 100 = exact. Every phrase word must be said, and nothing but wrapper words besides. */
    fun score(utterance: String, phrase: String): Int {
        val pw = core(words(phrase))
        val uw = core(words(utterance))
        if (pw.isEmpty() || uw.isEmpty()) return 0
        val pj = pw.joinToString("")
        val uj = uw.joinToString("")
        if (pj.length < 3) return if (uj == pj) 100 else 0
        if (uj == pj) return 100
        if (uw.size == pw.size) {
            return if (uw.indices.all { wordMatch(uw[it], pw[it]) }) 85 else 0
        }
        // Different word split ("goodnight" / "गुड नाइट" → gud nait): compare the whole sound.
        val up = Translit.phonetic(uj)
        val pp = Translit.phonetic(pj)
        if (pp.length >= 3 && up == pp) return 80
        if (pp.length >= 5 && up.isNotEmpty() && up[0] == pp[0] && Fuzzy.editDistance(up, pp, 1) == 1) return 70
        return 0
    }

    /** The enabled routine whose phrase the utterance says best, or null. */
    fun best(utterance: String, rules: List<Rule>): Rule? {
        var top: Rule? = null
        var topScore = 0
        for (r in rules) {
            if (!r.enabled) continue
            val t = r.trigger as? Trigger.Phrase ?: continue
            val s = t.phrases.maxOfOrNull { score(utterance, it) } ?: 0
            if (s > topScore) { top = r; topScore = s }
        }
        return top
    }
}
