package com.skynet.jarvis.brain

import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule

/**
 * Instant, LLM-free handling of common one-shot commands (English + Roman Hinglish).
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
    private val gestureOn = Regex("\\bgesture(s)?\\b.*\\b(on|start|enable|chalu|shuru)\\b", ic)
    private val gestureOff = Regex("\\bgesture(s)?\\b.*\\b(off|stop|disable|band)\\b", ic)
    private val callNow = Regex("^(?:call|phone|dial)\\s+(.+?)(?:\\s+(?:now|abhi))?$", ic)
    private val callHinglish = Regex("^(.+?)\\s+ko\\s+(?:call|phone)\\s*(?:karo|kar do|kardo|kr do|krdo|lagao|laga do|lagado)?$", ic)
    private val payAmountFirst = Regex("(?:pay|send|de do|dedo|bhejo)\\s*(?:rs\\.?|₹|inr)?\\s*(\\d+(?:\\.\\d{1,2})?)", ic)
    private val amountThenPay = Regex("(?:rs\\.?|₹)?\\s*(\\d+(?:\\.\\d{1,2})?)\\s*(?:rs|rupees|rupaye|rupay)?\\s*(?:pay|de do|dedo|bhejo)", ic)
    private val payTo = Regex("\\b(?:to|at|ko)\\s+([a-z0-9@. _-]{2,40}?)(?:\\s+(?:pay|ko|now|abhi))?\\s*$", ic)
    private val here = Regex("\\b(here|yahan|yaha|shop|dukaan|dukan|store)\\b", ic)
    private val spendQuery = Regex("\\b(how much|kitna|kitne)\\b.*\\b(spen\\w*|kharch\\w*)\\b|\\b(spending|kharcha)\\b.*\\b(kitna|how much|summary)\\b", ic)
    private val remember = Regex("^(?:remember|yaad rakho|yaad rakhna)\\s+(?:that\\s+)?(.+?)\\s+(?:is|hai|means|matlab)\\s+(.+)$", ic)
    private val budget = Regex("\\bbudget\\b.*?(?:rs\\.?|₹)?\\s*(\\d{3,})", ic)
    private val listRules = Regex("\\b(list|show|what are|kaunse|kya)\\b.*\\b(rules|automations|reminders)\\b", ic)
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

    fun parse(input: String): Rule? {
        val text = input.trim().trimEnd('.', '!', '?')
        val now = { a: Action -> Rule(actions = listOf(a)) }

        // These are safe even with conditional-sounding words.
        if (gestureOn.containsMatchIn(text)) return now(Action.GestureMode(true))
        if (gestureOff.containsMatchIn(text)) return now(Action.GestureMode(false))
        if (listRules.containsMatchIn(text)) return now(Action.ListRules)
        if (spendQuery.containsMatchIn(text)) return now(Action.SpendQuery(period(text), category(text)))

        if (conditional.containsMatchIn(text)) return null

        if (volUp.containsMatchIn(text)) return now(Action.Volume(+2))
        if (volDown.containsMatchIn(text)) return now(Action.Volume(-2))

        remember.find(text)?.let { return now(Action.Remember(it.groupValues[1].trim(), it.groupValues[2].trim())) }
        cancelRule.find(text)?.let { return now(Action.CancelRule(it.groupValues[1].trim())) }
        budget.find(text)?.let { return now(Action.SetBudget(it.groupValues[1].toDouble(), category(text))) }

        callNow.find(text)?.let { return now(Action.Call(it.groupValues[1].trim())) }
        callHinglish.find(text)?.let { return now(Action.Call(it.groupValues[1].trim())) }

        val amount = (payAmountFirst.find(text) ?: amountThenPay.find(text))?.groupValues?.get(1)?.toDoubleOrNull()
        if (amount != null) {
            val payee = payTo.find(text)?.groupValues?.get(1)?.trim()
                ?.takeUnless { here.matches(it) }
                ?: if (here.containsMatchIn(text)) "here" else null
            if (payee != null) return now(Action.Pay(payee, amount))
        }
        return null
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
