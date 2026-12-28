/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.os.Grammar
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RoutinePhrases
import com.skynet.jarvis.rules.Trigger

/**
 * Instant, LLM-free handling of common one-shot commands (English, Roman Hinglish, Devanagari Hindi).
 * App/device commands use the generic verb grammar in os/Grammar — app names are kept as spoken and
 * resolved against the installed apps at run time, so this works for every app without a list.
 * Anything conditional ("if", "when", "jab", "every day"...) is left to the LLM.
 */
object FastParser {
    private val conditional = Regex(
        "\\b(if|when|whenever|once|after|before|until|every|daily|each|agar|jab|jaise|baad|pehle|roz|har|tak)\\b",
        RegexOption.IGNORE_CASE
    )
    private val ic = RegexOption.IGNORE_CASE

    private val volUp = Regex("\\b(volume|awaaz|aawaz|awaz)\\b.*\\b(up|increase|badhao|badha|tez|zyada|louder)\\b", ic)
    private val volDown = Regex("\\b(volume|awaaz|aawaz|awaz)\\b.*\\b(down|decrease|kam|dheere|dheema|lower)\\b", ic)
    // Devanagari: no \\b in Java regex, and nukta forms vary (ढ़ vs ढ + ़), so match on [denukta] text.
    private val volUpHi = Regex("(?:वॉल्यूम|वोल्यूम|आवाज).*(?:बढाओ|बढा दो|बढाइए|तेज|ज्यादा|ऊपर)")
    private val volDownHi = Regex("(?:वॉल्यूम|वोल्यूम|आवाज).*(?:कम|धीमी|धीमा|धीरे|नीचे)")
    private fun denukta(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '\u093C' -> Unit
            in '\u0958'..'\u095F' -> append("कखगजडढफय"[c - '\u0958'])
            else -> append(c)
        }
    }
    private val gestureOn = Regex("\\bgesture(s)?\\b.*\\b(on|start|enable|chalu|shuru)\\b", ic)
    private val gestureOff = Regex("\\bgesture(s)?\\b.*\\b(off|stop|disable|band)\\b", ic)
    private val callNow = Regex("^(?:call|phone|dial)\\s+(.+?)(?:\\s+(?:now|abhi))?$", ic)
    private val callHinglish = Regex("^(.+?)\\s+ko\\s+(?:call|phone)\\s*(?:karo|kar do|kardo|kr do|krdo|kar|kr|karna|kar de|lagao|laga do|lagado|laga|milao|mila do)?$", ic)
    private val payAmountFirst = Regex("(?:pay|send|de do|dedo|bhejo)\\s*(?:rs\\.?|₹|inr)?\\s*(\\d+(?:\\.\\d{1,2})?)", ic)
    private val amountThenPay = Regex("(?:rs\\.?|₹)?\\s*(\\d+(?:\\.\\d{1,2})?)\\s*(?:rs|rupees|rupaye|rupay)?\\s*(?:pay|de do|dedo|bhejo)", ic)
    private val payTo = Regex("\\b(?:to|at|ko)\\s+([a-z0-9@. _-]{2,40}?)(?:\\s+(?:pay|ko|now|abhi))?\\s*$", ic)
    private val here = Regex("\\b(here|yahan|yaha|shop|dukaan|dukan|store)\\b", ic)
    private val spendQuery = Regex("\\b(how much|kitna|kitne)\\b.*\\b(spen\\w*|kharch\\w*)\\b|\\b(spending|kharcha)\\b.*\\b(kitna|how much|summary)\\b", ic)
    private val remember = Regex("^(?:remember|yaad rakho|yaad rakhna)\\s+(?:that\\s+)?(.+?)\\s+(?:is|hai|means|matlab)\\s+(.+)$", ic)
    private val budget = Regex("\\bbudget\\b.*?(?:rs\\.?|₹)?\\s*(\\d{3,})", ic)
    private val listRules = Regex("\\b(list|show|what are|kaunse|kya)\\b.*\\b(rules|automations|reminders)\\b", ic)
    // "message Vishwa hi", "text mom I'm coming", "send a whatsapp to Rahul saying hello", "tell papa I'll be late"
    private val msgEn = Regex("^(?:send\\s+)?(?:a\\s+)?(?:message|msg|text|whatsapp|wa)\\s+(?:to\\s+)?((?:my\\s+)?[^\\s:,]+)[\\s:,]+(?:saying\\s+|that\\s+)?(.+)$", ic)
    private val tellEn = Regex("^tell\\s+((?:my\\s+)?[^\\s:,]+)[\\s:,]+(?:that\\s+)?(.+)$", ic)
    private val sendTo = Regex("^send\\s+(.+?)\\s+to\\s+((?:my\\s+)?[^\\s]+)(?:\\s+on\\s+whatsapp)?$", ic)
    // "Vishwa ko hi bolo", "mummy ko message karo ki main aa raha hoon", "पापा को गुड मॉर्निंग भेजो"
    private val msgHi = Regex("^(.+?)\\s+(?:ko|को)\\s+(?:message|msg|whatsapp|मैसेज|मेसेज)\\s+(?:karo|kar do|kardo|bhejo|करो|कर दो|भेजो)\\s+(?:ki|कि)?\\s*(.+)$", ic)
    private val sayHi = Regex("^(.+?)\\s+(?:ko|को)\\s+(.+?)\\s+(?:bolo|bol do|boldo|bhejo|bhej do|bhejdo|likho|keh do|kehdo|kaho|message karo|msg karo|बोलो|बोल दो|भेजो|भेज दो|लिखो|कह दो|कहो|मैसेज करो)$", ic)
    private val callHindi = Regex("^(.+?)\\s+को\\s+(?:कॉल|काल|फोन|फ़ोन)\\s*(?:करो|कर दो|कर दे|करना|कर|करें|कीजिए|लगाओ|लगा दो|लगा दे|लगा|मिलाओ|मिला दो)?$", ic)

    private val cancelRule = Regex("^(?:cancel|delete|remove|hatao|hata do)\\s+(?:the\\s+)?(?:rule|automation)?\\s*(?:about|for|wala|wali)?\\s*(.+)$", ic)

    private val categories = mapOf(
        "food" to listOf("food", "khana", "khane", "eating", "swiggy", "zomato", "restaurant"),
        "groceries" to listOf("grocery", "groceries", "sabzi", "ration", "blinkit", "zepto"),
        "travel" to listOf("travel", "cab", "uber", "ola", "petrol", "fuel", "auto"),
        "shopping" to listOf("shopping", "amazon", "flipkart", "kapde", "clothes"),
        "bills" to listOf("bill", "bills", "recharge", "electricity", "bijli"),
        "entertainment" to listOf("movie", "movies", "netflix", "entertainment"),
        "health" to listOf("health", "medicine", "dawai", "doctor", "pharmacy"),
    )

    // ───────────────────────────── chained commands ─────────────────────────────
    /** Words that join two commands in one breath. Longest alternatives first. */
    private val connector = Regex(
        "\\s*,\\s*(?:(?:and then|and|then|aur phir|aur fir|phir|fir|और फिर|फिर|और)\\s+)?" +
            "|\\s+(?:and then|and after that|after that|and also|then|and|aur phir|aur fir|uske baad|us ke baad|iske baad|" +
            "phir|fir|aur|और फिर|उसके बाद|उस के बाद|इसके बाद|फिर|और|तब)\\s+",
        ic,
    )
    private val danglingConnector = Regex(
        "(?:\\s|^)(?:and|then|and then|aur|phir|fir|after|uske|uske baad|और|फिर|उसके|उसके बाद)$|,$", ic,
    )
    /** Hindi "Hinglish" pronoun contractions → "us ko" so the "X ko call karo" patterns see a name slot. */
    private val pronounKo = Regex("(?<![\\p{L}])(usko|unko|isko|inko|उसको|उनको|इसको|इनको)(?![\\p{L}])", ic)

    /** True if the text could be several commands joined by and/then/phir/aur/और… */
    fun hasConnector(text: String): Boolean = connector.containsMatchIn(text.trim())

    /** A partial that ends in "and" / "phir" / "," — the speaker isn't finished yet (no early commit). */
    private val leadingConnector = Regex("^(?:and then|and also|and|then|aur phir|aur fir|aur|phir|fir|uske baad|और फिर|और|फिर)\\s+", ic)

    fun endsWithConnector(text: String): Boolean = danglingConnector.containsMatchIn(text.trim().trimEnd('.', '!', '?'))

    /**
     * One utterance → one rule. Several commands joined by and/then/phir/aur/और… become one rule with
     * several actions, in order — but ONLY when every part is understood here; otherwise the whole
     * sentence is kept (and goes to the LLM if needed). Message text is never split: a message clause
     * whose text runs to the end of the sentence ("tell mom I'm coming and bring milk") must be last.
     */
    fun parse(input: String): Rule? {
        val text = pronounKo.replace(input.trim().trimEnd('.', '!', '?', '।')) { m ->
            val w = m.value
            if (Lang.isDevanagari(w)) w.dropLast(2) + " को" else w.dropLast(2) + " ko"
        }
        if (text.isEmpty()) return null
        // FR-40: "watch me" / "dekho" / "मैं दिखाता हूँ" starts a demonstration.
        if (com.skynet.jarvis.skills.WatchMePhrases.isStart(text)) return Rule(actions = listOf(Action.WatchMe))
        // "when I say movie night, open YouTube and …" / "jab main bolu X to …": a spoken-trigger routine,
        // its steps parsed by this same chain grammar (all of them, or the LLM gets the sentence).
        RoutinePhrases.parseDefinition(text) { steps -> parse(steps)?.takeIf { it.trigger is Trigger.Now }?.actions }
            ?.let { return it }
        // A sentence cut by a pause arrives in pieces: "and search for MKBHD" — the leading connector goes.
        leadingConnector.find(text)?.let { m -> if (m.range.last + 1 < text.length) return parse(text.substring(m.range.last + 1)) }
        if (!hasConnector(text)) return parseOne(text)
        // A pure in-app goal ("open youtube and search lofi", "in YouTube search X and play the first video")
        // keeps the existing single-action form.
        // System commands (volume, torch, lock…) don't need the screen agent: chain them step by step.
        if (!conditional.containsMatchIn(text) && Grammar.parseGoal(text)?.none { it is com.skynet.jarvis.os.Cmd.System } == true) {
            parseOne(text)?.takeUnless { greedy(it) }?.let { return it }
        }
        chain(text)?.let { return it }
        return parseOne(text)?.takeUnless { greedy(it) }
    }

    /** Shortest-clause-first split where every clause parses; null if there's no split into ≥ 2 parts. */
    private fun chain(text: String): Rule? {
        val parts = connector.split(text).map { it.trim() }
        if (parts.size < 2 || parts.any { it.isEmpty() }) return null
        val seps = connector.findAll(text).map { it.value }.toList()
        fun join(i: Int, j: Int) = buildString {
            for (k in i until j) { append(parts[k]); if (k < j - 1) append(seps.getOrElse(k) { " " }) }
        }
        fun go(i: Int): List<Action>? {
            if (i == parts.size) return emptyList()
            for (j in i + 1..parts.size) {
                val clause = join(i, j)
                val rule = parseOne(clause) ?: continue
                // A keyword match ("volume … up") that spans a connector swallowed another command.
                if (j - i > 1 && greedy(rule)) continue
                // A message whose text isn't closed by a verb ("tell mom <text>") owns the rest of the sentence.
                if (j < parts.size && rule.actions.any { it is Action.SendMessage } && !sayHi.matches(clause)) continue
                val rest = go(j) ?: continue
                return rule.actions + rest
            }
            return null
        }
        val actions = go(0) ?: return null
        if (actions.size < 2) return null
        return Rule(actions = actions)
    }

    /** Matches found anywhere in the sentence — unsafe to trust when it spans several commands. */
    private fun greedy(rule: Rule): Boolean = rule.actions.singleOrNull().let { a ->
        a is Action.Volume || a is Action.GestureMode ||
            (a is Action.SystemCmd && a.command.startsWith("flashlight"))
    }

    /** One command (no splitting). */
    private fun parseOne(input: String): Rule? {
        val text = input.trim().trimEnd('.', '!', '?')
        val now = { a: Action -> Rule(actions = listOf(a)) }

        // These are safe even with conditional-sounding words.
        if (gestureOn.containsMatchIn(text)) return now(Action.GestureMode(true))
        if (gestureOff.containsMatchIn(text)) return now(Action.GestureMode(false))
        if (listRules.containsMatchIn(text)) return now(Action.ListRules)
        if (spendQuery.containsMatchIn(text)) return now(Action.SpendQuery(period(text), category(text)))

        if (conditional.containsMatchIn(text)) return null

        // Device commands first: "phone lock karo" must not become a call to "lock karo".
        Grammar.parseDevice(text)?.let { c -> deviceAction(c)?.let { return now(it) } }

        if (volUp.containsMatchIn(text) || volUpHi.containsMatchIn(denukta(text))) return now(Action.Volume(+2))
        if (volDown.containsMatchIn(text) || volDownHi.containsMatchIn(denukta(text))) return now(Action.Volume(-2))

        remember.find(text)?.let { return now(Action.Remember(it.groupValues[1].trim(), it.groupValues[2].trim())) }
        cancelRule.find(text)?.let { return now(Action.CancelRule(it.groupValues[1].trim())) }
        budget.find(text)?.let { return now(Action.SetBudget(it.groupValues[1].toDouble(), category(text))) }

        callNow.find(text)?.let { return now(Action.Call(it.groupValues[1].trim())) }
        callHinglish.find(text)?.let { return now(Action.Call(it.groupValues[1].trim())) }
        callHindi.find(text)?.let { return now(Action.Call(it.groupValues[1].trim())) }

        val amount = (payAmountFirst.find(text) ?: amountThenPay.find(text))?.groupValues?.get(1)?.toDoubleOrNull()
        if (amount != null) {
            val payee = payTo.find(text)?.groupValues?.get(1)?.trim()
                ?.takeUnless { here.matches(it) }
                ?: if (here.containsMatchIn(text)) "here" else null
            if (payee != null) return now(Action.Pay(payee, amount))
        }

        (msgHi.find(text) ?: sayHi.find(text))?.let { m -> message(m.groupValues[1], m.groupValues[2])?.let { return it } }
        (msgEn.find(text) ?: tellEn.find(text))?.let { m -> message(m.groupValues[1], m.groupValues[2])?.let { return it } }
        sendTo.find(text)?.let { m -> if (m.groupValues[1].none(Char::isDigit)) message(m.groupValues[2], m.groupValues[1])?.let { return it } }

        return appCommand(text)?.let(now)
    }

    /** open / search in / play on / tap / type / scroll… for any app, or a multi-step screen goal. */
    private fun appCommand(text: String): Action? {
        val steps = Grammar.parseGoal(text) ?: return null
        val c = steps.singleOrNull() ?: return Action.ScreenAct(Grammar.prep(text))
        return when (c) {
            is Cmd.Open -> Action.OpenApp(c.app)
            is Cmd.Search -> if (c.app != null) Action.OpenApp(c.app, c.query) else Action.ScreenAct(Grammar.prep(text))
            is Cmd.Play -> Action.ScreenAct(Grammar.prep(text))
            is Cmd.Tap -> Action.Tap(c.target)
            is Cmd.Type -> Action.TypeText(c.text, c.submit)
            else -> deviceAction(c)
        }
    }

    private fun deviceAction(c: Cmd): Action? = when (c) {
        is Cmd.System -> Action.SystemCmd(c.command)
        is Cmd.Media -> Action.Media(c.command)
        is Cmd.Scroll -> Action.Scroll(c.direction)
        else -> null
    }

    private fun message(to: String, body: String): Rule? {
        val who = to.trim().removePrefix("my ").trim()
        val text = fixMishearing(body.trim().trim('"', '“', '”'))
        if (who.isEmpty() || text.isEmpty()) return null
        // "whatsapp kholo aur…", "whatsapp pe X search karo" are app commands, not a message to "kholo"/"pe".
        if (who.lowercase() in notARecipient) return null
        return Rule(actions = listOf(Action.SendMessage(listOf(who), text)))
    }

    private val notARecipient = setOf(
        "pe", "par", "per", "mein", "me", "kholo", "open", "khol", "chalao", "app", "में", "पे", "पर", "खोलो",
    )

    // ───────────────────────────── corrections (FR-10) ─────────────────────────────
    /** "not X, Y" → wrong = X, right = Y; "no, I meant Y" → wrong = null, right = Y. */
    data class Correction(val wrong: String?, val right: String)

    private const val NEG_EN = "(?:no|nope|nah)"
    private const val NEG_HI = "(?:nahi\\s+nahi|nahi|nahin|nai|नहीं\\s+नहीं|नहीं|नही)"
    private const val PAL = "(?:\\s*,?\\s*(?:yaar|yar|re|bhai|ji|यार|भाई|जी))?"
    private const val MEANT = "(?:i\\s+(?:meant|mean|said)|(?:mera\\s+)?matlab(?:\\s+(?:tha|hai))?|maine\\s+(?:kaha|bola)(?:\\s+tha)?|" +
        "(?:मेरा\\s+)?मतलब(?:\\s+(?:था|है))?|मैंने\\s+(?:कहा|बोला)(?:\\s+था)?)"
    private val negMeant = Regex("^(?:$NEG_EN|$NEG_HI)$PAL\\s*[,!.]?\\s*$MEANT[,:]?\\s+(.+)$", ic)
    private val meant = Regex("^(?:actually|$MEANT)[,:]?\\s+(.+)$", ic)
    private val negEnComma = Regex("^$NEG_EN$PAL\\s*,\\s*(.+)$", ic)
    private val negHi = Regex("^$NEG_HI$PAL(\\s*,)?\\s+(.+)$", ic)
    private val notXButY = Regex("^not\\s+(.+?)(?:\\s*,\\s*|\\s+but\\s+)(.+)$", ic)
    private val xNahiY = Regex("^(.+?)\\s+$NEG_HI(\\s*,)?\\s+(.+)$", ic)
    /** "nahi chal raha", "youtube nahi khul raha": a complaint, not a correction (unless typed with a comma). */
    private val complaint = Regex("\\b(raha|rahi|rahe|hai|hain|tha|thi|hua|hui|hota|chal\\w*|khul\\w*|mil\\w*|karo|karna|kar|chahiye|chaiye|hoga)\\b|रहा|रही|है|था|हुआ|चाहिए", ic)
    /** "say X" / "X bolo": the new value is message text (shared with [SessionContext.correct]). */
    internal val textCue = Regex("^(?:say|tell|write|that|bolo|likho|kaho|ki|बोलो|लिखो|कहो|कि)\\s+|\\s+(?:bolo|bol do|likho|kaho|बोलो|लिखो|कहो)$", ic)
    private val notACorrection = setOf(
        "now", "abhi", "abhi nahi", "please", "ok", "okay", "theek hai", "later", "baad mein", "rehne do", "rehne de",
        "rahne do", "chhodo", "chodo", "mat karo", "kuch nahi", "wait", "ruko", "रहने दो", "छोड़ो", "अभी नहीं",
    )

    /** A correction of the previous command, or null. Pure phrase shape — whether it fits is [SessionContext.correct]'s call. */
    fun correction(input: String): Correction? {
        val t = input.trim().trimEnd('.', '!', '?', '।').replace(Regex("\\s+"), " ")
        fun ok(right: String, typed: Boolean = true): Boolean {
            val r = right.trim().lowercase()
            return r.isNotEmpty() && r !in notACorrection && !SessionContext.isSessionEnd(r) &&
                (typed || textCue.containsMatchIn(r) || !complaint.containsMatchIn(r))
        }
        negMeant.matchEntire(t)?.let { m -> return m.groupValues[1].takeIf(::ok)?.let { Correction(null, it.trim()) } }
        meant.matchEntire(t)?.let { m -> return m.groupValues[1].takeIf(::ok)?.let { Correction(null, it.trim()) } }
        negEnComma.matchEntire(t)?.let { m -> return m.groupValues[1].takeIf(::ok)?.let { Correction(null, it.trim()) } }
        negHi.matchEntire(t)?.let { m ->
            val right = m.groupValues[2]
            return if (ok(right, typed = m.groupValues[1].isNotEmpty())) Correction(null, right.trim()) else null
        }
        notXButY.matchEntire(t)?.let { m -> if (ok(m.groupValues[2])) return Correction(m.groupValues[1].trim(), m.groupValues[2].trim()) }
        xNahiY.matchEntire(t)?.let { m ->
            val right = m.groupValues[3]
            if (ok(right, typed = m.groupValues[2].isNotEmpty())) return Correction(m.groupValues[1].trim(), right.trim())
        }
        return null
    }

    /** Speech recognisers often hear a lone "hi" as "high" / "hai" / "hay". */
    fun fixMishearing(t: String): String = when (t.lowercase()) {
        "high", "hai", "hay", "hii", "hiii", "हाय", "हाई" -> "hi"
        else -> t
    }

    private fun period(t: String): String {
        val s = t.lowercase()
        return when {
            "last month" in s || "pichhle mahine" in s || "pichle mahine" in s -> "last_month"
            "today" in s || "aaj" in s -> "today"
            "week" in s || "hafte" in s || "hafta" in s -> "week"
            else -> "month"
        }
    }

    private fun category(t: String): String? {
        val words = t.lowercase().split(Regex("[^a-z]+")).toSet()
        return categories.entries.firstOrNull { (_, keys) -> keys.any { it in words } }?.key
    }
}
