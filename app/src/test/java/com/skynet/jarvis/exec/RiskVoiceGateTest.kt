/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.Trigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FR-41: which requests need your voice, and what happens when Skynet isn't sure or doesn't know it. */
class RiskVoiceGateTest {
    private val call = Action.Call("papa")
    private val message = Action.SendMessage(listOf("papa"), "hi")
    private val pay = Action.Pay("shop", 10.0)
    private val delete = Action.CancelRule("Neha")
    private val open = Action.OpenApp("youtube")
    private val volume = Action.Volume(2)
    private val speak = Action.Speak("hi")
    private val remember = Action.Remember("mom", "+91 98")

    // ── the policy ──

    @Test fun offNeverAsks() {
        for (a in listOf(call, pay, delete, open, volume, speak)) {
            assertFalse(VoiceGate.required(VoiceIdMode.OFF, listOf(a), locked = false))
            assertFalse(VoiceGate.required(VoiceIdMode.OFF, listOf(a), locked = true))
        }
    }

    @Test fun sensitiveOnlyGatesActingInYourNameAndUnlocking() {
        val m = VoiceIdMode.SENSITIVE
        // Outbound / destructive (calls, messages, payments, deletes): always.
        for (a in listOf(call, message, pay, delete, Action.Reply("ok"), Action.TypeText("hi", submit = true), Action.Tap("Send")))
            assertTrue("$a", VoiceGate.required(m, listOf(a), locked = false))
        // Changing who "mom" is would redirect your next call: also yours only.
        assertTrue(VoiceGate.required(m, listOf(remember), locked = false))
        // Everyday things on an unlocked phone: never slowed down.
        for (a in listOf(open, volume, speak, Action.Scroll("down"), Action.SystemCmd("flashlight_on"), Action.TypeText("lofi")))
            assertFalse("$a", VoiceGate.required(m, listOf(a), locked = false))
        // Locked: anything that would need an unlock is gated (no unlock prompt for a stranger) …
        assertTrue(VoiceGate.required(m, listOf(open), locked = true))
        // … quick locked-OK things are not.
        assertFalse(VoiceGate.required(m, listOf(volume), locked = true))
        assertFalse(VoiceGate.required(m, listOf(speak), locked = true))
    }

    @Test fun sensitiveOnlyLooksAtEveryActionOfARoutine() {
        assertTrue(VoiceGate.required(VoiceIdMode.SENSITIVE, listOf(open, volume, message), locked = false))
        assertFalse(VoiceGate.required(VoiceIdMode.SENSITIVE, listOf(open, volume), locked = false))
    }

    @Test fun everythingGatesEverything() {
        for (a in listOf(call, open, volume, speak))
            assertTrue(VoiceGate.required(VoiceIdMode.EVERYTHING, listOf(a), locked = false))
    }

    @Test fun verdictsMapToDecisions() {
        assertEquals(VoiceGate.Decision.ALLOW, VoiceGate.decide(SpeakerVerdict.OWNER))
        assertEquals(VoiceGate.Decision.CONFIRM, VoiceGate.decide(SpeakerVerdict.UNSURE))
        assertEquals(VoiceGate.Decision.REFUSE, VoiceGate.decide(SpeakerVerdict.OTHER))
    }

    @Test fun noProofMeansTypedOrTouchedSoAllowed() = runBlocking {
        assertEquals(VoiceGate.Decision.ALLOW, VoiceGate.check(null, listOf(pay), locked = true))
    }

    @Test fun theCheckRunsOnlyWhenNeededAndAtMostOnce() = runBlocking {
        var runs = 0
        val proof = VoiceProof(VoiceIdMode.SENSITIVE) { runs++; SpeakerVerdict.OWNER }
        assertEquals(VoiceGate.Decision.ALLOW, VoiceGate.check(proof, listOf(open), locked = false))
        assertEquals("opening an app doesn't need the voice check", 0, runs)
        VoiceGate.check(proof, listOf(call), locked = false)
        VoiceGate.check(proof, listOf(pay), locked = false)
        assertEquals(1, runs)
    }

    // ── through the coordinator ──

    private val probe = FakeProbe()
    private val exec = FakeExecutor(probe)
    private val tracker = TaskTracker()
    private val c = Coordinator(
        executor = exec, probe = probe, tracker = tracker, clock = FakeClock(),
        scope = CoroutineScope(Dispatchers.Unconfined),
    ).also { it.unlockGate = FakeGate(probe) }
    private val refused = mutableListOf<String>()

    private fun proof(v: SpeakerVerdict, mode: VoiceIdMode = VoiceIdMode.SENSITIVE) = VoiceProof(mode, onRefused = { refused += it }) { v }
    private fun req(source: Source, a: Action, voice: VoiceProof?, approval: Approval = Approval.Voice({ "yes" })) =
        Request(source, Rule(actions = listOf(a)), approval = approval, voice = voice)
    private fun run(r: Request) = runBlocking { withTimeout(5_000) { c.run(r) } }

    @Test fun ownerGetsTheUsualReview() {
        var asked = 0
        val r = run(req(Source.VOICE, call, proof(SpeakerVerdict.OWNER), Approval.Voice({ asked++; "yes" })))
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertEquals(1, asked)
        assertEquals(listOf<Action>(call), exec.actions)
    }

    @Test fun otherIsRefusedPolitelyAndAudited() {
        val r = run(req(Source.VOICE, call, proof(SpeakerVerdict.OTHER), Approval.Voice({ error("must not even ask") })))
        assertEquals(ReceiptStatus.HANDOFF, r.status)
        assertEquals(Handoff.VoiceNotRecognised, r.handoff)
        assertTrue(r.reply, r.reply.contains("don't recognise your voice"))
        assertTrue(exec.ran.isEmpty())
        assertEquals(1, refused.size)
    }

    @Test fun otherOnALockedPhoneNeverGetsAnUnlockPrompt() {
        probe.locked = true
        val gate = FakeGate(probe).also { c.unlockGate = it }
        val r = run(req(Source.VOICE, open, proof(SpeakerVerdict.OTHER)))
        assertEquals(ReceiptStatus.HANDOFF, r.status)
        assertTrue(gate.asked.isEmpty())
    }

    @Test fun otherMayStillDoEverydayThingsInSensitiveOnly() {
        val r = run(req(Source.VOICE, volume, proof(SpeakerVerdict.OTHER)))
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertTrue(refused.isEmpty())
    }

    @Test fun otherIsRefusedEverythingInEverythingMode() {
        val r = run(req(Source.VOICE, volume, proof(SpeakerVerdict.OTHER, VoiceIdMode.EVERYTHING)))
        assertEquals(ReceiptStatus.HANDOFF, r.status)
        assertTrue(exec.ran.isEmpty())
    }

    @Test fun unsureAsksOnTheCardNotByVoice() = runBlocking {
        var heardAnswer = 0
        val r = async {
            c.run(req(Source.VOICE, call, proof(SpeakerVerdict.UNSURE), Approval.Voice({ heardAnswer++; "yes" }, graceMs = 5_000)))
        }
        while (tracker.current?.confirmation == null) yield()
        val q = tracker.current!!.confirmation!!.question
        assertTrue(q, q.contains("not sure"))
        // A spoken "yes" is not enough (it could be the same stranger): it waits for the card / 👍.
        repeat(20) { yield() }
        assertFalse(r.isCompleted)
        tracker.resolve(tracker.current!!.confirmation!!.id, true)
        assertEquals(ReceiptStatus.COMPLETED, r.await().status)
        assertEquals("the card confirmation is the review: no second question", listOf<Action>(call), exec.actions)
        assertTrue(heardAnswer <= 1)
    }

    @Test fun unsureDeclinedOnTheCardDoesNothing() = runBlocking {
        val r = async { c.run(req(Source.VOICE, pay, proof(SpeakerVerdict.UNSURE))) }
        while (tracker.current?.confirmation == null) yield()
        tracker.resolve(tracker.current!!.confirmation!!.id, false)
        assertEquals(ReceiptStatus.DECLINED, r.await().status)
        assertTrue(exec.ran.isEmpty())
    }

    @Test fun typedCommandsAreUnaffected() {
        // Typed / UI requests carry no voice proof: the phone's owner is holding the phone.
        val r = run(req(Source.TYPED, call, voice = null))
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertNull(r.handoff)
        assertTrue(refused.isEmpty())
    }

    @Test fun savingARoutineThatMessagesSomeoneIsGated() {
        val rule = Rule(trigger = Trigger.Now, actions = listOf(message))
        assertTrue(VoiceGate.required(VoiceIdMode.SENSITIVE, rule.actions, locked = false))
    }
}
