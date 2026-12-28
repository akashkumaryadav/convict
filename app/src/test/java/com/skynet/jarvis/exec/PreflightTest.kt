/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.rules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreflightTest {
    private val probe = FakeProbe()
    private val preflight = Preflight(probe, com.skynet.jarvis.safety.ProtectedAppList.defaults())
    private fun step(a: Action) = Planner().plan(listOf(a)).single()
    private fun check(a: Action, inApp: String? = null) = preflight.check(step(a), inApp)

    @Test fun goWhenEverythingIsReady() = assertEquals(Gate.Go, check(Action.OpenApp("youtube")))

    @Test fun accessibilityOffBlocksScreenSteps() {
        probe.a11yOn = false
        assertEquals(Gate.Blocked(Handoff.Permission(Handoff.ACCESSIBILITY)), check(Action.Tap("Subscriptions")))
        assertEquals(Gate.Blocked(Handoff.Permission(Handoff.ACCESSIBILITY)), check(Action.SystemCmd("back")))
        // Opening an app works through an intent, volume through AudioManager.
        assertEquals(Gate.Go, check(Action.OpenApp("youtube")))
        assertEquals(Gate.Go, check(Action.Volume(1)))
    }

    @Test fun missingPermissionBlocks() {
        probe.denied += Handoff.CALL_PHONE
        assertEquals(Gate.Blocked(Handoff.Permission(Handoff.CALL_PHONE)), check(Action.Call("papa")))
    }

    @Test fun lockedAndSensitiveNeedsAnUnlock() {
        probe.locked = true
        assertEquals(Gate.NeedsUser(Handoff.Unlock), check(Action.OpenApp("youtube")))
        assertEquals(Gate.NeedsUser(Handoff.Unlock), check(Action.Pay("shop", 10.0)))
        assertEquals(Gate.Go, check(Action.Volume(1)))
        assertEquals(Gate.Go, check(Action.Speak("7 pm")))
    }

    @Test fun wrongAppInFrontReopensIt() {
        probe.fg = "com.whatsapp"
        assertEquals(Gate.Reopen("youtube"), check(Action.Tap("Subscriptions"), inApp = "youtube"))
        probe.fg = "com.google.android.youtube"
        assertEquals(Gate.Go, check(Action.Tap("Subscriptions"), inApp = "youtube"))
        assertEquals(Gate.Go, check(Action.Speak("hi"), inApp = "youtube")) // not a screen step
    }

    @Test fun twoComparableTargetsHandOffInsteadOfGuessing() {
        probe.candidates["Reply"] = listOf("Reply", "Reply")
        val g = check(Action.Tap("Reply"))
        assertEquals(Gate.NeedsUser(Handoff.AmbiguousTarget("Reply", listOf("Reply", "Reply"))), g)
        val screen = Planner(parseGoal = { listOf(Cmd.Tap("Reply")) }).plan(listOf(Action.ScreenAct("tap reply"))).single()
        assertTrue(preflight.check(screen, null) is Gate.NeedsUser)
        probe.candidates["Reply"] = listOf("Reply")
        assertEquals(Gate.Go, check(Action.Tap("Reply")))
    }

    @Test fun unreadableScreenIsUnsupported() {
        probe.text = null
        assertEquals(Gate.NeedsUser(Handoff.UnsupportedScreen), check(Action.TypeText("hi")))
    }

    @Test fun authenticationScreensAreTheUsersTurn() {
        probe.text = "Enter UPI PIN\n1 2 3"
        assertEquals(Gate.NeedsUser(Handoff.Auth), check(Action.Tap("1")))
        probe.text = "Verify it's you\nUse fingerprint"
        assertEquals(Gate.NeedsUser(Handoff.Auth), check(Action.TypeText("hello")))
    }

    @Test fun handoffReasonsAreReadable() {
        assertTrue(Handoff.Unlock.en.contains("Unlock"))
        assertTrue(Handoff.AmbiguousTarget("Reply", listOf("Reply to Mom", "Reply to Papa")).en.contains("Reply to Mom"))
        assertTrue(Handoff.Permission(Handoff.ACCESSIBILITY).en.contains("Accessibility"))
    }

    // ── FR-27: protected (banking / UPI) apps ──

    private val bhimHandoff = Handoff.ProtectedApp("BHIM")

    @Test fun noScreenStepInsideAProtectedAppInFront() {
        probe.fg = "in.org.npci.upiapp"
        assertEquals(Gate.NeedsUser(bhimHandoff), check(Action.Tap("Send money")))
        assertEquals(Gate.NeedsUser(bhimHandoff), check(Action.TypeText("100")))
        assertEquals(Gate.NeedsUser(bhimHandoff), check(Action.Scroll("down")))
        val agent = Planner(parseGoal = { null }).plan(listOf(Action.ScreenAct("find the scan button"))).single()
        assertEquals(Gate.NeedsUser(bhimHandoff), preflight.check(agent, null))
        // Skynet stepped aside there, so accessibility is off: still the banking reason, not "turn it on".
        probe.a11yOn = false
        assertEquals(Gate.NeedsUser(bhimHandoff), check(Action.SystemCmd("back")))
        // Things that don't touch the screen still work.
        assertEquals(Gate.Go, check(Action.Volume(1)))
        assertEquals(Gate.Go, check(Action.Speak("7 pm")))
    }

    @Test fun noScreenStepAimedAtAProtectedApp() {
        assertEquals(Gate.NeedsUser(bhimHandoff), check(Action.Tap("Scan"), inApp = "bhim"))
        assertEquals(Gate.Blocked(bhimHandoff), check(Action.OpenApp("bhim", query = "shop")))
        val search = Planner(parseGoal = { listOf(Cmd.Search("shop", app = "bhim")) }).plan(listOf(Action.ScreenAct("search shop in bhim"))).single()
        assertEquals(Gate.Blocked(bhimHandoff), preflight.check(search, null))
        // A routine preview says so too.
        assertEquals(Gate.Blocked(bhimHandoff), preflight.capabilities(step(Action.OpenApp("bhim", query = "shop"))))
    }

    @Test fun openingAProtectedAppIsFineSkynetStepsAsideForIt() {
        assertEquals(Gate.Go, check(Action.OpenApp("bhim")))
        assertEquals(Gate.Go, check(Action.Pay("shop@ybl", 10.0)))
    }

    @Test fun protectedAppHandoffIsReadable() {
        assertTrue(bhimHandoff.en.contains("BHIM"))
        assertTrue(bhimHandoff.hi.contains("BHIM"))
    }

    // ── FR-30: password / OTP / PIN fields ──

    @Test fun neverTypesIntoASecretField() {
        probe.secretTyping = true
        assertEquals(Gate.NeedsUser(Handoff.SecretField), check(Action.TypeText("123456")))
        val type = Planner(parseGoal = { listOf(Cmd.Type("123456")) }).plan(listOf(Action.ScreenAct("type the otp"))).single()
        assertEquals(Gate.NeedsUser(Handoff.SecretField), preflight.check(type, null))
        // A tap elsewhere is fine.
        assertEquals(Gate.Go, check(Action.Tap("Resend")))
    }

    @Test fun neverTapsIntoASecretField() {
        probe.secretTaps += "password"
        assertEquals(Gate.NeedsUser(Handoff.SecretField), check(Action.Tap("password")))
        assertTrue(Handoff.SecretField.en.contains("password", ignoreCase = true))
    }
}
