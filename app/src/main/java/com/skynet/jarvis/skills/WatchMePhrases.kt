/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

/**
 * The words that start and end a "watch me" demonstration (FR-40), in English, Hinglish and Hindi.
 * Whole utterances only (like brain.StopCommand): "dekho youtube pe kya hai" is not a demonstration.
 */
object WatchMePhrases {
    private val start = setOf(
        "watch me", "watch me do it", "watch this", "watch and learn", "learn this", "learn from me", "let me show you",
        "i will show you", "i'll show you", "see how i do it",
        "dekho", "dekh lo", "dekhlo", "mujhe dekho", "dekho main dikhata hoon", "dekho main dikhati hoon",
        "main dikhata hoon", "main dikhati hoon", "main dikhata hu", "main dikhati hu", "sikh lo", "seekh lo", "seekho",
        "देखो", "देख लो", "मुझे देखो", "मैं दिखाता हूँ", "मैं दिखाती हूँ", "मैं दिखाता हूं", "मैं दिखाती हूं", "देखो मैं दिखाता हूँ", "सीख लो",
    )
    private val done = setOf(
        "done", "i'm done", "im done", "i am done", "finished", "that's it", "thats it", "that is it", "save it", "save", "stop recording",
        "ho gaya", "ho gya", "hogaya", "hogya", "bas", "bas itna", "bas itna hi", "khatam", "ho gaya bas",
        "हो गया", "होगया", "बस", "बस इतना", "बस इतना ही", "ख़तम", "खतम",
    )
    private val wake = Regex("^(skynet|sky net|jarvis|convict|स्काईनेट)\\b[\\s,]*", RegexOption.IGNORE_CASE)

    fun isStart(utterance: String) = norm(utterance) in start
    fun isDone(utterance: String) = norm(utterance) in done

    private fun norm(s: String): String = s.trim().lowercase()
        .replace(Regex("[.!?,।]+"), " ").replace(Regex("\\s+"), " ").trim()
        .replace(wake, "").trim()
        .removePrefix("ok ").removePrefix("okay ").trim()
}
