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

    // What may run on the lock screen is exec.Risk's call now: see RiskTest.lockScreen (same table).
}
