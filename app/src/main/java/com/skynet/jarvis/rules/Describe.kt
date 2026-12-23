/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

/** Human-readable fallback description when the LLM didn't provide one (or for fast-path rules). */
object Describe {
    fun rule(r: Rule): String = r.description.ifBlank {
        val actions = r.actions.joinToString(", then ") { action(it) }
        when (val t = r.trigger) {
            Trigger.Now -> actions.replaceFirstChar { it.uppercase() }
            else -> "${trigger(t)}, $actions" + if (r.validFor != null) " (${r.validFor} only)" else ""
        }
    }

    fun trigger(t: Trigger): String = when (t) {
        Trigger.Now -> "Now"
        is Trigger.Message -> buildString {
            append("When ")
            append(t.from ?: "anyone")
            append(" messages on ${t.app}")
            if (t.contains != null) append(" about \"${t.contains}\"")
        }
        Trigger.CallEnded -> "When my current call ends"
        is Trigger.Time -> {
            val time = "%02d:%02d".format(t.hour, t.minute)
            when (t.repeat) {
                "daily" -> "Every day at $time"
                "weekdays" -> "Every weekday at $time"
                "weekends" -> "Every weekend at $time"
                else -> "At $time"
            }
        }
        is Trigger.PlaceEnter -> "When I reach ${t.place}"
        is Trigger.Spend -> "When ${t.category ?: "total"} spending this ${t.period} crosses ₹${t.over.toInt()}"
    }

    fun action(a: Action): String = when (a) {
        is Action.Reply -> if (a.text != null) "reply \"${a.text}\"" else "reply (${a.instruction})"
        is Action.Call -> "call ${a.contact}"
        is Action.SendMessage -> "send \"${a.text}\" to ${a.to.joinToString()}" + if (a.vary) " (personalised)" else ""
        is Action.Pay -> "pay ${a.amount?.let { "₹${it.toInt()} " } ?: ""}to ${a.payee}"
        is Action.Speak -> "say \"${a.text}\""
        is Action.Notify -> "notify me: ${a.text}"
        is Action.Volume -> if (a.steps > 0) "volume up" else "volume down"
        is Action.OpenApp -> "open ${a.name}"
        is Action.GestureMode -> "gesture mode ${if (a.on) "on" else "off"}"
        is Action.Remember -> "remember ${a.alias} is ${a.contact}"
        is Action.SpendQuery -> "tell me ${a.category ?: "total"} spending (${a.period})"
        is Action.SetBudget -> "set ${a.category ?: "monthly"} budget to ₹${a.amount.toInt()}"
        Action.ListRules -> "list my automations"
        is Action.CancelRule -> "cancel automation \"${a.match}\""
    }
}
