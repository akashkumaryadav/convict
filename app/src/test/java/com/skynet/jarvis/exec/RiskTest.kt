/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Risk is the single policy: lock screen, review/confirm, retries and on-screen buttons all ask it. */
class RiskTest {
    private fun now(vararg a: Action) = Rule(trigger = Trigger.Now, actions = a.toList())

    @Test fun table() {
        val expected = mapOf(
            Action.Speak("hi") to Risk.SAFE,
            Action.Notify("gym") to Risk.SAFE,
            Action.SpendQuery("today") to Risk.SAFE,
            Action.SetBudget(100.0) to Risk.SAFE,
            Action.ListRules to Risk.SAFE,
            Action.Volume(1) to Risk.QUICK_LOCKED_OK,
            Action.Media("pause") to Risk.QUICK_LOCKED_OK,
            Action.SystemCmd("flashlight_on") to Risk.QUICK_LOCKED_OK,
            Action.SystemCmd("volume_pct_30") to Risk.QUICK_LOCKED_OK,
            Action.SystemCmd("settings") to Risk.SENSITIVE,
            Action.SystemCmd("back") to Risk.SENSITIVE,
            Action.OpenApp("youtube") to Risk.SENSITIVE,
            Action.Scroll("down") to Risk.SENSITIVE,
            Action.Tap("first video") to Risk.SENSITIVE,
            Action.TypeText("hi") to Risk.SENSITIVE,
            Action.ScreenAct("read my messages") to Risk.SENSITIVE,
            Action.Remember("papa", "Rajesh") to Risk.SENSITIVE,
            Action.GestureMode(true) to Risk.SENSITIVE,
            Action.Call("papa") to Risk.OUTBOUND,
            Action.SendMessage(listOf("mom"), "hi") to Risk.OUTBOUND,
            Action.Pay("shop", 1.0) to Risk.OUTBOUND,
            Action.Reply("ok") to Risk.OUTBOUND,
            Action.TypeText("hello", submit = true) to Risk.OUTBOUND,
            Action.Tap("Send") to Risk.OUTBOUND,
            Action.ScreenAct("open whatsapp and send hi to mom") to Risk.OUTBOUND,
            Action.CancelRule("gym") to Risk.DESTRUCTIVE,
            Action.Tap("Buy now") to Risk.DESTRUCTIVE,
            Action.Tap("Uninstall") to Risk.DESTRUCTIVE,
            Action.Tap("Delete") to Risk.DESTRUCTIVE,
            Action.Tap("Remove") to Risk.DESTRUCTIVE,
            Action.ScreenAct("buy the first headphones on amazon") to Risk.DESTRUCTIVE,
            Action.ScreenAct("delete the last photo") to Risk.DESTRUCTIVE,
        )
        expected.forEach { (a, r) -> assertEquals(a.toString(), r, Risk.of(a)) }
    }

    @Test fun labels() {
        assertEquals(Risk.OUTBOUND, Risk.ofLabel("Send"))
        assertEquals(Risk.OUTBOUND, Risk.ofLabel("Pay ₹250"))
        assertEquals(Risk.OUTBOUND, Risk.ofLabel("Confirm"))
        assertEquals(Risk.DESTRUCTIVE, Risk.ofLabel("Place order"))
        assertEquals(Risk.DESTRUCTIVE, Risk.ofLabel("Purchase"))
        assertEquals(Risk.SAFE, Risk.ofLabel("Subscriptions"))
        assertEquals(Risk.SAFE, Risk.ofLabel("यूट्यूब पे गाना")) // "पे" means "on" here
    }

    @Test fun reviewBeforeAnythingOutboundOrDestructiveFromEverySource() {
        assertFalse(Risk.needsReview(now(Action.OpenApp("YouTube"), Action.SystemCmd("dnd_on"))))
        assertFalse(Risk.needsReview(now(Action.Volume(2))))
        assertTrue(Risk.needsReview(now(Action.Call("papa"))))           // a single call too (FR-17)
        assertTrue(Risk.needsReview(now(Action.Pay("shop", 10.0))))
        assertTrue(Risk.needsReview(now(Action.OpenApp("YouTube"), Action.Call("mom"))))
        assertTrue(Risk.needsReview(now(Action.SendMessage(listOf("mom"), "home"))))
        assertTrue(Risk.needsReview(now(Action.Tap("Buy now"))))
        // Anything that runs later is read back before it is saved.
        assertTrue(Risk.needsReview(Rule(trigger = Trigger.Time(7), actions = listOf(Action.Notify("gym")))))
        assertTrue(Risk.needsReview(listOf(Action.Reply("ok"))))
        assertFalse(Risk.needsReview(listOf(Action.Media("play"))))
    }

    @Test fun lockScreen() {
        // Quick: run from the lock screen.
        listOf(
            now(Action.Volume(1)), now(Action.Media("play_pause")), now(Action.SystemCmd("flashlight_on")),
            now(Action.SystemCmd("volume_pct_30")), now(Action.SpendQuery("today")), now(Action.Speak("It's 7 pm")),
            now(Action.ListRules), now(Action.SystemCmd("flashlight_off"), Action.Media("pause")),
            Rule(trigger = Trigger.Time(7), actions = listOf(Action.Notify("gym"))), // a reminder
        ).forEach { assertFalse(it.toString(), Risk.needsUnlock(it)) }
        // Sensitive: ask for an unlock first.
        listOf(
            now(Action.Call("papa")), now(Action.SendMessage(listOf("mom"), "hi")), now(Action.Pay("shop", 1.0)),
            now(Action.Reply("ok")), now(Action.OpenApp("whatsapp")), now(Action.ScreenAct("read my messages")),
            now(Action.Tap("first video")), now(Action.TypeText("hi")), now(Action.Scroll("down")),
            now(Action.SystemCmd("back")), now(Action.SystemCmd("settings")), now(Action.SystemCmd("screenshot")),
            now(Action.Remember("papa", "Rajesh")), now(Action.CancelRule("gym")),
            now(Action.Volume(1), Action.Call("papa")), // one sensitive step is enough
            Rule(trigger = Trigger.Time(7), actions = listOf(Action.SendMessage(listOf("mom"), "good morning"))),
        ).forEach { assertTrue(it.toString(), Risk.needsUnlock(it)) }
    }

    @Test fun onScreenButtonsNeedTheGoalToAskForThem() {
        assertFalse(Risk.labelAllowed("Send", "in WhatsApp open the chat with mom"))
        assertTrue(Risk.labelAllowed("Send", "send hi to mom on whatsapp"))
        assertFalse(Risk.labelAllowed("Buy now", "search headphones on amazon and open the first result"))
        assertTrue(Risk.labelAllowed("Buy now", "buy the first headphones on amazon"))
        assertFalse(Risk.labelAllowed("Confirm", "play lofi on youtube"))
        assertTrue(Risk.labelAllowed("Subscriptions", "anything"))
    }
}
