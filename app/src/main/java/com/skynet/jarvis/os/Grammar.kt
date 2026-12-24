/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

/** One understood app/device command. App names stay as spoken; AppIndex resolves them at run time. */
sealed interface Cmd {
    data class Open(val app: String) : Cmd
    data class Search(val query: String, val app: String? = null) : Cmd
    data class Play(val query: String, val app: String? = null) : Cmd
    data class Tap(val target: String) : Cmd
    data class Type(val text: String, val submit: Boolean = false) : Cmd
    data class Scroll(val direction: String) : Cmd
    data class System(val command: String) : Cmd
    data class Media(val command: String) : Cmd
}

/**
 * Verb grammar for English, Roman Hinglish and Devanagari Hindi. Knows verbs, not apps:
 * "search X on Y", "Y pe X search karo", "Y में X खोजो", "play X on Y", "tap X", "X dabao",
 * "type X", "scroll down", "go back", "next song", "torch on", "screenshot", "lock"…
 * Compound goals ("in YouTube search lofi and play the first video") become a step list.
 */
object Grammar {
    private val ic = RegexOption.IGNORE_CASE
    private fun rx(s: String) = Regex(s, ic)

    // Shared verb fragments.
    private const val DO = "(?:karo|kar do|kardo|kr do|krdo|kro|kar dijiye|kijiye|karein|करो|कर दो|करें|कीजिए|कीजिये|कर दीजिए)"
    private const val PREP = "(?:pe|par|per|mein|me|mai|main|में|पे|पर|मे)"
    private const val SEARCH_HI = "(?:search|dhundo|dhoondo|dhundho|dhoondho|dhundh|khojo|khoj|find|सर्च|खोजो|खोजें|खोज|ढूंढो|ढूँढो|ढूंढें|ढूँढें|ढूंढ)"
    private const val PLAY_HI = "(?:chalao|chala do|chalado|bajao|baja do|bajado|play|lagao|laga do|lagado|sunao|suna do|चलाओ|चला दो|बजाओ|बजा दो|प्ले|लगाओ|लगा दो|सुनाओ|सुना दो)"
    private const val DND = "(?:do\\s+not\\s+disturb|don'?t\\s+disturb|dnd|d\\s+n\\s+d)"
    private const val DND_HI = "(?:डू नॉट डिस्टर्ब|डू नोट डिस्टर्ब|डीएनडी|डी एन डी)"
    private const val OPEN_HI = "(?:open|kholo|khol do|kholdo|chalao|chala do|chalu|start|launch|ओपन|खोलो|खोल दो|चलाओ|चला दो|चालू|स्टार्ट)"

    // --- device commands (checked first; short, unambiguous) ---
    private val systemRules: List<Pair<Regex, String>> = listOf(
        rx("^(?:go\\s+|press\\s+|hit\\s+)?back$|^(?:go\\s+)?back\\s+(?:jao|chalo|karo|dabao)$|^(?:peeche|piche|pichhe|wapas|vapas|vaapas)\\s*(?:jao|chalo|jaao|aao)?$|^(?:वापस|पीछे|बैक)\\s*(?:जाओ|चलो|करो|आओ)?$") to "back",
        rx("^(?:go\\s+(?:to\\s+)?(?:the\\s+)?)?home(?:\\s+screen)?$|^home\\s+(?:screen\\s+)?(?:pe\\s+|par\\s+)?(?:jao|chalo|karo|dabao)$|^होम\\s*(?:स्क्रीन)?\\s*(?:पर|पे)?\\s*(?:जाओ|चलो)?$") to "home",
        rx("^(?:show\\s+|open\\s+)?(?:my\\s+)?recents?(?:\\s+apps)?(?:\\s+(?:dikhao|kholo))?$|^(?:recent|रीसेंट)\\s+(?:apps|ऐप्स)\\s*(?:dikhao|kholo|दिखाओ|खोलो)?$") to "recents",
        rx("^(?:open|show|pull\\s+down|check)\\s+(?:the\\s+|my\\s+)?notifications?(?:\\s+(?:panel|shade|bar))?$|^notifications?\\s+(?:dikhao|kholo|khol do|check karo)$|^नोटिफिकेशन\\s*(?:दिखाओ|खोलो)$") to "notifications",
        rx("^(?:open|show)\\s+(?:the\\s+)?quick\\s+settings$|^quick\\s+settings(?:\\s+(?:kholo|dikhao|open))?$") to "quick_settings",
        rx("^(?:take\\s+(?:a\\s+)?)?screen\\s?shot(?:\\s+(?:lo|le lo|lelo|kheencho|khincho|lena|please))?$|^(?:स्क्रीनशॉट|स्क्रीन शॉट)\\s*(?:लो|ले लो|लें)?$") to "screenshot",
        rx("^(?:lock(?:\\s+(?:the|my))?\\s+(?:phone|screen|device|mobile)|(?:phone|screen|mobile)\\s+lock\\s*$DO?|lock)$|^(?:फ़ोन|फोन|स्क्रीन|मोबाइल)\\s+लॉक\\s*$DO?$") to "lock",
        rx("^(?:show\\s+|open\\s+)?(?:the\\s+)?power\\s+(?:menu|options|dialog)$") to "power_menu",
        rx("^split\\s+screen$") to "split_screen",
        rx("^(?:open\\s+)?wi-?fi(?:\\s+settings)?$|^(?:internet|wifi)\\s+(?:settings|kholo)$") to "wifi",
        rx("^(?:open\\s+)?bluetooth(?:\\s+settings)?$") to "bluetooth",
        // Do Not Disturb: "turn on do not disturb", "DND on", "dnd chalu karo", "डीएनडी चालू करो".
        rx("^(?:(?:turn|switch)\\s+on|enable|start|activate|put\\s+on|set)\\s+(?:the\\s+|phone\\s+(?:on|to)\\s+)?$DND(?:\\s+mode)?(?:\\s+on)?$|^$DND(?:\\s+mode)?(?:\\s+(?:on|chalu|chaalu|start|enable|lagao|laga\\s+do|kar\\s+do|karo|$DO))*$|^$DND_HI\\s*(?:मोड)?\\s*(?:ऑन|चालू|लगाओ|लगा दो)?\\s*$DO?$") to "dnd_on",
        rx("^(?:(?:turn|switch)\\s+off|disable|stop|deactivate|end|exit)\\s+(?:the\\s+)?$DND(?:\\s+mode)?$|^$DND(?:\\s+mode)?\\s+(?:off|band|bandh|hatao|hata\\s+do|disable|stop|khatam)\\s*$DO?$|^$DND_HI\\s*(?:मोड)?\\s*(?:ऑफ|बंद|हटाओ|हटा दो)\\s*$DO?$") to "dnd_off",
        rx("^(?:mute|silence)(?:\\s+(?:the\\s+)?(?:phone|sound|audio|music|media))?$|^(?:awaaz|aawaz|awaz)\\s+band\\s*$DO?$|^म्यूट\\s*$DO?$") to "mute",
        rx("^unmute(?:\\s+(?:the\\s+)?(?:phone|sound|audio|music|media))?$") to "unmute",
    )
    // Absolute volume: "set volume to 5", "volume 50 percent", "awaaz 8 pe karo", "max volume", "volume full".
    private const val VOL = "(?:the\\s+|media\\s+|music\\s+)?(?:volume|awaaz|aawaz|awaz|आवाज़|आवाज|वॉल्यूम)"
    private val volMax = rx("^(?:(?:set|turn|make|put)\\s+)?(?:the\\s+)?(?:max|maximum|full|poori|puri)\\s+$VOL\\s*$DO?$|^$VOL\\s+(?:max|maximum|full|poori|puri|पूरी|फुल)(?:\\s+(?:kar\\s*do|karo|$DO))?$")
    private val volNum = rx(
        "^(?:(?:set|turn|make|put|change)\\s+)?$VOL\\s+(?:to\\s+|at\\s+|level\\s+)?(\\d{1,3}|$NUM_WORDS)\\s*(%|percent|per\\s*cent|pratishat)?(?:\\s+$PREP)?(?:\\s+(?:$DO|rakho|rakh do|set\\s*$DO?))?$"
    )
    private const val NUM_WORDS = "zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred"
    private val numWords = NUM_WORDS.split('|').withIndex().associate { (i, w) -> w to if (i <= 15) i else (i - 14) * 10 }

    /** "volume_pct_N" (0–100) or "volume_level_N" (a step on the phone's own scale), or null. */
    fun volumeLevel(t: String): String? {
        if (volMax.matches(t)) return "volume_pct_100"
        val m = volNum.matchEntire(t) ?: return null
        val raw = m.groupValues[1].lowercase()
        val n = number(raw) ?: return null
        return volumeCommand(n, percent = m.groupValues[2].isNotEmpty())
    }

    /** "8" / "eight" → 8, else null. */
    fun number(word: String): Int? = word.trim().lowercase().let { it.toIntOrNull() ?: numWords[it] }

    /** Absolute volume [n]: a percentage when asked (or > 15), else a step on the phone's own scale. */
    fun volumeCommand(n: Int, percent: Boolean): String =
        if (percent || n > 15) "volume_pct_${n.coerceIn(0, 100)}" else "volume_level_$n"

    private val torch = rx("\\b(torch|flash\\s*light)\\b|टॉर्च|फ्लैश ?लाइट|टार्च")
    private val torchOn = rx("\\b(on|chalu|chaalu|jalao|jala do|start|enable)\\b|ऑन|चालू|जलाओ|जला दो")
    private val torchOff = rx("\\b(off|band|bujhao|bujha do|stop|disable)\\b|ऑफ|बंद|बुझाओ|बुझा दो")

    private val musicWords = "(?:music|song|songs|gaana|gaane|gana|gane|track|audio|media|playback|video|गाना|गाने|म्यूजिक|संगीत)"
    private val mediaRules: List<Pair<Regex, String>> = listOf(
        rx("^(?:next|skip|agla|agla wala)(?:\\s+(?:the\\s+)?$musicWords)?(?:\\s+$PLAY_HI)?$|^(?:next|skip)\\s+$musicWords\\s*$DO?$|^(?:skip\\s+(?:this|it))$|^अगला\\s*(?:गाना|ट्रैक)?\\s*(?:चलाओ|लगाओ)?$") to "next",
        rx("^(?:previous|prev|last|pichla|pichhla|peechla)(?:\\s+$musicWords)(?:\\s+$PLAY_HI)?$|^previous$|^पिछला\\s*(?:गाना|ट्रैक)?\\s*(?:चलाओ|लगाओ)?$") to "previous",
        rx("^(?:pause|hold)(?:\\s+(?:the\\s+|this\\s+)?$musicWords)?$|^$musicWords\\s+(?:pause|roko|rok do|band\\s*$DO?|ruko)$|^(?:गाना|म्यूजिक|वीडियो)\\s+(?:रोको|रोक दो|बंद करो|पॉज़ करो|पॉज करो)$|^(?:पॉज़|पॉज)\\s*(?:करो)?$") to "pause",
        rx("^stop(?:\\s+(?:the\\s+)?$musicWords)?$") to "stop",
        rx("^(?:play|resume|continue)(?:\\s+(?:the\\s+|some\\s+)?$musicWords)?$|^$musicWords\\s+(?:$PLAY_HI|resume\\s*$DO?|chalu\\s*$DO?)$|^(?:गाना|म्यूजिक)\\s+(?:चलाओ|बजाओ|चालू करो)$") to "play",
        rx("^(?:play\\s*/?\\s*pause|toggle\\s+(?:play|music))$") to "play_pause",
    )

    private val scrollRules: List<Pair<Regex, String>> = listOf(
        rx("^(?:scroll|swipe)\\s+(down|up|left|right)(?:\\s+$DO)?$|^(down|up)\\s+scroll\\s*$DO?$") to "\$dir",
        rx("^(?:neeche|niche|nichay)\\s+(?:scroll|swipe)\\s*$DO?$|^नीचे\\s+(?:स्क्रॉल|स्वाइप)\\s*$DO?$|^स्क्रॉल\\s+(?:डाउन|नीचे)\\s*$DO?$|^scroll$|^स्क्रॉल\\s*$DO?$") to "down",
        rx("^(?:upar|oopar|ooper|upr)\\s+(?:scroll|swipe)\\s*$DO?$|^ऊपर\\s+(?:स्क्रॉल|स्वाइप)\\s*$DO?$|^स्क्रॉल\\s+(?:अप|ऊपर)\\s*$DO?$") to "up",
    )

    // --- app commands ---
    private val searchOnEn = rx("^(?:search|find|look\\s+up|look\\s+for)\\s+(?:for\\s+)?(.+?)\\s+(?:on|in|using|inside)\\s+(.+)$")
    private val onSearchEn = rx("^(?:on|in|inside)\\s+(.+?)\\s*,?\\s+(?:search|find|look\\s+up|look\\s+for)\\s+(?:for\\s+)?(.+)$")
    private val searchHi = rx("^(.+?)\\s+$PREP\\s+(.+?)\\s+(?:ko\\s+|को\\s+)?$SEARCH_HI(?:\\s+$DO)?$")
    private val searchBareEn = rx("^(?:search|look\\s+up|look\\s+for|google)\\s+(?:for\\s+)?(.+)$")
    private val searchBareHi = rx("^(.+?)\\s+(?:ko\\s+|को\\s+)?$SEARCH_HI(?:\\s+$DO)?$")

    private val playOnEn = rx("^(?:play|put\\s+on|stream)\\s+(.+?)\\s+(?:on|in|using|from)\\s+(.+)$")
    private val playHi = rx("^(.+?)\\s+$PREP\\s+(.+?)\\s+$PLAY_HI(?:\\s+$DO)?$")
    private val playBareEn = rx("^(?:play|put\\s+on|stream)\\s+(.+)$")
    private val playBareHi = rx("^(.+?)\\s+(?:bajao|baja do|bajado|play\\s+$DO|sunao|suna do|बजाओ|बजा दो|प्ले\\s+$DO|सुनाओ|सुना दो)$")
    private val playSongHi = rx("^(.+?\\s+$musicWords)\\s+$PLAY_HI(?:\\s+$DO)?$")

    private val tapEn = rx("^(?:tap|click|press|select|hit|touch|choose)\\s+(?:on\\s+)?(.+)$")
    private val tapHi = rx("^(.+?)\\s+(?:pe|par|per|पर|पे)\\s+(?:tap|click|touch|press|टैप|क्लिक|टच|प्रेस)\\s*$DO?$")
    private val tapHi2 = rx("^(.+?)\\s+(?:dabao|daba do|dabado|dabaao|दबाओ|दबा दो|दबाएं)$")
    private val tapHi3 = rx("^(.+?)\\s+(?:tap|click|select|टैप|क्लिक|सिलेक्ट)\\s+$DO$")

    private val typeEn = rx("^(?:type|enter|input)\\s+(.+?)(?:\\s+(?:and|then|aur)\\s+(?:press\\s+|hit\\s+)?(send|submit|search|enter|go|done))?$")
    private val typeHi = rx("^(.+?)\\s+(?:type|टाइप|likho|लिखो)\\s*$DO?$")

    private val openEn = rx("^(?:open|launch|start|run|go\\s+to|kholo|chalao)\\s+(?:the\\s+|my\\s+)?(.+?)(?:\\s+(?:app|application))?$")
    private val openHi = rx("^(.+?)\\s+(?:app\\s+|ऐप\\s+|एप\\s+)?$OPEN_HI\\s*$DO?$")

    /** Clause separators for compound goals. */
    private val splitter = rx("\\s*,\\s*|\\s+(?:and then|and|then|aur phir|aur fir|aur|phir|fir)\\s+|\\s+(?:और फिर|और|फिर|तब)\\s+")
    private val outboundStart = rx("^(?:send|message|msg|text|call|dial|pay|reply|tell)\\s|^(?:भेजो|कॉल)\\s")
    private val looksCompound = rx("\\s(?:and|then|aur|phir|fir)\\s|\\sऔर\\s|\\sफिर\\s|,")

    private val politeLead = rx("^(?:please|plz|pls|kindly|zara|jara|ज़रा|जरा|कृपया|hey|ok|okay)\\s+")
    private val politeTail = rx("\\s+(?:please|plz|pls|na|naa|jaldi|abhi|now|for me|ज़रा|प्लीज़|प्लीज|अभी)$")

    fun prep(input: String): String {
        var t = input.trim().trimEnd('.', '!', '?', '।').replace(Regex("\\s+"), " ")
        repeat(2) { t = politeLead.replace(t, "").let { s -> politeTail.replace(s, "") }.trim() }
        return t
    }

    /** System / media / scroll only — safe to check before contact-based parsers ("phone lock karo"). */
    fun parseDevice(input: String): Cmd? {
        val t = prep(input)
        if (t.isEmpty()) return null
        if (torch.containsMatchIn(t) && t.split(' ').size <= 5) {
            if (torchOff.containsMatchIn(t)) return Cmd.System("flashlight_off")
            if (torchOn.containsMatchIn(t)) return Cmd.System("flashlight_on")
        }
        for ((r, c) in systemRules) if (r.matches(t)) return Cmd.System(c)
        volumeLevel(t)?.let { return Cmd.System(it) }
        for ((r, c) in mediaRules) if (r.matches(t)) return Cmd.Media(c)
        for ((r, c) in scrollRules) {
            val m = r.matchEntire(t) ?: continue
            return Cmd.Scroll(if (c == "\$dir") (m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: "down").lowercase() else c)
        }
        return null
    }

    /** One clause → one command, or null. Half-heard queries ("search for", "search for m") are rejected. */
    fun parse(input: String): Cmd? = parseRaw(input)?.takeUnless {
        (it is Cmd.Search && !usableQuery(it.query)) || (it is Cmd.Play && it.query.isNotBlank() && !usableQuery(it.query))
    }

    private val junkQuery = setOf("for", "the", "a", "an", "on", "in", "of", "to", "about", "it", "this", "that", "and", "ko", "pe", "par", "mein")

    /** A query worth sending: not a filler word, and at least 2 letters (or any Devanagari word). */
    fun usableQuery(q: String): Boolean {
        val t = q.trim().lowercase()
        if (t.isEmpty() || t in junkQuery) return false
        if (Translit.hasDevanagari(t)) return true
        return t.count { it.isLetterOrDigit() } >= 2
    }

    // Social actions on what's on screen: "like this video", "subscribe", "is video ko like karo".
    private val socialEn = rx("^(like|dislike|subscribe(?:\\s+to\\s+(?:this|the)\\s+channel)?|share|save)(?:\\s+(?:this|the|that))?(?:\\s+(?:video|reel|post|song|short|channel|photo|tweet))?(?:\\s+$DO)?$")
    private val socialHi = rx("^(?:(?:is|ye|yeh|iss)\\s+)?(?:video|reel|post|song|channel|photo)?\\s*(?:ko\\s+)?(like|dislike|subscribe|share|save)\\s*$DO?$|^(लाइक|सब्सक्राइब|शेयर)\\s*$DO?$")

    private fun parseRaw(input: String): Cmd? {
        val t = prep(input)
        if (t.isEmpty()) return null
        parseDevice(t)?.let { return it }
        if (outboundStart.containsMatchIn(t)) return null
        (socialEn.matchEntire(t) ?: socialHi.matchEntire(t))?.let { m ->
            val w = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.lowercase() ?: return@let
            val target = when {
                w.startsWith("subscribe") || w == "सब्सक्राइब" -> "subscribe"
                w == "लाइक" -> "like"
                w == "शेयर" -> "share"
                else -> w
            }
            return Cmd.Tap(target)
        }

        searchOnEn.matchEntire(t)?.let { return Cmd.Search(q(it, 1), app(it, 2)) }
        onSearchEn.matchEntire(t)?.let { return Cmd.Search(q(it, 2), app(it, 1)) }
        playOnEn.matchEntire(t)?.let { return play(q(it, 1), app(it, 2)) }
        searchHi.matchEntire(t)?.let { return Cmd.Search(q(it, 2), app(it, 1)) }
        playHi.matchEntire(t)?.let { return play(q(it, 2), app(it, 1)) }
        tapHi.matchEntire(t)?.let { return Cmd.Tap(q(it, 1)) }
        tapHi2.matchEntire(t)?.let { return Cmd.Tap(q(it, 1)) }
        tapHi3.matchEntire(t)?.let { return Cmd.Tap(q(it, 1)) }
        searchBareEn.matchEntire(t)?.let { return Cmd.Search(q(it, 1)) }
        typeEn.matchEntire(t)?.let { return Cmd.Type(unquote(it.groupValues[1]), it.groupValues[2].isNotEmpty()) }
        tapEn.matchEntire(t)?.let { return Cmd.Tap(q(it, 1)) }
        playBareEn.matchEntire(t)?.let { return play(q(it, 1), null) }
        openEn.matchEntire(t)?.let { m -> return app(m, 1)?.let { Cmd.Open(it) } }

        playSongHi.matchEntire(t)?.let { return play(q(it, 1), null) }
        playBareHi.matchEntire(t)?.let { return play(q(it, 1), null) }
        searchBareHi.matchEntire(t)?.let { return Cmd.Search(q(it, 1)) }
        typeHi.matchEntire(t)?.let { return Cmd.Type(unquote(it.groupValues[1]), false) }
        openHi.matchEntire(t)?.let { m -> return app(m, 1)?.let { Cmd.Open(it) } }
        return null
    }

    /**
     * Whole goal → ordered steps, or null if any part isn't understood (then the LLM plans).
     * Uses the shortest clause split that fully parses, so "search rock and roll on youtube" stays one step.
     */
    fun parseGoal(input: String): List<Cmd>? {
        val t = prep(input)
        if (t.isEmpty()) return null
        val steps = partition(t) ?: prefixed(t) ?: return null
        return withContext(steps)
    }

    /** "in YouTube Music, play lofi and …" → Open(YouTube Music) + the rest. */
    private fun prefixed(t: String): List<Cmd>? {
        val m = rx("^(?:in|on|inside|within)\\s+(.+)$").matchEntire(t) ?: return null
        val words = m.groupValues[1].split(' ')
        for (n in 1..minOf(3, words.size - 1)) {
            val app = words.take(n).joinToString(" ").trimEnd(',')
            val rest = words.drop(n).joinToString(" ").trimStart(',', ' ')
            val tail = partition(rest) ?: continue
            return listOf(Cmd.Open(app)) + tail
        }
        return null
    }

    private fun partition(t: String): List<Cmd>? {
        val parts = splitter.split(t).map { it.trim() }
        if (parts.all { it.isEmpty() }) return null
        val seps = splitter.findAll(t).map { it.value }.toList()
        fun join(i: Int, j: Int) = buildString {
            for (k in i until j) { append(parts[k]); if (k < j - 1) append(seps.getOrElse(k) { " " }) }
        }
        fun go(i: Int): List<Cmd>? {
            if (i == parts.size) return emptyList()
            for (j in i + 1..parts.size) {
                val cmd = parse(join(i, j)) ?: continue
                if (cmd is Cmd.Open && looksCompound.containsMatchIn(cmd.app)) continue
                val rest = go(j) ?: continue
                return listOf(cmd) + rest
            }
            return null
        }
        return go(0)
    }

    /** Fill in the app for later steps ("open YouTube and search lofi") and drop a redundant Open. */
    private fun withContext(steps: List<Cmd>): List<Cmd> {
        var app: String? = null
        val out = ArrayList<Cmd>()
        for (s in steps) {
            val c = when (s) {
                is Cmd.Open -> { app = s.app; s }
                is Cmd.Search -> if (s.app == null && app != null) s.copy(app = app) else { app = s.app ?: app; s }
                is Cmd.Play -> if (s.app == null && app != null) s.copy(app = app) else { app = s.app ?: app; s }
                else -> s
            }
            val prev = out.lastOrNull()
            if (prev is Cmd.Open && (c is Cmd.Search && c.app == prev.app || c is Cmd.Play && c.app == prev.app)) out.removeAt(out.size - 1)
            out += c
        }
        return out
    }

    private fun play(query: String, app: String?): Cmd {
        if (ScreenMatcher.ordinal(query) != null) return Cmd.Tap(query) // "play the first video"
        val generic = rx("^(?:some\\s+|the\\s+|a\\s+|koi\\s+|कोई\\s+)?$musicWords$").matches(query)
        return if (generic && app == null) Cmd.Media("play") else Cmd.Play(if (generic) "" else query, app)
    }

    private fun q(m: MatchResult, g: Int) = unquote(m.groupValues[g].trim())
    private fun app(m: MatchResult, g: Int): String? =
        m.groupValues[g].trim().removePrefix("the ").removeSuffix(" app").removeSuffix(" ऐप").trim().takeIf { it.isNotEmpty() }

    private fun unquote(s: String) = s.trim().trim('"', '\'', '“', '”', '‘', '’').trim()
}
