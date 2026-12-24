/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.os.Fuzzy
import com.skynet.jarvis.os.Grammar
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule

/**
 * What the current conversation is about, so follow-ups work without repeating yourself:
 *  - "open YouTube" → "search lofi"            searches in YouTube (last app)
 *  - "call papa"    → "message him hi" / "usko call karo"   → Papa (last contact)
 *  - "volume up"    → "aur" / "again" / "ek aur"           repeats the last repeatable action
 *  - "scroll down"  → "next"                               scrolls again
 *  - "open YouTube" → "no, I meant Spotify" / "nahi yaar Spotify" / "नहीं, Spotify"   corrects the last command (FR-10)
 *
 * Deterministic and tiny: it rewrites already-parsed actions, never guesses. One instance per voice
 * session (a fresh one per typed command, which still resolves context *inside* a chained command).
 * [resolve] rewrites the rule and remembers it as the last command (what a correction fixes);
 * [observe] is called only after a step actually ran.
 */
class SessionContext {
    var lastApp: String? = null
        private set
    var lastContact: String? = null
        private set
    var lastQuery: String? = null
        private set
    var lastAction: Action? = null
        private set
    /** The last command understood in this conversation (ran, failed or was cancelled) — what "no, I meant…" fixes. */
    var lastCommand: Rule? = null
        private set

    val isEmpty get() = lastApp == null && lastContact == null && lastQuery == null && lastAction == null

    /** Records a step that ran successfully. */
    fun observe(a: Action) {
        when (a) {
            is Action.OpenApp -> { lastApp = a.name; a.query?.let { lastQuery = it } }
            is Action.Call -> lastContact = a.contact
            is Action.SendMessage -> a.to.singleOrNull()?.let { lastContact = it }
            is Action.ScreenAct -> Grammar.parseGoal(a.goal)?.forEach { c ->
                when (c) {
                    is Cmd.Open -> lastApp = c.app
                    is Cmd.Search -> { c.app?.let { lastApp = it }; lastQuery = c.query }
                    is Cmd.Play -> { c.app?.let { lastApp = it }; if (c.query.isNotBlank()) lastQuery = c.query }
                    else -> Unit
                }
            }
            else -> Unit
        }
        lastAction = a
    }

    fun observeAll(actions: List<Action>) = actions.forEach(::observe)

    /**
     * "again" / "aur" / "ek aur" (and "next" after a scroll or volume change) → the last repeatable
     * action, or null when the phrase isn't a repeat or there is nothing sensible to repeat.
     */
    fun repeat(utterance: String): Rule? {
        // A correction re-runs the last command too, fixed (the router asks here for both).
        correct(utterance)?.let { return it }
        val t = norm(utterance)
        val last = lastAction ?: return null
        val isNext = t in nextWords
        if (t !in repeatWords && !isNext) return null
        val again = when (last) {
            is Action.Volume, is Action.Scroll -> last
            is Action.Media -> if (!isNext && last.command in setOf("next", "previous")) last else null
            is Action.SystemCmd -> if (!isNext && last.command == "back") last else null
            else -> null
        } ?: return null
        return Rule(actions = listOf(again))
    }

    /**
     * Fills in what the command left out, step by step (a chain's later steps see its earlier ones):
     * pronouns → last contact; a search/play with no app → last app; drops an "open X" that the next
     * step ("search lofi in X") makes redundant.
     */
    fun resolve(rule: Rule): Rule {
        if (rule.actions.isEmpty()) return rule
        var app = lastApp
        var contact = lastContact
        val out = ArrayList<Action>()
        for (raw in rule.actions) {
            val a = rewrite(raw, app, contact)
            when (a) {
                is Action.OpenApp -> app = a.name
                is Action.Call -> contact = a.contact.takeUnless { isPronoun(it) } ?: contact
                is Action.SendMessage -> a.to.singleOrNull()?.takeUnless { isPronoun(it) }?.let { contact = it }
                else -> Unit
            }
            val prev = out.lastOrNull()
            if (prev is Action.OpenApp && prev.query == null && a is Action.OpenApp && a.query != null &&
                a.name.equals(prev.name, ignoreCase = true)
            ) out.removeAt(out.size - 1)
            out += a
        }
        return (if (out == rule.actions) rule else rule.copy(actions = out)).also { lastCommand = it }
    }

    /**
     * FR-10: "no, I meant X" / "not X, Y" / "actually X" / "nahi yaar X" / "matlab X" / "नहीं, X" / "मेरा मतलब X"
     * → the last command with its most relevant slot (app, search query, contact, number, message text)
     * replaced, or a whole new command when X is one. Null when it isn't a correction or there's nothing
     * to correct. Outbound results (contact / message) are only returned: the router still confirms them.
     */
    fun correct(utterance: String): Rule? {
        val last = lastCommand ?: return null
        val c = FastParser.correction(utterance) ?: return null
        FastParser.parse(c.right)?.let { return it }
        val target = pick(last.actions, c) ?: return null
        val actions = last.actions.toMutableList()
        actions[target.index] = replace(actions[target.index], target, c.right.let { stripCue(it, target.slot) }) ?: return null
        return last.copy(actions = actions)
    }

    private enum class Slot { APP, QUERY, CONTACT, TEXT, NUMBER }
    private class SlotRef(val index: Int, val slot: Slot, val value: String)

    private fun slots(i: Int, a: Action): List<SlotRef> {
        fun ref(s: Slot, v: String?) = v?.takeIf { it.isNotBlank() || s == Slot.NUMBER }?.let { SlotRef(i, s, it) }
        return when (a) {
            is Action.OpenApp -> listOfNotNull(ref(Slot.APP, a.name), ref(Slot.QUERY, a.query))
            is Action.ScreenAct -> when (val c = Grammar.parseGoal(a.goal)?.singleOrNull()) {
                is Cmd.Search -> listOfNotNull(ref(Slot.APP, c.app), ref(Slot.QUERY, c.query))
                is Cmd.Play -> listOfNotNull(ref(Slot.APP, c.app), ref(Slot.QUERY, c.query))
                else -> emptyList()
            }
            is Action.Call -> listOfNotNull(ref(Slot.CONTACT, a.contact))
            is Action.SendMessage -> listOfNotNull(ref(Slot.CONTACT, a.to.singleOrNull()), ref(Slot.TEXT, a.text))
            is Action.Pay -> listOfNotNull(ref(Slot.CONTACT, a.payee), ref(Slot.NUMBER, a.amount?.let(::num)))
            is Action.SystemCmd -> listOfNotNull(ref(Slot.NUMBER, volumeLevel.matchEntire(a.command)?.groupValues?.get(2)))
            is Action.Volume -> listOfNotNull(ref(Slot.NUMBER, ""))
            is Action.Tap -> listOfNotNull(ref(Slot.QUERY, a.target))
            is Action.TypeText -> listOfNotNull(ref(Slot.TEXT, a.text))
            else -> emptyList()
        }
    }

    /** The slot the correction is about: the one naming [Correction.wrong], else by the shape of the new value. */
    private fun pick(actions: List<Action>, c: FastParser.Correction): SlotRef? {
        val all = actions.withIndex().flatMap { (i, a) -> slots(i, a) }
        val number = Grammar.number(c.right) ?: c.right.toDoubleOrNull()?.toInt()
        c.wrong?.let { w ->
            val wn = Grammar.number(w)
            return all.filter { it.slot != Slot.NUMBER || wn != null }
                .map { it to if (it.slot == Slot.NUMBER) (if (Grammar.number(it.value) == wn) 100 else 0) else Fuzzy.score(w, it.value) }
                .filter { it.second >= 55 }
                .maxByOrNull { it.second }?.first
        }
        if (number != null) return all.lastOrNull { it.slot == Slot.NUMBER }
        val words = c.right.trim().split(Regex("\\s+")).size
        val wanted: Slot? = when {
            FastParser.textCue.containsMatchIn(c.right) -> Slot.TEXT
            appCue.containsMatchIn(c.right) -> Slot.APP
            else -> null
        }
        wanted?.let { w -> return all.lastOrNull { it.slot == w } }
        // No hint: the most likely mishearing of the last step that has a slot.
        for (i in actions.indices.reversed()) {
            val mine = all.filter { it.index == i && it.slot != Slot.NUMBER }
            if (mine.isEmpty()) continue
            val prefer = when (actions[i]) {
                is Action.SendMessage -> if (words <= 2) Slot.CONTACT else Slot.TEXT
                else -> listOf(Slot.QUERY, Slot.CONTACT, Slot.TEXT, Slot.APP).first { s -> mine.any { it.slot == s } }
            }
            return mine.firstOrNull { it.slot == prefer }
        }
        return null
    }

    private fun replace(a: Action, at: SlotRef, value: String): Action? {
        if (value.isBlank()) return null
        return when (a) {
            is Action.OpenApp -> if (at.slot == Slot.APP) a.copy(name = value) else a.copy(query = value)
            is Action.ScreenAct -> Action.ScreenAct(a.goal.replace(at.value, value, ignoreCase = true))
            is Action.Call -> a.copy(contact = value)
            is Action.SendMessage -> if (at.slot == Slot.CONTACT) a.copy(to = listOf(value)) else a.copy(text = value)
            is Action.Pay -> if (at.slot == Slot.NUMBER) value.toAmount()?.let { a.copy(amount = it) } else a.copy(payee = value)
            is Action.SystemCmd -> Grammar.number(value)?.let { n ->
                Action.SystemCmd(Grammar.volumeCommand(n, percent = a.command.startsWith("volume_pct_")))
            }
            is Action.Volume -> Grammar.number(value)?.let { Action.SystemCmd(Grammar.volumeCommand(it, percent = false)) }
            is Action.Tap -> a.copy(target = value)
            is Action.TypeText -> a.copy(text = value)
            else -> null
        }
    }

    private fun String.toAmount(): Double? = Grammar.number(this)?.toDouble() ?: toDoubleOrNull()

    /** "say hello" → "hello" (text), "on spotify" / "spotify pe" → "spotify" (app). */
    private fun stripCue(v: String, slot: Slot): String = when (slot) {
        Slot.TEXT -> FastParser.textCue.replace(v.trim(), " ").trim()
        Slot.APP -> appCue.replace(v.trim(), " ").trim()
        else -> v.trim()
    }

    private fun rewrite(a: Action, app: String?, contact: String?): Action = when (a) {
        is Action.Call -> if (contact != null && isPronoun(a.contact)) a.copy(contact = contact) else a
        is Action.SendMessage ->
            if (contact != null && a.to.any(::isPronoun)) a.copy(to = a.to.map { if (isPronoun(it)) contact else it }) else a
        is Action.ScreenAct -> if (app == null) a else {
            // Only the simple single-step shapes; real multi-step goals keep their own wording.
            when (val c = Grammar.parseGoal(a.goal)?.singleOrNull()) {
                is Cmd.Search -> if (c.app == null) Action.OpenApp(app, c.query) else a
                is Cmd.Play -> if (c.app == null && c.query.isNotBlank()) Action.ScreenAct("play ${c.query} on $app") else a
                else -> a
            }
        }
        else -> a
    }

    /** One line for the LLM prompt (LLM path only); null when there's nothing to say. */
    fun promptHint(): String? {
        if (lastApp == null && lastContact == null && lastQuery == null) return null
        return buildString {
            append("Context (earlier in this conversation):")
            lastApp?.let { append(" app=").append(it) }
            lastContact?.let { append(" person=").append(it) }
            lastQuery?.let { append(" search=").append(it) }
            append(". him/her/usko/unko = that person; a search with no app = in that app.")
        }
    }

    override fun toString() =
        "SessionContext(app=$lastApp, contact=$lastContact, query=$lastQuery, last=${lastAction?.let { it::class.simpleName }})"

    companion object {
        private val volumeLevel = Regex("volume_(level|pct)_(\\d+)")
        private fun num(d: Double) = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()
        private val appCue = Regex("^(?:on|in)\\s+|\\s+(?:pe|par|mein|me|में|पर|पे)$", RegexOption.IGNORE_CASE)

        private fun norm(s: String) = s.lowercase().trim().trimEnd('.', '!', '?', '।').replace(Regex("\\s+"), " ")

        private val pronouns = setOf(
            "him", "her", "them", "he", "she", "that person", "same person",
            "us", "un", "is", "in", "use", "unhe", "unhein", "inhe", "wahi", "wohi", "usse", "unse",
            "उस", "उन", "इस", "इन", "उसे", "उन्हें", "उन्हे", "इन्हें", "वही",
        )

        /** "him", "her back", "usko" → true. */
        fun isPronoun(who: String): Boolean {
            val w = norm(who).removeSuffix(" back").removeSuffix(" again").removeSuffix(" ko").removeSuffix(" को").trim()
            return w in pronouns || w in setOf("usko", "unko", "isko", "inko", "उसको", "उनको", "इसको", "इनको")
        }

        val repeatWords = setOf(
            "again", "once more", "one more", "one more time", "more", "a bit more", "a little more", "do it again",
            "same again", "repeat", "repeat that", "aur", "aur ek", "ek aur", "aur thoda", "thoda aur", "aur karo",
            "phir se", "fir se", "phirse", "firse", "dobara", "dubara", "ek baar aur", "phir se karo", "dobara karo",
            "और", "एक और", "और एक", "थोड़ा और", "थोड़ा और", "फिर से", "दोबारा", "और करो",
        )
        val nextWords = setOf("next", "agla", "aage", "अगला", "आगे")

        /** Phrases that end a follow-up conversation (checked on follow-up turns only). */
        private val endWords = setOf(
            "bas", "stop", "that's all", "thats all", "that is all", "that's it", "thats it", "that will be all",
            "thank you", "thanks", "thank you so much", "thanks a lot", "thank u", "ok thanks", "okay thanks",
            "ok thank you", "okay thank you", "no thanks", "no thank you", "nothing", "nothing else", "no", "nope",
            "ho gaya", "ho gya", "hogaya", "bas karo", "bas ho gaya", "bas itna hi", "itna hi", "theek hai bas",
            "thik hai bas", "ok bas", "okay bas", "dhanyavad", "dhanyawad", "dhanyavaad", "shukriya", "kuch nahi",
            "nahi", "bye", "goodbye", "good bye", "ok bye", "okay bye", "cancel", "never mind", "nevermind",
            "बस", "धन्यवाद", "शुक्रिया", "हो गया", "बस करो", "कुछ नहीं", "नहीं", "ठीक है बस", "बस इतना ही",
        )

        fun isSessionEnd(utterance: String?): Boolean {
            val t = norm(utterance ?: return false).replace(Regex("^(?:convict|skynet|jarvis)\\s+"), "")
            return t in endWords
        }
    }
}
