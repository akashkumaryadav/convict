/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.os.Grammar
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule

/**
 * What the current conversation is about, so follow-ups work without repeating yourself:
 *  - "open YouTube" → "search lofi"            searches in YouTube (last app)
 *  - "call papa"    → "message him hi" / "usko call karo"   → Papa (last contact)
 *  - "volume up"    → "aur" / "again" / "ek aur"           repeats the last repeatable action
 *  - "scroll down"  → "next"                               scrolls again
 *
 * Deterministic and tiny: it rewrites already-parsed actions, never guesses. One instance per voice
 * session (a fresh one per typed command, which still resolves context *inside* a chained command).
 * [resolve] is pure; [observe] is called only after a step actually ran.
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
        return if (out == rule.actions) rule else rule.copy(actions = out)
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
