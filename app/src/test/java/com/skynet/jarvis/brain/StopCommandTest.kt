/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "stop" / "ruko" / "bas" / "रुको" stop everything at once, before any parsing (FR-07). */
class StopCommandTest {
    @Test fun stopPhrases() {
        listOf("stop", "Stop!", "stop it", "stop everything", "ruko", "Ruk jao", "bas", "bas karo", "रुको", "रुक जाओ", "बस",
            "cancel", "cancel that", "Skynet stop", "convict, ruko")
            .forEach { assertTrue(it, StopCommand.matches(it)) }
    }

    @Test fun commandsThatMerelyContainTheWordDoNotStopEverything() {
        listOf("stop the music", "bus stop near me", "basically open youtube", "stop alarm at 7", "rukmini ko call karo", "cancel my gym reminder")
            .forEach { assertFalse(it, StopCommand.matches(it)) }
    }
}
