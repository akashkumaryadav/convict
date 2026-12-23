/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.agent

import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.os.Safety
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.Trigger
import com.skynet.jarvis.rules.actsOnYourBehalf

/** Human labels for the task card, and which commands deserve one. Pure (unit-tested). */
object TaskLabels {
    /** Instant system commands: a card would only flash. */
    private val instantSystem = setOf(
        "back", "home", "recents", "screenshot", "lock", "flashlight_on", "flashlight_off", "mute", "unmute",
    )

    /** One step row: "Open YouTube", "Search “MKBHD” in YouTube", "Message Mom". */
    fun step(a: Action): String = when (a) {
        is Action.OpenApp -> if (a.query.isNullOrBlank()) "Open ${a.name.cap()}" else "Search “${a.query}” in ${a.name.cap()}"
        is Action.Call -> "Call ${a.contact.cap()}"
        // The message text stays off the card (it can sit above the lock screen / in a screenshot).
        is Action.SendMessage -> "Message ${a.to.joinToString { it.cap() }}"
        is Action.Reply -> "Reply to the message"
        is Action.Pay -> "Pay ${a.amount?.let { "₹${it.toInt()} " } ?: ""}to ${a.payee.cap()}"
        is Action.ScreenAct -> a.goal.cap()
        is Action.Tap -> "Tap “${a.target}”"
        else -> Describe.action(a).cap()
    }

    /** ScreenAgent plan step. */
    fun cmd(c: Cmd): String = when (c) {
        is Cmd.Open -> "Open ${c.app.cap()}"
        is Cmd.Search -> "Search “${c.query}”" + (c.app?.let { " in ${it.cap()}" } ?: "")
        is Cmd.Play -> "Play “${c.query}”" + (c.app?.let { " on ${it.cap()}" } ?: "")
        is Cmd.Tap -> "Tap “${c.target}”"
        is Cmd.Type -> "Type ${if (c.text.length <= 18) "“${c.text}”" else "“${c.text.take(14)}…”"}" + if (c.submit) " and submit" else ""
        is Cmd.Scroll -> "Scroll ${c.direction}"
        is Cmd.System -> Describe.action(Action.SystemCmd(c.command)).cap()
        is Cmd.Media -> Describe.action(Action.Media(c.command)).cap()
    }

    /** Buttons for the "your turn" question, from what will happen: Send / Call / Pay / Save / Delete… */
    fun confirmLabel(r: Rule): String {
        if (r.trigger !is Trigger.Now) return "Save"
        val a = r.actions
        return when {
            a.any { it is Action.SendMessage || it is Action.Reply } -> "Send"
            a.any { it is Action.Pay } -> "Pay"
            a.any { it is Action.Call } -> "Call"
            a.any { it is Action.CancelRule } -> "Delete"
            a.any { it is Action.TypeText && it.submit } -> "Submit"
            else -> a.filterIsInstance<Action.Tap>().firstOrNull { Safety.isRisky(it.target) }?.target?.cap()?.take(14)
                ?: a.filterIsInstance<Action.ScreenAct>().firstNotNullOfOrNull { goalVerb(it.goal) }
                ?: "Go ahead"
        }
    }

    private val goalVerbs = listOf(
        "send|reply|message|bhejo" to "Send", "pay" to "Pay", "call|dial" to "Call", "buy|order|checkout" to "Buy",
        "delete|remove" to "Delete", "post|share|upload" to "Post",
    ).map { (rx, label) -> Regex("\\b($rx)\\b", RegexOption.IGNORE_CASE) to label }

    /** "open WhatsApp and send hi to mom" → "Send". */
    private fun goalVerb(goal: String): String? = goalVerbs.firstOrNull { it.first.containsMatchIn(goal) }?.second

    /**
     * Card (and ongoing notification) only for commands worth watching: chains, anything that touches
     * another app or takes a moment, screen tasks and confirmations. Never for volume / torch / scroll.
     */
    fun showsCard(r: Rule, needsConfirmation: Boolean): Boolean {
        if (needsConfirmation) return true
        if (r.trigger !is Trigger.Now) return false
        if (r.actions.size > 1) return true
        return r.actions.any { a ->
            when (a) {
                is Action.OpenApp, is Action.Tap, is Action.TypeText, is Action.ScreenAct,
                is Action.Call, is Action.SendMessage, is Action.Pay, is Action.Reply -> true
                is Action.SystemCmd -> a.command !in instantSystem && !a.command.startsWith("volume")
                else -> false
            }
        }
    }

    private fun String.cap() = trim().replaceFirstChar { it.uppercase() }
}

/** What may run from the lock screen without unlocking. Pure (unit-tested). */
object LockPolicy {
    /** Torch, volume, media keys, mute: harmless with the phone locked. */
    private val quickSystem = setOf("flashlight_on", "flashlight_off", "mute", "unmute", "lock")

    /**
     * True if [r] must wait for an unlock: anything outbound (call / message / reply / pay), opening
     * an app, reading or controlling the screen, changing automations that act later, or contacts.
     * Quick answers and device toggles (time, volume, media, torch, reminders, spending, list of
     * automations) run straight from the lock screen.
     */
    fun needsUnlock(r: Rule): Boolean {
        if (r.trigger !is Trigger.Now) {
            // A reminder (notify / speak later) is fine; an automation that acts in your name is not.
            return !r.actions.all { it is Action.Notify || it is Action.Speak }
        }
        return r.actions.any(::sensitive)
    }

    fun sensitive(a: Action): Boolean = when (a) {
        is Action.Volume, is Action.Media, is Action.Speak, is Action.Notify,
        is Action.SpendQuery, is Action.SetBudget, Action.ListRules -> false
        is Action.SystemCmd -> !(a.command in quickSystem || a.command.startsWith("volume_"))
        else -> true // OpenApp, Tap, TypeText, Scroll, ScreenAct, Call, SendMessage, Pay, Reply, Remember, CancelRule, GestureMode
    } || a.actsOnYourBehalf()
}
