/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class NeuralChunksTest {
    @Test fun splitsOffTheFirstClause() {
        assertEquals(listOf("Sure,", "opening YouTube."), NeuralVoice.chunks("Sure, opening YouTube."))
        assertEquals(listOf("लो,", "YouTube खुल रहा है।"), NeuralVoice.chunks("लो, YouTube खुल रहा है।"))
    }

    @Test fun breaksALongClauseBeforeAPreposition() {
        assertEquals(listOf("Searching for mkbhd", "on YouTube."), NeuralVoice.chunks("Searching for mkbhd on YouTube."))
        assertEquals(listOf("Playing lo-fi beats", "on YouTube Music."), NeuralVoice.chunks("Playing lo-fi beats on YouTube Music."))
    }

    @Test fun leavesShortOrUnpunctuatedRepliesAlone() {
        assertEquals(listOf("Okay."), NeuralVoice.chunks("Okay."))
        assertEquals(listOf("Searching for lofi."), NeuralVoice.chunks("Searching for lofi."))
        assertEquals(listOf("Okay, louder."), NeuralVoice.chunks("Okay, louder.")) // tail is one word
        // a comma after the first sentence isn't split here (the engine splits sentences)
        assertEquals(listOf("Done. Next, the rest."), NeuralVoice.chunks("Done. Next, the rest."))
    }
}
