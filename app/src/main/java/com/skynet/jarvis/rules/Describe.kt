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
        is Trigger.Phrase -> "When I say " + t.phrases.joinToString(" or ") { "\"$it\"" }
    }

    fun action(a: Action): String = when (a) {
        is Action.Reply -> if (a.text != null) "reply \"${a.text}\"" else "reply (${a.instruction})"
        is Action.Call -> "call ${a.contact}"
        is Action.SendMessage -> "send \"${a.text}\" to ${a.to.joinToString()}" + if (a.vary) " (personalised)" else ""
        is Action.Pay -> "pay ${a.amount?.let { "₹${it.toInt()} " } ?: ""}to ${a.payee}"
        is Action.Speak -> "say \"${a.text}\""
        is Action.Notify -> "notify me: ${a.text}"
        is Action.Volume -> if (a.steps > 0) "volume up" else "volume down"
        is Action.OpenApp -> if (a.query.isNullOrBlank()) "open ${a.name}" else "search \"${a.query}\" in ${a.name}"
        is Action.Tap -> "tap \"${a.target}\""
        is Action.TypeText -> "type ${preview(a.text)}" + if (a.submit) " and submit" else ""
        is Action.Scroll -> "scroll ${a.direction}"
        is Action.Media -> when (a.command) {
            "play" -> "play media"; "pause" -> "pause media"; "next" -> "next track"
            "previous" -> "previous track"; "stop" -> "stop media"; else -> "play/pause media"
        }
        is Action.SystemCmd -> a.command.replace('_', ' ').let {
            val n = a.command.substringAfterLast('_')
            when {
                a.command == "volume_pct_100" -> "set the volume to max"
                a.command.startsWith("volume_pct_") -> "set the volume to $n%"
                a.command.startsWith("volume_level_") -> "set the volume to $n"
                else -> when (a.command) {
                "back", "home" -> "go $it"
                "screenshot" -> "take a screenshot"
                "lock" -> "lock the phone"
                "flashlight_on" -> "turn the torch on"
                "flashlight_off" -> "turn the torch off"
                "dnd_on" -> "turn on Do Not Disturb"
                "dnd_off" -> "turn off Do Not Disturb"
                "mute", "unmute", "split_screen" -> it
                else -> "open $it"
                }
            }
        }
        is Action.ScreenAct -> "on screen: ${a.goal}"
        is Action.GestureMode -> "gesture mode ${if (a.on) "on" else "off"}"
        Action.WatchMe -> "watch you and learn it"
        is Action.Remember -> "remember ${a.alias} is ${a.contact}"
        is Action.SpendQuery -> "tell me ${a.category ?: "total"} spending (${a.period})"
        is Action.SetBudget -> "set ${a.category ?: "monthly"} budget to ₹${a.amount.toInt()}"
        Action.ListRules -> "list my automations"
        is Action.CancelRule -> "cancel automation \"${a.match}\""
    }

    /** Typed text can be private (it goes into other apps): show only the start. */
    private fun preview(t: String) = if (t.length <= 24) "\"$t\"" else "\"${t.take(20)}…\""
}
