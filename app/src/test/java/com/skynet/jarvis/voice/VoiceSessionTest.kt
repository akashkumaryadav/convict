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
        assertTrue(VoiceSession.fastUnderstood("call papa"))
        assertFalse(VoiceSession.fastUnderstood("call papa when"))
        assertFalse(VoiceSession.fastUnderstood("if mom messages"))
    }
}
