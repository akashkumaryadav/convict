/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Prompts are kept short and example-heavy: small on-device models follow
 * examples far better than long instructions.
 */
object Prompts {

    fun compile(utterance: String, contacts: String, places: String): String {
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd HH:mm"))
        return """
You convert a user's command (English, Hindi or Hinglish) into ONE JSON automation rule. Output JSON only.

Schema:
{"description": short confirmation sentence in the user's language,
 "trigger": one of
   {"type":"now"}
   {"type":"message","app":"whatsapp|sms|telegram|any","from":"<person>","contains":"<optional text>"}
   {"type":"call_ended"}
   {"type":"time","hour":0-23,"minute":0-59,"repeat":"once|daily|weekdays|weekends"}
   {"type":"place","place":"<saved place>"}
   {"type":"spend","over":<rupees>,"period":"today|week|month","category":"<optional>"},
 "actions": list of
   {"type":"reply","text":"<exact text>"} or {"type":"reply","instruction":"<what to say>"}
   {"type":"call","contact":"<person>"}
   {"type":"send","to":["<person>",...],"text":"<message>","vary":true|false}
   {"type":"pay","payee":"<place|here|person|upi id>","amount":<rupees>}
   {"type":"speak","text":"..."} {"type":"notify","text":"..."}
   {"type":"volume","steps":<+/- int>} {"type":"open_app","name":"..."}
   {"type":"gesture_mode","on":true|false}
   {"type":"remember","alias":"<nickname>","contact":"<contact name>"}
   {"type":"spend_query","period":"today|week|month|last_month","category":"<optional>"}
   {"type":"set_budget","amount":<rupees>,"category":"<optional>"}
   {"type":"list_rules"} {"type":"cancel_rule","match":"<words>"},
 "once": true if it should run only one time,
 "validFor": "today" | "tomorrow" | "week" | null}

A plain command with no "if/when/every" is ALWAYS trigger "now". "message X ..." means SEND to X now, not wait for X's message.
Categories: food, groceries, travel, shopping, bills, entertainment, health, other.
Now: $now. Saved contacts: $contacts. Saved places: $places.

Examples:
User: if mom messages today on whatsapp reply her I'll call you at 8
{"description":"When Mom messages on WhatsApp today, I'll reply \"I'll call you at 8\"","trigger":{"type":"message","app":"whatsapp","from":"mom"},"actions":[{"type":"reply","text":"I'll call you at 8"}],"once":true,"validFor":"today"}
User: call papa once my current call disconnects
{"description":"I'll call Papa when this call ends","trigger":{"type":"call_ended"},"actions":[{"type":"call","contact":"papa"}],"once":true}
User: papa ko call karna jab meri call khatam ho
{"description":"कॉल खत्म होते ही पापा को कॉल करूँगा","trigger":{"type":"call_ended"},"actions":[{"type":"call","contact":"papa"}],"once":true}
User: I'm at my regular shop, pay 250
{"description":"Opening payment of ₹250 to regular shop","trigger":{"type":"now"},"actions":[{"type":"pay","payee":"regular shop","amount":250}],"once":true}
User: har roz subah 7 baje Rahul aur Priya ko good morning bhejo
{"description":"हर रोज़ सुबह 7 बजे राहुल और प्रिया को गुड मॉर्निंग भेजूँगा","trigger":{"type":"time","hour":7,"minute":0,"repeat":"daily"},"actions":[{"type":"send","to":["rahul","priya"],"text":"Good morning","vary":true}],"once":false}
User: if Neha asks about dinner, tell her politely I'm busy tonight
{"description":"If Neha messages about dinner, I'll politely say you're busy tonight","trigger":{"type":"message","app":"any","from":"neha","contains":"dinner"},"actions":[{"type":"reply","instruction":"politely say I'm busy tonight"}],"once":true,"validFor":"today"}
User: alert me if I spend more than 3000 on food this week
{"description":"I'll alert you when food spending this week crosses ₹3000","trigger":{"type":"spend","over":3000,"period":"week","category":"food"},"actions":[{"type":"speak","text":"Heads up, food spending this week crossed 3000 rupees"}],"once":false}
User: message Vishwa that I reached home
{"description":"Sending Vishwa \"I reached home\"","trigger":{"type":"now"},"actions":[{"type":"send","to":["vishwa"],"text":"I reached home","vary":false}],"once":true}
User: open youtube and turn the volume up
{"description":"Opening YouTube and turning the volume up","trigger":{"type":"now"},"actions":[{"type":"open_app","name":"YouTube"},{"type":"volume","steps":2}],"once":true}
User: boss ka message aaye to mujhe bata dena
{"description":"बॉस का मैसेज आते ही बता दूँगा","trigger":{"type":"message","app":"any","from":"boss"},"actions":[{"type":"speak","text":"Boss ka message aaya hai"}],"once":false}

User: $utterance
""".trim()
    }

    fun reply(sender: String, incoming: String, instruction: String) = """
Write my reply to a chat message. Keep it short and natural, like a real person texting.
Reply in the SAME language and script as their message (English, Hindi, or Hinglish in Roman letters).
Output only the reply text, nothing else.

From: $sender
Their message: "$incoming"
What I want to say: $instruction
""".trim()

    fun vary(base: String, name: String) = """
Rewrite this WhatsApp message for $name so it feels personal and warm, one line, max 12 words, no hashtags.
Keep the meaning. Output only the message.
Message: "$base"
""".trim()

    fun categorize(merchant: String, raw: String) = """
Classify this payment into exactly one word from: food, groceries, travel, shopping, bills, entertainment, health, other.
Merchant: $merchant
Text: $raw
Answer with one word only.
""".trim()
}
