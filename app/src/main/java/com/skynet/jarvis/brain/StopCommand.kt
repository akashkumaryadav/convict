/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

/**
 * The whole utterance means "stop everything" (FR-07): checked before any parsing so it is instant.
 * Only whole phrases: "stop the music" is a media command, "cancel my gym reminder" a rule change.
 */
object StopCommand {
    private val phrases = setOf(
        "stop", "stop it", "stop that", "stop everything", "stop now", "please stop",
        "cancel", "cancel it", "cancel that", "never mind", "nevermind",
        "ruko", "ruk jao", "ruko ruko", "ruk", "bas", "bas karo", "bas bas", "band karo",
        "रुको", "रुक जाओ", "रुक", "बस", "बस करो", "बंद करो",
    )
    private val wakeWords = Regex("^(skynet|sky net|jarvis|convict|स्काईनेट)\\b[\\s,]*", RegexOption.IGNORE_CASE)

    fun matches(utterance: String): Boolean {
        val t = utterance.trim().lowercase()
            .replace(Regex("[.!?,।]+"), " ").replace(Regex("\\s+"), " ").trim()
            .replace(wakeWords, "").trim()
        return t in phrases
    }
}
