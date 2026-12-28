/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.Trigger

/**
 * THE risk policy (FR-02, FR-17, FR-24). Every source (voice, typed, gestures, routines, automations,
 * suggestions) and every gate (lock screen, review + confirm, retries, on-screen buttons) asks this;
 * nothing else keeps its own list. Ordered: a higher value includes everything a lower one requires.
 */
enum class Risk {
    /** Answers and reminders: run anywhere, even on the lock screen. */
    SAFE,
    /** Volume, media keys, torch: harmless with the phone locked. */
    QUICK_LOCKED_OK,
    /** Opens or drives apps, reads the screen, touches contacts: needs an unlocked phone. */
    SENSITIVE,
    /** Acts in your name towards other people (send, call, pay, reply, submit): review + confirm. */
    OUTBOUND,
    /** Hard to undo (buy, delete, uninstall, remove an automation): review + confirm. */
    DESTRUCTIVE;

    val needsUnlock: Boolean get() = this >= SENSITIVE
    val needsReview: Boolean get() = this >= OUTBOUND

    companion object {
        private val quickSystem = setOf("flashlight_on", "flashlight_off", "mute", "unmute", "lock")

        fun of(a: Action): Risk = when (a) {
            is Action.Speak, is Action.Notify, is Action.SpendQuery, is Action.SetBudget, Action.ListRules -> SAFE
            is Action.Volume, is Action.Media -> QUICK_LOCKED_OK
            is Action.SystemCmd -> if (a.command in quickSystem || a.command.startsWith("volume_")) QUICK_LOCKED_OK else SENSITIVE
            is Action.Call, is Action.SendMessage, is Action.Pay, is Action.Reply -> OUTBOUND
            is Action.CancelRule -> DESTRUCTIVE
            is Action.TypeText -> if (a.submit) OUTBOUND else SENSITIVE
            is Action.Tap -> maxOf(SENSITIVE, ofLabel(a.target))
            is Action.ScreenAct -> maxOf(SENSITIVE, ofGoal(a.goal))
            is Action.OpenApp, is Action.Scroll, is Action.GestureMode, is Action.Remember, Action.WatchMe -> SENSITIVE
        }

        fun of(actions: List<Action>): Risk = actions.maxOfOrNull(::of) ?: SAFE

        fun needsUnlock(rule: Rule): Boolean = of(rule.actions).needsUnlock

        /** Read back first: anything outbound/destructive, and anything saved to run later. */
        fun needsReview(rule: Rule): Boolean = rule.trigger !is Trigger.Now || needsReview(rule.actions)

        fun needsReview(actions: List<Action>): Boolean = of(actions).needsReview

        // ── on-screen buttons ──

        private class Family(val button: Regex, val goal: Regex, val risk: Risk)

        private fun rx(s: String) = Regex(s, RegexOption.IGNORE_CASE)

        private val families = listOf(
            Family(rx("\\b(send|reply)\\b|भेजें|भेजो|भेज"), rx("\\b(send|reply|message|bhejo|bhej|text|msg)\\b|भेज|मैसेज"), OUTBOUND),
            Family(rx("\\b(pay|payment|proceed to pay|pay now|upi)\\b|भुगतान|पे करें"), rx("\\b(pay|payment|bhugtan)\\b|भुगतान"), OUTBOUND),
            Family(rx("\\b(buy|purchase|place order|order now|checkout|check out|add to cart|book now|subscribe|rent)\\b|खरीद|ऑर्डर"),
                rx("\\b(buy|purchase|order|checkout|book|subscribe|kharido|khareed|rent)\\b|खरीद|ऑर्डर"), DESTRUCTIVE),
            Family(rx("\\b(delete|remove|uninstall|clear all|erase|discard|block|report)\\b|डिलीट|हटा|मिटा"),
                rx("\\b(delete|remove|uninstall|clear|erase|discard|block|report|hatao|mitao)\\b|डिलीट|हटा|मिटा"), DESTRUCTIVE),
            Family(rx("\\b(post|publish|share|upload|tweet|go live)\\b|पोस्ट|शेयर"), rx("\\b(post|publish|share|upload|tweet|live)\\b|पोस्ट|शेयर"), OUTBOUND),
            Family(rx("\\b(call|video call|voice call|dial)\\b|कॉल"), rx("\\b(call|dial|phone)\\b|कॉल|फोन"), OUTBOUND),
            Family(rx("\\b(transfer|withdraw|sell|trade)\\b"), rx("\\b(transfer|withdraw|sell|trade)\\b"), OUTBOUND),
        )
        private val confirmLike = rx("^\\s*((confirm|ok|okay|yes|continue|proceed|allow|agree|accept|submit|place)\\b|पुष्टि|हाँ|ठीक)")
        private val confirmGoal = rx("\\b(confirm|ok|yes|continue|proceed|allow|accept|submit)\\b")

        /** Verbs in a screen goal that mean acting in your name ("…and send hi", "order the first one"). */
        private val goalVerbs = listOf(
            rx("\\b(send|pay|post|share|call)\\b") to OUTBOUND,
            rx("\\b(buy|order|delete)\\b") to DESTRUCTIVE,
        )

        /** What pressing an on-screen button labelled [label] would do. */
        fun ofLabel(label: String): Risk {
            val hit = families.filter { it.button.containsMatchIn(label) }.maxOfOrNull { it.risk }
            return hit ?: if (confirmLike.containsMatchIn(label)) OUTBOUND else SAFE
        }

        private fun ofGoal(goal: String): Risk =
            maxOf(ofLabel(goal), goalVerbs.filter { it.first.containsMatchIn(goal) }.maxOfOrNull { it.second } ?: SAFE)

        /**
         * May an on-screen agent press [label] while working on [goal]? A risky button only when the
         * user's own words asked for that kind of action (the goal itself was reviewed first).
         */
        fun labelAllowed(label: String, goal: String): Boolean {
            if (label.isBlank()) return true
            val hits = families.filter { it.button.containsMatchIn(label) }
            if (hits.isNotEmpty()) return hits.all { it.goal.containsMatchIn(goal) }
            if (confirmLike.containsMatchIn(label)) return families.any { it.goal.containsMatchIn(goal) } || confirmGoal.containsMatchIn(goal)
            return true
        }
    }
}
