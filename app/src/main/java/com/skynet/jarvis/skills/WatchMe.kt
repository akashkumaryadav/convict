/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.brain.StopCommand
import com.skynet.jarvis.core.Lang
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The "watch me" conversation (FR-40), pure and JVM-tested: start → you demonstrate → "done" (voice,
 * text or the card) → a name / goal phrase → saved as a skill. The Android side (DemoSession) feeds
 * events, shows the card and stops it on Stop / kill switch / screen lock / time-out.
 * Thread-safe: events arrive on the main thread, spoken turns on a worker.
 */
class WatchMe(
    private val library: SkillLibrary,
    private val recorder: DemoRecorder,
    private val isStop: (String) -> Boolean = StopCommand::matches,
) {
    enum class Phase { IDLE, RECORDING, NAMING }

    data class State(val phase: Phase = Phase.IDLE, val steps: Int = 0, val app: String? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    val phase: Phase get() = _state.value.phase

    private var held: List<SkillStep> = emptyList()
    private var heldPkg: String? = null

    /** "watch me": begins recording. */
    @Synchronized
    fun start(foregroundPkg: String?, lang: String): String {
        recorder.start(foregroundPkg)
        held = emptyList(); heldPkg = null
        publish(Phase.RECORDING)
        return Lang.t(lang, "Okay, I'm watching. Do it once, then say “done” or tap Done.",
            "ठीक है, मैं देख रहा हूँ। एक बार करके दिखाइए, फिर “हो गया” बोलिए या Done दबाइए।")
    }

    @Synchronized
    fun onEvent(e: DemoEvent) {
        if (phase != Phase.RECORDING) return
        recorder.onEvent(e)
        if (!recorder.recording) ended() else publish(Phase.RECORDING)
    }

    /** Recording ends for [reason]: Stop, the kill switch, a screen lock (discarded) or the time limit (kept). */
    @Synchronized
    fun stop(reason: DemoRecorder.StopReason) {
        if (phase != Phase.RECORDING) { if (!reason.keepsSteps) reset(); return }
        recorder.stop(reason)
        ended()
    }

    /** "done": the question to ask for the name, or why there is nothing to save. */
    @Synchronized
    fun done(lang: String): String {
        if (phase == Phase.RECORDING) { recorder.stop(DemoRecorder.StopReason.DONE); ended() }
        return if (phase == Phase.NAMING) askName(lang)
        else Lang.t(lang, "I didn't see you do anything, so there's nothing to save.", "मुझे कुछ करते नहीं दिखा, इसलिए सेव करने को कुछ नहीं है।")
    }

    fun askName(lang: String): String {
        val app = _state.value.app ?: "the app"
        return Lang.t(lang,
            "Got it: ${held.size} steps in $app. What should I call it? Say it the way you'll ask me, like “search lofi on $app”.",
            "समझ गया: $app में ${held.size} कदम। इसे क्या नाम दूँ? वैसे बोलिए जैसे आप मुझसे कहेंगे, जैसे “$app पर lofi खोजो”।")
    }

    /** The name / goal phrase: typed text that appears in it becomes a slot. */
    @Synchronized
    fun name(phrase: String, lang: String): String {
        val pkg = heldPkg
        if (phase != Phase.NAMING || pkg == null) return Lang.t(lang, "There's no recording to save.", "सेव करने को कोई रिकॉर्डिंग नहीं है।")
        val p = phrase.trim()
        if (p.isEmpty()) return askName(lang)
        val r = library.saveDemo(p, pkg, held)
        reset()
        return when (r) {
            is SkillLearner.Result.Learned -> Lang.t(lang,
                "Saved “${r.skill.name}”. Next time just say it.${if (r.skill.slots.isNotEmpty()) " The typed text is a blank you fill in." else ""}",
                "“${r.skill.name}” सेव हो गया। अगली बार बस बोल दीजिए।")
            is SkillLearner.Result.Rejected -> when (r.why) {
                SkillLearner.Why.PRIVATE_TEXT -> Lang.t(lang,
                    "I didn't save it: you typed private text (like a message or a number) that isn't in the name. Put that text in the name to make it a blank you fill in.",
                    "सेव नहीं किया: आपने निजी टेक्स्ट लिखा जो नाम में नहीं है। उसे नाम में बोलिए, तो वह खाली जगह बन जाएगा।")
                SkillLearner.Why.SECRET_FIELD -> Lang.t(lang, "I didn't save it: it used a password or code box.", "सेव नहीं किया: इसमें पासवर्ड या कोड था।")
                SkillLearner.Why.EMPTY -> Lang.t(lang, "There was nothing to save.", "सेव करने को कुछ नहीं था।")
            }
        }
    }

    /** Card "Cancel" / "Discard". */
    @Synchronized
    fun cancel() {
        if (phase == Phase.RECORDING) recorder.stop(DemoRecorder.StopReason.CANCELLED)
        reset()
    }

    /**
     * A spoken or typed turn while watching or naming; null = not ours (handle it as usual).
     * [ask] speaks a question and returns the answer (voice), or returns null/"yes" (typed).
     */
    suspend fun handle(utterance: String, ask: suspend (String) -> String?): String? {
        val lang = Lang.detect(utterance)
        return when (phase) {
            Phase.IDLE -> null
            Phase.RECORDING -> if (!WatchMePhrases.isDone(utterance)) null else {
                val q = done(lang)
                if (phase != Phase.NAMING) q else answer(ask(q), lang) ?: q
            }
            Phase.NAMING -> if (isStop(utterance) || utterance.trim().lowercase() in discard) {
                cancel(); Lang.t(lang, "Okay, I didn't save it.", "ठीक है, सेव नहीं किया।")
            } else name(utterance, lang)
        }
    }

    /** A usable name from the spoken answer; null keeps waiting for one (silence, "yes"). */
    private fun answer(a: String?, lang: String): String? {
        val t = a?.trim().orEmpty()
        if (t.isEmpty() || Lang.isYes(t) || t.lowercase() in setOf("no", "nahi", "nahin", "नहीं")) return null
        if (isStop(t)) { cancel(); return Lang.t(lang, "Okay, I didn't save it.", "ठीक है, सेव नहीं किया।") }
        return name(t, lang)
    }

    private fun ended() {
        val steps = recorder.stop(recorder.stopReason ?: DemoRecorder.StopReason.DONE)
        val pkg = recorder.pkg
        if (steps.any { it.op !is SkillOp.Open } && pkg != null) {
            held = steps; heldPkg = pkg
            publish(Phase.NAMING)
        } else reset()
    }

    private fun reset() {
        held = emptyList(); heldPkg = null
        publish(Phase.IDLE)
    }

    private fun publish(p: Phase) {
        val steps = if (p == Phase.RECORDING) recorder.steps else held
        val pkg = if (p == Phase.RECORDING) recorder.pkg else heldPkg
        val app = steps.firstNotNullOfOrNull { (it.op as? SkillOp.Open)?.takeIf { o -> o.pkg == pkg }?.app }
        _state.value = State(p, steps.count { it.op !is SkillOp.Open }, app)
    }

    private val discard = setOf("discard", "don't save", "dont save", "mat karo", "rehne do", "chhodo", "रहने दो", "छोड़ो")
}
