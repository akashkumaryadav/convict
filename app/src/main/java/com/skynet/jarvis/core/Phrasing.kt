/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import com.skynet.jarvis.rules.Action
import kotlin.random.Random

/** How much Skynet says after a quick action (scroll, volume, media keys, Back…). */
enum class Confirmations {
    /** A short sentence every time ("Okay, scrolled down."). */
    ALWAYS,
    /** One or two words for quick actions ("Okay."), a normal sentence otherwise. Default. */
    SHORT,
    /** Quick actions get only a soft tone; anything else still answers normally. */
    NEEDED;

    companion object {
        fun of(name: String?) = entries.firstOrNull { it.name == name } ?: SHORT
    }
}

/**
 * Conversational, varied replies, so Skynet doesn't say the same robotic "Done." every time.
 *  • every phrase has a few variations; the same one is never used twice in a row (per phrase key)
 *  • Hindi/Hinglish replies are Devanagari so the hi-IN voice pronounces them properly
 *  • quick actions are kept to a word or a tone ([Confirmations])
 *  • the owner's preferred address ("Akash", "boss"…) is added now and then — never twice in a row
 * Pure Kotlin (unit-tested); [Replies] is the app-wide instance.
 */
class Phrasing(
    private val random: Random = Random.Default,
    var mode: () -> Confirmations = { Confirmations.SHORT },
    var address: () -> String = { "" },
    /** Chance that a positive acknowledgement includes the preferred address. */
    private val addressChance: Double = 0.25,
) {
    private val last = HashMap<String, String>()
    private var addressedLast = false

    /** One of [options], never the one used last time for [key]. */
    fun pick(key: String, options: List<String>): String = synchronized(this) {
        require(options.isNotEmpty())
        val prev = last[key]
        val pool = if (options.size > 1) options.filter { it != prev }.ifEmpty { options } else options
        pool[random.nextInt(pool.size)].also { last[key] = it }
    }

    private fun pick(lang: String, key: String, en: List<String>, hi: List<String>) =
        if (lang == "hi") pick("$key.hi", hi) else pick("$key.en", en)

    /** Adds ", <address>" to a short positive reply now and then. */
    fun addressed(text: String): String = synchronized(this) {
        val name = address().trim()
        if (name.isEmpty() || text.isBlank() || text.length > 48) return text
        if (addressedLast || random.nextDouble() >= addressChance) { addressedLast = false; return text }
        addressedLast = true
        val end = text.trimEnd()
        val punct = end.takeLastWhile { it in ".!।" }
        return end.dropLast(punct.length) + ", $name" + punct.ifEmpty { "." }
    }

    // ── General ──

    fun done(lang: String) = addressed(pick(lang, "done",
        listOf("Done.", "All set.", "There you go.", "Okay, done.", "Sure, done."),
        listOf("हो गया।", "ठीक है, कर दिया।", "बस, हो गया।", "लीजिए, हो गया।")))

    fun cancelled(lang: String) = pick(lang, "cancelled",
        listOf("Okay, cancelled.", "Alright, I won't.", "Okay, cancelled it."),
        listOf("ठीक है, रद्द कर दिया।", "ठीक है, नहीं करता।", "ठीक है, छोड़ दिया।"))

    fun notUnderstood(lang: String) = pick(lang, "notUnderstood",
        listOf("Sorry, I didn't understand that.", "Sorry, I didn't catch that.", "Hmm, I didn't get that. Could you say it again?"),
        listOf("माफ़ कीजिए, समझ नहीं आया।", "माफ़ कीजिए, मैं समझ नहीं पाया।", "समझ नहीं आया, एक बार फिर से बोलिए?"))

    /** Read-back before acting: "<description>. Shall I?" */
    fun confirm(lang: String, description: String) = "$description. " + pick(lang, "confirm",
        listOf("Shall I?", "Should I go ahead?", "Okay to do that?"),
        listOf("कर दूँ?", "करूँ?", "कर दूँ क्या?"))

    /** A saved automation (runs later). */
    fun saved(lang: String, description: String) = pick(lang, "saved",
        listOf("Got it.", "Okay, noted.", "Sure, I'll do that."),
        listOf("ठीक है।", "ठीक है, याद रखूँगा।", "जी, कर दूँगा।")) + " $description"

    // ── Apps ──

    fun opening(lang: String, app: String) = addressed(pick(lang, "opening",
        listOf("Opening $app.", "Sure, opening $app.", "Okay, $app.", "On it, opening $app."),
        listOf("$app खोल रहा हूँ।", "लो, $app खुल रहा है।", "ठीक है, $app खोलता हूँ।")))

    fun opened(lang: String, what: String) = pick(lang, "opened",
        listOf("Opened $what.", "Okay, $what is open.", "Here's $what."),
        listOf("$what खोल दिया।", "लो, $what खुल गया।"))

    /** "Searching for lofi on YouTube." A very short (likely misheard) query is never varied or glued on. */
    fun searching(lang: String, query: String, app: String? = null): String {
        val q = query.trim()
        if (q.length <= 2) return if (lang == "hi") (if (app != null) "$app पर \"$q\" खोज रहा हूँ।" else "\"$q\" खोज रहा हूँ।")
        else "Searching for $q${app?.let { " on $it" } ?: ""}."
        return if (app != null) pick(lang, "searchingIn",
            listOf("Searching for $q on $app.", "Looking up $q on $app.", "Okay, searching $app for $q."),
            listOf("$app पर $q खोज रहा हूँ।", "ठीक है, $app पर $q ढूँढ रहा हूँ।", "लो, $app पर $q खोजता हूँ।"))
        else pick(lang, "searching",
            listOf("Searching for $q.", "Looking up $q.", "Okay, searching for $q."),
            listOf("$q खोज रहा हूँ।", "ठीक है, $q ढूँढ रहा हूँ।"))
    }

    fun webSearch(lang: String, query: String) = pick(lang, "web",
        listOf("Searching the web for $query.", "Looking up $query on the web.", "Okay, searching the web for $query."),
        listOf("वेब पर $query खोज रहा हूँ।", "ठीक है, वेब पर $query ढूँढ रहा हूँ।"))

    fun playing(lang: String, what: String, app: String) = pick(lang, "playing",
        listOf("Playing $what on $app.", "Sure, playing $what on $app.", "Okay, $what on $app."),
        listOf("$app पर $what चला रहा हूँ।", "लो, $app पर $what चल रहा है।", "ठीक है, $app पर $what लगाता हूँ।"))

    fun tapped(lang: String, label: String) = pick(lang, "tapped",
        listOf("Tapped $label.", "Okay, tapped $label.", "Pressed $label."),
        listOf("$label दबा दिया।", "ठीक है, $label दबाया।"))

    fun typed(lang: String, submit: Boolean) = if (submit) pick(lang, "typedSubmit",
        listOf("Typed and submitted.", "Typed it and sent it off.", "Done, typed and submitted."),
        listOf("लिखकर भेज दिया।", "लिख दिया और भेज दिया।"))
    else pick(lang, "typed", listOf("Typed it.", "Okay, typed.", "Typed that in."), listOf("लिख दिया।", "ठीक है, लिख दिया।"))

    fun calling(lang: String, name: String) = pick(lang, "calling",
        listOf("Calling $name.", "Sure, calling $name.", "Okay, calling $name now."),
        listOf("$name को कॉल कर रहा हूँ।", "ठीक है, $name को कॉल लगा रहा हूँ।", "लो, $name को कॉल कर रहा हूँ।"))

    // ── Quick actions ──

    /**
     * The reply when the actions themselves said nothing. Quick actions (scroll, volume, media keys,
     * Back/Home…) follow [mode]: a short sentence, a word or two, or "" (= just a soft tone).
     */
    fun ack(actions: List<Action>, lang: String): String {
        if (actions.isEmpty() || !actions.all(::isQuick)) return done(lang)
        return when (mode()) {
            Confirmations.NEEDED -> ""
            Confirmations.SHORT -> pick(lang, "quick",
                listOf("Okay.", "Done.", "Got it.", "Sure."),
                listOf("ठीक है।", "हो गया।", "लो।", "जी।"))
            Confirmations.ALWAYS -> describeQuick(actions.last(), lang) ?: done(lang)
        }
    }

    private fun describeQuick(a: Action, lang: String): String? = when (a) {
        is Action.Scroll -> {
            val (en, hi) = when (a.direction) {
                "up" -> "up" to "ऊपर"; "left" -> "left" to "बाएँ"; "right" -> "right" to "दाएँ"; else -> "down" to "नीचे"
            }
            pick(lang, "scroll", listOf("Scrolled $en.", "Okay, scrolled $en."), listOf("$hi कर दिया।", "ठीक है, $hi कर दिया।"))
        }
        is Action.Volume -> if (a.steps > 0) pick(lang, "volUp", listOf("Volume up.", "Okay, louder."), listOf("आवाज़ बढ़ा दी।", "ठीक है, आवाज़ बढ़ा दी।"))
        else pick(lang, "volDown", listOf("Volume down.", "Okay, quieter."), listOf("आवाज़ कम कर दी।", "ठीक है, आवाज़ कम की।"))
        is Action.Media -> when (a.command) {
            "pause", "stop" -> pick(lang, "pause", listOf("Paused.", "Okay, paused."), listOf("रोक दिया।", "ठीक है, रोक दिया।"))
            "play" -> pick(lang, "play", listOf("Playing.", "Okay, playing."), listOf("चला दिया।", "ठीक है, चला दिया।"))
            "next" -> pick(lang, "next", listOf("Next one.", "Skipped."), listOf("अगला लगा दिया।", "अगला चला दिया।"))
            "previous" -> pick(lang, "prev", listOf("Previous one.", "Going back one."), listOf("पिछला लगा दिया।", "पिछला चला दिया।"))
            else -> null
        }
        is Action.SystemCmd -> when (a.command) {
            "back" -> pick(lang, "back", listOf("Went back.", "Okay, back."), listOf("पीछे चला गया।", "ठीक है, पीछे।"))
            "home" -> pick(lang, "home", listOf("Home.", "Okay, home screen."), listOf("होम पर आ गया।", "ठीक है, होम।"))
            else -> null
        }
        else -> null
    }

    companion object {
        /** Frequent, instantly visible actions: confirming them out loud every time feels robotic. */
        fun isQuick(a: Action): Boolean = when (a) {
            is Action.Scroll, is Action.Volume, is Action.Media -> true
            is Action.SystemCmd -> a.command in QUICK_SYSTEM || a.command.startsWith("volume_")
            else -> false
        }

        private val QUICK_SYSTEM = setOf(
            "back", "home", "recents", "notifications", "quick_settings", "dismiss_notifications",
            "mute", "unmute", "volume_panel", "flashlight_on", "flashlight_off", "split_screen",
        )
    }
}

/** The app-wide [Phrasing]; [bind] wires it to the owner's preferences (Setup → Voice). */
object Replies {
    val p = Phrasing()

    fun bind(prefs: Prefs) {
        p.mode = { Confirmations.of(prefs.confirmations) }
        p.address = { prefs.preferredAddress }
    }
}
