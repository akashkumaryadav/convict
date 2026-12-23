/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSessionTest {
    @Test fun clearAnswers() {
        listOf("yes", "haan", "okay", "no", "nahi", "cancel", "नहीं").forEach { assertTrue(it, VoiceSession.clearAnswer(it)) }
        listOf("wait", "change it to", "hmm").forEach { assertFalse(it, VoiceSession.clearAnswer(it)) }
    }

    @Test fun earlyCommitOnlyForFastCommands() {
        assertFalse(VoiceSession.fastUnderstood("call papa")) // outbound waits for the full sentence
        assertTrue(VoiceSession.fastUnderstood("volume badhao"))
        assertFalse(VoiceSession.fastUnderstood("call papa when"))
        assertFalse(VoiceSession.fastUnderstood("if mom messages"))
        // Chains: a pause after "and"/"phir" waits for the next command; a chain with a call waits too.
        assertFalse(VoiceSession.fastUnderstood("torch on and"))
        assertFalse(VoiceSession.fastUnderstood("youtube kholo phir"))
        assertTrue(VoiceSession.fastUnderstood("torch on aur volume badhao"))
        assertFalse(VoiceSession.fastUnderstood("torch on and call papa"))
    }
}
