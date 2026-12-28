/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.os.Grammar
import com.skynet.jarvis.os.Translit

/** Finds the skill for a goal ([match]); the Planner asks before the grammar and the model (FR-39). */
fun interface SkillLookup {
    fun match(goal: String): SkillMatcher.Match?

    companion object {
        val NONE = SkillLookup { null }
    }
}

/** How a replay went; the Coordinator reports it, the [SkillLibrary] keeps score and lessons (Reflexion). */
interface SkillFeedback {
    fun succeeded(skillId: String)
    /** Step [step] (0-based) didn't work: [why] becomes a lesson; the model takes over from there. */
    fun failed(skillId: String, goal: String, step: Int, why: String?)
    /** The skill's stored lessons (oldest first), for the model that takes over after a mismatch. */
    fun lessons(skillId: String): List<String> = emptyList()

    companion object {
        val NONE = object : SkillFeedback {
            override fun succeeded(skillId: String) = Unit
            override fun failed(skillId: String, goal: String, step: Int, why: String?) = Unit
        }
    }
}

/**
 * Goal text → skill + slot values. Pure, JVM-tested (SkillMatcherTest).
 *
 * Words are compared after transliteration (Translit) by spelling, by sound and by a small table of
 * verbs and fillers, so "search {q} on youtube" also matches "youtube pe lofi dhundo" and
 * "यूट्यूब पर लोफ़ी खोजो". In order first (any number of slots), then, for one slot or none, in any
 * order: every word of the pattern must be there, and what is left over (one contiguous run) is the
 * slot. Nothing is ignored except fillers: extra words mean no match.
 */
object SkillMatcher {
    data class Match(val skill: Skill, val values: Map<String, String>)

    private val slotRx = Regex("^\\{(\\w+)\\}$")

    /** The best skill for [goal]: in [pkg] (the app in front), or one whose pattern names its own app. */
    fun match(goal: String, pkg: String?, skills: List<Skill>): Match? {
        val g = tokens(goal)
        if (g.isEmpty()) return null
        var best: Match? = null
        var bestScore = -1
        for (s in skills) {
            if (s.benched) continue
            for (pattern in listOf(s.goalPattern, s.name).distinct()) {
                val p = tokens(pattern)
                if (!(pkg == s.pkg || namesApp(p, s.app))) continue
                // A renamed skill whose name lost a blank can't fill it: that name doesn't count.
                val values = bind(p, g)?.takeIf { v -> s.slots.all { it in v } } ?: continue
                val score = p.count { it.slot == null && !it.stop } * 1000 + s.successCount.coerceAtMost(999)
                if (score > bestScore) { best = Match(s, values); bestScore = score }
                break
            }
        }
        return best
    }

    /** Slot values when [goal] fits [pattern], else null. */
    fun bind(pattern: String, goal: String): Map<String, String>? = bind(tokens(pattern), tokens(goal))

    private fun bind(p: List<Tok>, g: List<Tok>): Map<String, String>? {
        if (p.isEmpty() || g.isEmpty()) return null
        val slots = p.count { it.slot != null }
        ordered(p, 0, g, 0, HashMap(), afterSlot = false)?.let { return it }
        return if (slots <= 1) unordered(p, g) else null
    }

    // ── in order ──

    /** [afterSlot]: the word right after a slot marks where the slot ends, so it must be there, filler or not. */
    private fun ordered(p: List<Tok>, pi: Int, g: List<Tok>, gi: Int, acc: HashMap<String, String>, afterSlot: Boolean): Map<String, String>? {
        if (pi == p.size) return if (g.subList(gi, g.size).all { it.stop }) HashMap(acc) else null
        val t = p[pi]
        if (t.slot != null) {
            for (end in gi + 1..g.size) {
                val v = value(g.subList(gi, end)) ?: continue
                acc[t.slot] = v
                ordered(p, pi + 1, g, end, acc, afterSlot = true)?.let { return it }
                acc.remove(t.slot)
            }
            return null
        }
        if (gi < g.size && same(t, g[gi])) return ordered(p, pi + 1, g, gi + 1, acc, afterSlot = false)
        if (afterSlot) return null
        // Fillers may differ ("on" vs "in", a "please" in the goal).
        if (t.stop) return ordered(p, pi + 1, g, gi, acc, afterSlot = false)
        if (gi < g.size && g[gi].stop) return ordered(p, pi, g, gi + 1, acc, afterSlot = false)
        return null
    }

    // ── any order (one slot at most) ──

    private fun unordered(p: List<Tok>, g: List<Tok>): Map<String, String>? {
        val slot = p.firstOrNull { it.slot != null }?.slot
        val literals = p.filter { it.slot == null && !it.stop }
        if (literals.isEmpty()) return null
        val options = literals.map { l -> g.indices.filter { !g[it].stop && same(l, g[it]) } }
        if (options.any { it.isEmpty() }) return null
        var tried = 0
        fun search(k: Int, used: Set<Int>): Map<String, String>? {
            if (++tried > MAX_TRIES) return null
            if (k == options.size) return leftover(g, used, slot)
            for (i in options[k]) if (i !in used) search(k + 1, used + i)?.let { return it }
            return null
        }
        return search(0, emptySet())
    }

    /** What the pattern didn't use: must be nothing (no slot) or one contiguous run (the slot). */
    private fun leftover(g: List<Tok>, used: Set<Int>, slot: String?): Map<String, String>? {
        val rest = g.indices.filter { it !in used && !g[it].stop }
        if (slot == null) return if (rest.isEmpty()) emptyMap() else null
        if (rest.isEmpty()) return null
        val from = rest.first()
        val to = rest.last()
        if ((from..to).any { it in used }) return null
        return value(g.subList(from, to + 1))?.let { mapOf(slot to it) }
    }

    /** A slot value: the goal's own words, fillers trimmed off the ends; never another command. */
    private fun value(words: List<Tok>): String? {
        val core = words.dropWhile { it.stop }.dropLastWhile { it.stop }
        if (core.isEmpty() || core.any { it.norm in connectors }) return null
        return core.joinToString(" ") { it.surface }
    }

    // ── tokens ──

    private class Tok(val surface: String, val norm: String, val sound: String, val slot: String?) {
        val classes: Set<String> = synonyms[norm].orEmpty()
        val stop: Boolean = slot == null && (norm in stopwords || norm.isEmpty())
    }

    private fun tokens(text: String): List<Tok> {
        val t = Grammar.prep(text)
        return t.split(Regex("[\\s,;:!?।]+")).filter { it.isNotBlank() }.map { w ->
            val slot = slotRx.matchEntire(w)?.groupValues?.get(1)
            val surface = w.trim('.', '"', '“', '”', '\'')
            Tok(surface, if (slot != null) "" else Translit.norm(surface), if (slot != null) "" else Translit.phonetic(surface), slot)
        }
    }

    private fun same(a: Tok, b: Tok): Boolean {
        if (a.slot != null || b.slot != null) return false
        if (a.norm == b.norm) return true
        if (a.classes.isNotEmpty() && a.classes.any { it in b.classes }) return true
        // Sound-alike across scripts (यूट्यूब / youtube), only for words long enough to be distinctive.
        return a.sound.length >= 2 && a.sound == b.sound && minOf(a.norm.length, b.norm.length) >= 4
    }

    /** Does the pattern say which app it is for ("… on youtube", "youtube music pe …")? */
    private fun namesApp(p: List<Tok>, app: String): Boolean {
        val key = Translit.norm(app)
        if (key.isEmpty()) return false
        val sound = Translit.phonetic(app)
        for (i in p.indices) {
            val sb = StringBuilder()
            for (j in i until minOf(p.size, i + 3)) {
                if (p[j].slot != null) break
                sb.append(p[j].norm)
                val run = sb.toString()
                if (run == key || (sound.length >= 2 && Translit.phonetic(run) == sound && run.length >= 4)) return true
            }
        }
        return false
    }

    private const val MAX_TRIES = 512

    /** Words that join commands: a slot value containing one is two commands, not one value. */
    private val connectors = setOf("and", "then", "aur", "phir", "fir")

    /** Fillers in English, Hinglish and (transliterated) Hindi: never part of the meaning. */
    private val stopwords = setOf(
        "on", "in", "at", "the", "a", "an", "to", "for", "of", "my", "me", "please", "pls", "plz", "now",
        "pe", "par", "per", "pr", "mein", "mai", "men", "mem", "main", "ko", "se", "ka", "ki", "ke", "wala", "wali", "vala",
        "karo", "kar", "kr", "kro", "krdo", "kardo", "do", "de", "dena", "dijiye", "kijiye", "ji", "zara", "jara", "na", "toh",
        "abhi", "mera", "meri", "mere", "apna", "apni", "karem", "karen", "kariye",
    )

    /** Verbs with the same meaning across the three languages (keys are [Translit.norm] forms). */
    private val synonyms: Map<String, Set<String>> = buildMap {
        fun group(name: String, vararg words: String) = words.forEach { w -> put(w, (get(w).orEmpty()) + name) }
        group("search", "search", "find", "look", "lookup", "dhundo", "dhoondo", "dhundho", "dhoondho", "dhundh", "dhoondh", "khojo", "khoj", "sarch", "dhundhem", "khojem")
        group("open", "open", "kholo", "khol", "kholdo", "launch", "start", "opan", "chalu", "chalao")
        group("play", "play", "chalao", "chalado", "bajao", "bajado", "lagao", "lagado", "sunao", "ple", "plee")
        group("tap", "tap", "click", "press", "dabao", "daba", "select", "klik")
        group("type", "type", "write", "likho", "enter")
        group("send", "send", "bhejo", "bhej", "bhejdo", "sem")
        group("show", "show", "dikhao", "dikha", "dikhado", "view", "see")
        group("go", "go", "jao", "chalo", "goto")
        group("message", "message", "msg", "text", "mesej", "maisej")
        group("call", "call", "phone", "dial", "kol", "fon")
    }
}
