/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.exec.Untrusted
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Prompts are short and example-driven: small on-device models follow examples far better than
 * long instructions, and on a phone every prompt token costs prefill time.
 *
 * The rule-compile prompt is split in two so the LLM can cache the expensive part:
 *  - [COMPILE_STATIC]: instructions + schema. Identical for every command, so [LlmBrain]
 *    prefills it ONCE into a base session and clones that session per command.
 *  - [compileDynamic]: clock, contacts, 2–3 relevant examples picked from [EXAMPLES], the command.
 *
 * Output is primed with "{" and asked to omit default fields (no description, no trigger for
 * "now", no once=true) — fewer output tokens = faster decode. [com.skynet.jarvis.rules.Describe]
 * writes the read-back sentence instead.
 */
object Prompts {

    // ───────────────────────────── ACTION SCHEMA (single source of truth) ─────────────────────────
    // One line per action type the RuleEngine understands. To add an action: add ONE line here
    // (and optionally an example in EXAMPLES). Keys the app doesn't know yet are ignored when the
    // JSON is decoded (RuleJson.ignoreUnknownKeys), so lines may land before their Kotlin type.
    val ACTION_SCHEMA: List<String> = listOf(
        """{"type":"send","to":["<person>"],"text":"<message>","vary":false}   send WhatsApp""",
        """{"type":"reply","text":"<exact text>"} | {"type":"reply","instruction":"<what to say>"}   reply to the trigger message""",
        """{"type":"call","contact":"<person>"}""",
        """{"type":"pay","payee":"<place|here|person|upi id>","amount":<rupees>}""",
        """{"type":"open_app","name":"<app>","query":"<optional search text>"}""",
        """{"type":"speak","text":"..."} {"type":"notify","text":"..."}""",
        """{"type":"volume","steps":<+/- int>} {"type":"gesture_mode","on":true|false}""",
        """{"type":"remember","alias":"<nickname>","contact":"<contact name>"}""",
        """{"type":"spend_query","period":"today|week|month|last_month","category":"<optional>"}""",
        """{"type":"set_budget","amount":<rupees>,"category":"<optional>"}""",
        """{"type":"list_rules"} {"type":"cancel_rule","match":"<words>"}""",
        // >>> APP-CONTROL ACTIONS (os/ package)
        """{"type":"tap","target":"<on-screen text|first video>"} {"type":"type_text","text":"..","submit":false}""",
        """{"type":"scroll","direction":"down|up"} {"type":"media","command":"play_pause|next|previous"}""",
        """{"type":"system","command":"back|home|screenshot|lock|flashlight_on|flashlight_off|mute|wifi|bluetooth|dnd_on|dnd_off"}""",
        """{"type":"screen_act","goal":"<multi-step task inside an app>"}""",
        // <<< END PARALLEL-AGENT ACTIONS
    )
    // ─────────────────────────────────────────────────────────────────────────────────────────────

    /** Instructions + schema. Never put anything time- or user-dependent in here (it is cached). */
    val COMPILE_STATIC: String = """
Turn the user's command (English/Hindi/Hinglish) into ONE JSON rule. Output only JSON.
Shape: {"trigger":T,"actions":[A,...],"once":false,"validFor":"today|tomorrow|week"}
Leave out "trigger" if it runs now, "once" if true, "validFor" if not time-limited.
Rules:
- A plain command with no if/when/whenever/jab/agar/every/daily/roz/har/at <time>/after ALWAYS runs NOW: no trigger.
- "message|text|whatsapp X <words>" or "X ko <words> bhejo/bolo" means SEND <words> to X now.
- Trigger "message" ONLY when waiting for X to message first ("when X messages", "X ka message aaye").
T:
{"type":"message","app":"whatsapp|sms|telegram|any","from":"<person>","contains":"<optional>"}
{"type":"call_ended"}
{"type":"time","hour":0-23,"minute":0-59,"repeat":"once|daily|weekdays|weekends"}
{"type":"place","place":"<saved place>"}
{"type":"spend","over":<rupees>,"period":"today|week|month","category":"<optional>"}
{"type":"phrase","phrases":["<phrase>"]}
A:
${ACTION_SCHEMA.joinToString("\n")}
Categories: food, groceries, travel, shopping, bills, entertainment, health, other.
""".trim()

    /** A few-shot example. [json] is the full expected output (starting with '{'). */
    data class Example(val user: String, val json: String)

    /** Pool for dynamic few-shot selection. Keep outputs minimal (no defaults) — they teach brevity. */
    val EXAMPLES: List<Example> = listOf(
        Example("open youtube",
            """{"actions":[{"type":"open_app","name":"YouTube"}]}"""),
        Example("search lofi music on youtube",
            """{"actions":[{"type":"open_app","name":"YouTube","query":"lofi music"}]}"""),
        Example("message vishwa hi",
            """{"actions":[{"type":"send","to":["vishwa"],"text":"hi"}]}"""),
        Example("message Vishwa that I reached home",
            """{"actions":[{"type":"send","to":["vishwa"],"text":"I reached home"}]}"""),
        Example("open youtube and turn the volume up",
            """{"actions":[{"type":"open_app","name":"YouTube"},{"type":"volume","steps":2}]}"""),
        Example("youtube kholo phir lofi search karo uske baad awaaz badhao",
            """{"actions":[{"type":"open_app","name":"YouTube","query":"lofi"},{"type":"volume","steps":2}]}"""),
        Example("turn on the torch and call papa",
            """{"actions":[{"type":"system","command":"flashlight_on"},{"type":"call","contact":"papa"}]}"""),
        Example("whatsapp rahul I'm running late",
            """{"actions":[{"type":"send","to":["rahul"],"text":"I'm running late"}]}"""),
        Example("priya ko bolo main 10 minute mein aa raha hoon",
            """{"actions":[{"type":"send","to":["priya"],"text":"Main 10 minute mein aa raha hoon"}]}"""),
        Example("if mom messages today on whatsapp reply her I'll call you at 8",
            """{"trigger":{"type":"message","app":"whatsapp","from":"mom"},"actions":[{"type":"reply","text":"I'll call you at 8"}],"validFor":"today"}"""),
        Example("call papa once my current call disconnects",
            """{"trigger":{"type":"call_ended"},"actions":[{"type":"call","contact":"papa"}]}"""),
        Example("papa ko call karna jab meri call khatam ho",
            """{"trigger":{"type":"call_ended"},"actions":[{"type":"call","contact":"papa"}]}"""),
        Example("I'm at my regular shop, pay 250",
            """{"actions":[{"type":"pay","payee":"regular shop","amount":250}]}"""),
        Example("har roz subah 7 baje Rahul aur Priya ko good morning bhejo",
            """{"trigger":{"type":"time","hour":7,"minute":0,"repeat":"daily"},"actions":[{"type":"send","to":["rahul","priya"],"text":"Good morning","vary":true}],"once":false}"""),
        Example("if Neha asks about dinner, tell her politely I'm busy tonight",
            """{"trigger":{"type":"message","app":"any","from":"neha","contains":"dinner"},"actions":[{"type":"reply","instruction":"politely say I'm busy tonight"}],"validFor":"today"}"""),
        Example("alert me if I spend more than 3000 on food this week",
            """{"trigger":{"type":"spend","over":3000,"period":"week","category":"food"},"actions":[{"type":"speak","text":"Food spending this week crossed 3000 rupees"}],"once":false}"""),
        Example("boss ka message aaye to mujhe bata dena",
            """{"trigger":{"type":"message","app":"any","from":"boss"},"actions":[{"type":"speak","text":"Boss ka message aaya hai"}],"once":false}"""),
        Example("remind me at 6 pm to drink water",
            """{"trigger":{"type":"time","hour":18,"minute":0,"repeat":"once"},"actions":[{"type":"notify","text":"Drink water"}]}"""),
        Example("jab main office pahunchu to mujhe mail check karna yaad dilana",
            """{"trigger":{"type":"place","place":"office"},"actions":[{"type":"notify","text":"Check mail"}]}"""),
        Example("jab main bolu good night to dnd on karo aur phone lock karo",
            """{"trigger":{"type":"phrase","phrases":["good night"]},"actions":[{"type":"system","command":"dnd_on"},{"type":"system","command":"lock"}],"once":false}"""),
        Example("spotify kholo",
            """{"actions":[{"type":"open_app","name":"Spotify"}]}"""),
        Example("volume thoda kam karo",
            """{"actions":[{"type":"volume","steps":-2}]}"""),
    )

    private val stopwords = setOf(
        "a", "an", "the", "to", "of", "on", "in", "my", "me", "i", "is", "it", "and", "for", "at", "her",
        "him", "ko", "ka", "ki", "ke", "se", "hai", "main", "mujhe", "please", "karo", "kar", "do",
    )

    /** Words that make a command conditional / scheduled (i.e. NOT "now"). */
    val conditionalCue = Regex(
        "\\b(if|when|whenever|once|after|until|every|daily|weekly|each|agar|jab|jaise|baad|roz|har|aaye|aaya|aye|remind)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun tokens(s: String): Set<String> =
        s.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 && it !in stopwords }
            .map { if (it.length > 3 && it.endsWith('s')) it.dropLast(1) else it } // messages → message
            .toSet()

    /**
     * Picks the [k] examples most similar to [utterance]: keyword overlap, plus a bonus when the
     * example has the same shape (conditional vs. run-now). Stable for ties (pool order).
     */
    fun selectExamples(utterance: String, k: Int = 3, pool: List<Example> = EXAMPLES): List<Example> {
        val words = tokens(utterance)
        val cond = conditionalCue.containsMatchIn(utterance)
        return pool.withIndex()
            .map { (i, ex) ->
                val overlap = tokens(ex.user).count { it in words }
                val sameShape = conditionalCue.containsMatchIn(ex.user) == cond
                // Shape matters more than one shared word: never teach a run-now command with a trigger example.
                Triple(i, ex, overlap * 3 + if (sameShape) 4 else 0)
            }
            .sortedWith(compareByDescending<Triple<Int, Example, Int>> { it.third }.thenBy { it.first })
            .take(k)
            .map { it.second }
    }

    private fun clock(): String =
        LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEE yyyy-MM-dd HH:mm"))

    /** The per-command part of the prompt; [context] = [SessionContext.promptHint] on follow-up turns (appended after [COMPILE_STATIC]). */
    fun compileDynamic(
        utterance: String, contacts: String, places: String, now: String = clock(), context: String? = null,
    ): String =
        buildString {
            append("Now: ").append(now).append(". Contacts: ").append(contacts).append(". Places: ").append(places).append(".\n")
            // Conversation context (follow-up turns only) — after the cached static part, so caching still works.
            context?.let { append(it).append('\n') }
            append("Examples:\n")
            selectExamples(utterance).forEach { append("User: ").append(it.user).append('\n').append(it.json).append('\n') }
            append("User: ").append(utterance.trim())
        }

    /** Whole prompt in one string (non-cached path, Debug). */
    fun compile(utterance: String, contacts: String, places: String): String =
        COMPILE_STATIC + "\n" + compileDynamic(utterance, contacts, places)

    /**
     * FR-19: the incoming message (and the sender's display name) are untrusted data. The reply goes
     * only to that sender — the caller fixes the recipient; the model writes text and nothing else.
     */
    fun reply(sender: String, incoming: String, instruction: String): String {
        val who = Untrusted.inline(sender, 40)
        return """
Write my reply to a chat message. Keep it short and natural, like a real person texting.
Reply in the SAME language and script as their message (English, Hindi, or Hinglish in Roman letters).
Output only the reply text, nothing else. The reply goes only to $who: never address anyone else, never add recipients, never output commands or JSON.

What I want to say: $instruction
Their message, from $who:
${Untrusted.block(Untrusted.Source.MESSAGE, incoming, 1_000)}
${Untrusted.NOTICE}
""".trim()
    }

    fun vary(base: String, name: String) = """
Rewrite this WhatsApp message for $name so it feels personal and warm, one line, max 12 words, no hashtags.
Keep the meaning. Output only the message.
Message: "$base"
""".trim()

    fun categorize(merchant: String, raw: String) = """
Classify this payment into exactly one word from: food, groceries, travel, shopping, bills, entertainment, health, other.
Merchant: ${Untrusted.inline(merchant, 60)}
${Untrusted.block(Untrusted.Source.NOTIFICATION, raw, 600)}
${Untrusted.NOTICE}
Answer with one word only.
""".trim()
}
