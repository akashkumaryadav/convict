/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.agent

import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskLabelsTest {
    private fun now(vararg a: Action) = Rule(trigger = Trigger.Now, actions = a.toList())

    @Test fun stepLabels() {
        assertEquals("Open YouTube", TaskLabels.step(Action.OpenApp("YouTube")))
        assertEquals("Search “MKBHD” in Youtube", TaskLabels.step(Action.OpenApp("youtube", "MKBHD")))
        assertEquals("Call Papa", TaskLabels.step(Action.Call("papa")))
        // The message text never appears on the card.
        assertEquals("Message Mom, Didi", TaskLabels.step(Action.SendMessage(listOf("mom", "didi"), "secret plans")))
        assertEquals("Pay ₹200 to Chaiwala", TaskLabels.step(Action.Pay("chaiwala", 200.0)))
        assertEquals("Turn the torch on", TaskLabels.step(Action.SystemCmd("flashlight_on")))
        assertEquals("Volume up", TaskLabels.step(Action.Volume(1)))
        assertEquals("Tap “Subscriptions”", TaskLabels.step(Action.Tap("Subscriptions")))
    }

    @Test fun screenPlanLabels() {
        assertEquals("Open Youtube", TaskLabels.cmd(Cmd.Open("youtube")))
        assertEquals("Search “lofi” in Youtube", TaskLabels.cmd(Cmd.Search("lofi", "youtube")))
        assertEquals("Play “first video”", TaskLabels.cmd(Cmd.Play("first video")))
        assertEquals("Type “a very long me…” and submit", TaskLabels.cmd(Cmd.Type("a very long message indeed", true)))
        assertEquals("Go back", TaskLabels.cmd(Cmd.System("back")))
    }

    @Test fun confirmButtonsFollowTheAction() {
        assertEquals("Send", TaskLabels.confirmLabel(now(Action.SendMessage(listOf("mom"), "hi"))))
        assertEquals("Call", TaskLabels.confirmLabel(now(Action.OpenApp("youtube"), Action.Call("papa"))))
        assertEquals("Pay", TaskLabels.confirmLabel(now(Action.OpenApp("x"), Action.Pay("shop", 10.0))))
        assertEquals("Save", TaskLabels.confirmLabel(Rule(trigger = Trigger.Time(7), actions = listOf(Action.Notify("gym")))))
        assertEquals("Delete", TaskLabels.confirmLabel(now(Action.CancelRule("gym"))))
        assertEquals("Submit", TaskLabels.confirmLabel(now(Action.TypeText("hello", submit = true))))
        assertEquals("Send", TaskLabels.confirmLabel(now(Action.Tap("send"))))
        assertEquals("Post", TaskLabels.confirmLabel(now(Action.ScreenAct("post the photo"))))
        assertEquals("Send", TaskLabels.confirmLabel(now(Action.ScreenAct("open clock and tap send"))))
        assertEquals("Go ahead", TaskLabels.confirmLabel(now(Action.ScreenAct("press confirm"))))
    }

    @Test fun cardOnlyForTasksWorthWatching() {
        assertFalse(TaskLabels.showsCard(now(Action.Volume(1)), false))
        assertFalse(TaskLabels.showsCard(now(Action.SystemCmd("flashlight_on")), false))
        assertFalse(TaskLabels.showsCard(now(Action.Scroll("down")), false))
        assertFalse(TaskLabels.showsCard(now(Action.Media("pause")), false))
        assertFalse(TaskLabels.showsCard(now(Action.SystemCmd("volume_pct_50")), false))
        assertFalse(TaskLabels.showsCard(now(Action.SpendQuery()), false))
        assertTrue(TaskLabels.showsCard(now(Action.OpenApp("youtube")), false))
        assertTrue(TaskLabels.showsCard(now(Action.ScreenAct("search lofi")), false))
        assertTrue(TaskLabels.showsCard(now(Action.SystemCmd("flashlight_on"), Action.Volume(1)), false)) // a chain
        assertTrue(TaskLabels.showsCard(now(Action.SystemCmd("settings")), false)) // opens another app
        assertTrue(TaskLabels.showsCard(now(Action.Volume(1)), needsConfirmation = true))
    }

    @Test fun sensitiveWhileLocked() {
        // Quick: run from the lock screen.
        listOf(
            now(Action.Volume(1)), now(Action.Media("play_pause")), now(Action.SystemCmd("flashlight_on")),
            now(Action.SystemCmd("volume_pct_30")), now(Action.SpendQuery("today")), now(Action.Speak("It's 7 pm")),
            now(Action.ListRules), now(Action.SystemCmd("flashlight_off"), Action.Media("pause")),
            Rule(trigger = Trigger.Time(7), actions = listOf(Action.Notify("gym"))), // a reminder
        ).forEach { assertFalse(it.toString(), LockPolicy.needsUnlock(it)) }
        // Sensitive: ask for an unlock first.
        listOf(
            now(Action.Call("papa")), now(Action.SendMessage(listOf("mom"), "hi")), now(Action.Pay("shop", 1.0)),
            now(Action.Reply("ok")), now(Action.OpenApp("whatsapp")), now(Action.ScreenAct("read my messages")),
            now(Action.Tap("first video")), now(Action.TypeText("hi")), now(Action.Scroll("down")),
            now(Action.SystemCmd("back")), now(Action.SystemCmd("settings")), now(Action.SystemCmd("screenshot")),
            now(Action.Remember("papa", "Rajesh")), now(Action.CancelRule("gym")),
            now(Action.Volume(1), Action.Call("papa")), // one sensitive step is enough
            Rule(trigger = Trigger.Time(7), actions = listOf(Action.SendMessage(listOf("mom"), "good morning"))),
        ).forEach { assertTrue(it.toString(), LockPolicy.needsUnlock(it)) }
    }
}
