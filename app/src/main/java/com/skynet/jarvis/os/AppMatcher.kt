/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import com.skynet.jarvis.brain.AppNames

/** A launchable app as seen by the matcher. */
data class AppEntry(val pkg: String, val label: String, val activity: String? = null)

data class AppMatch(val app: AppEntry, val score: Int)

/**
 * Name → app for whatever is installed: exact label, label words, initials ("yt", "gpay"),
 * package-name words ("twitter" → X), fuzzy spelling, and sound-alike keys so Devanagari speech
 * ("व्हाट्सएप") matches Latin labels. Nothing per-app is hardcoded. Pure Kotlin, ~µs per app.
 */
class AppMatcher(apps: List<AppEntry>) {
    private class Indexed(val app: AppEntry, val key: Fuzzy.Key, val aliases: Set<String>, val pkgWords: Set<String>)

    private val index: List<Indexed> = apps.map { a ->
        val key = Fuzzy.key(a.label)
        Indexed(a, key, aliases(key.words), packageWords(a.pkg) - key.norm)
    }

    val size get() = index.size

    fun match(query: String, minScore: Int = MIN_SCORE): AppMatch? = candidates(query, 1).firstOrNull()?.takeIf { it.score >= minScore }

    fun candidates(query: String, limit: Int = 5): List<AppMatch> {
        val q = Fuzzy.key(clean(query))
        if (q.norm.isEmpty()) return emptyList()
        return index.asSequence()
            .map { AppMatch(it.app, scoreOf(q, it)) }
            .filter { it.score > 0 }
            .sortedWith(compareByDescending<AppMatch> { it.score }.thenBy { it.app.label.length }.thenBy { it.app.label })
            .take(limit)
            .toList()
    }

    private fun scoreOf(q: Fuzzy.Key, ix: Indexed): Int {
        var s = Fuzzy.score(q, ix.key)
        if (s >= 100) return s
        if (q.norm in ix.aliases) s = maxOf(s, 92)
        else if (q.norm.length >= 3 && ix.aliases.any { it.length > q.norm.length && it.startsWith(q.norm) }) s = maxOf(s, 66)
        if (q.norm in ix.pkgWords) s = maxOf(s, 70)
        return s
    }

    companion object {
        const val MIN_SCORE = 55

        private val filler = Regex(
            "\\b(app|apps|application|the|my|wala|waala|vala)\\b|(ऐप्स?|एप्प?|एप्लीकेशन|वाला)",
            RegexOption.IGNORE_CASE,
        )

        /** Drop "app"/"the"/"ऐप", then apply the tiny override list (non-phonetic synonyms). */
        fun clean(query: String): String {
            val t = filler.replace(query, " ").trim().replace(Regex("\\s+"), " ")
            return AppNames.override(t) ?: t
        }

        private val pkgNoise = setOf(
            "com", "org", "net", "in", "co", "io", "android", "app", "apps", "mobile", "google", "samsung", "sec",
            "lite", "free", "pro", "main", "client", "launcher", "activity", "www", "inc", "ltd", "global", "prod",
        )

        fun packageWords(pkg: String): Set<String> =
            pkg.lowercase().split('.', '_').filter { it.length >= 3 && it !in pkgNoise }.toSet()

        /** "YouTube Music" → {ytm, ytmusic, ymusic...}; "Google Pay" → {gp, gpay}. */
        fun aliases(words: List<String>): Set<String> {
            if (words.size < 2) return emptySet()
            val out = HashSet<String>()
            out += words.joinToString("") { it.take(1) }
            for (k in 1 until words.size) {
                out += words.take(k).joinToString("") { it.take(1) } + words.drop(k).joinToString("")
            }
            return out
        }
    }
}
