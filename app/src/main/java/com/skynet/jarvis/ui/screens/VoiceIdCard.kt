/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import com.skynet.jarvis.ui.neo.Tokens.Type
import com.skynet.jarvis.ui.neo.title
import android.Manifest
import android.content.pm.PackageManager
import android.widget.LinearLayout
import android.widget.TextView
import com.skynet.jarvis.exec.SpeakerVerdict
import com.skynet.jarvis.exec.VoiceIdMode
import com.skynet.jarvis.models.ModelCatalog
import com.skynet.jarvis.models.ModelKind
import com.skynet.jarvis.models.ModelState
import com.skynet.jarvis.ui.neo.MeterView
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.add
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.divider
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.status
import com.skynet.jarvis.ui.neo.text
import com.skynet.jarvis.voice.SpeakerVerifier
import com.skynet.jarvis.voice.VoiceId
import com.skynet.jarvis.voice.VoiceTakeRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Setup → Voice ID (FR-41): status, guided enrolment with a level meter, test, mode, delete.
 * The voiceprint is made and kept on this phone; no audio is saved.
 */
fun Screen.voiceIdCard(root: LinearLayout) = root.card(accentTop = Neo.ACCENT) {
    val vid = g.voiceId
    label("Voice ID")
    muted("Only your voice may call, message, pay or unlock by voice. Checked on this phone from the wake word; " +
        "your voiceprint is encrypted and never leaves the phone. Typing is never affected.")

    val statusRows = column()
    val takes = mutableListOf<FloatArray>()

    fun renderStatus(models: Map<ModelKind, ModelState>) {
        statusRows.removeAllViews()
        val engine = models[ModelKind.VOICE_ENGINE] is ModelState.Installed
        statusRows.actionRow(engine, "Voice engine", if (engine) "sherpa-onnx, shared with the neural voice" else "Needed first (~39 MB)",
            if (engine) null else "Get") { host.downloadWithConsent(ModelCatalog.voiceEngine) }
        val m = models[ModelKind.VOICE_ID]
        val (ok, sub) = when (m) {
            is ModelState.Installed -> true to "CAM++ speaker model · on this phone"
            is ModelState.Downloading -> null to "Downloading… ${m.done / 1_000_000} MB"
            is ModelState.Installing -> null to "Installing…"
            is ModelState.Failed -> false to m.message
            else -> false to (ModelCatalog.voiceId.integrityProblem ?: "~${ModelCatalog.voiceId.approxBytes / 1_000_000} MB, checksum-verified")
        }
        statusRows.actionRow(ok, "Speaker model", sub, if (ok == true || ok == null) null else "Get") { host.downloadWithConsent(ModelCatalog.voiceId) }
        vid.brokenReason?.let { statusRows.status(false, it) }
        val p = vid.voicePrint
        statusRows.actionRow(p != null, "Voiceprint",
            if (p == null) "Not enrolled: Voice ID is inactive until you enrol"
            else "${p.samples} takes · threshold ${"%.2f".format(p.threshold)} · " +
                SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(p.enrolledAt)), null)
    }
    scope.launch { g.models.state.collect { renderStatus(it) } }

    title("Check my voice for")
    val modes = VoiceIdMode.entries
    val modeHelp = muted("")
    fun helpFor(m: VoiceIdMode) = when (m) {
        VoiceIdMode.OFF -> "Off: anyone who says \"Convict\" is treated like you (reviews still apply)."
        VoiceIdMode.SENSITIVE -> "Calls, messages, payments, deleting, contact changes, and anything that needs an unlock. Everyday commands stay instant."
        VoiceIdMode.EVERYTHING -> "Every spoken command. The check runs alongside speech recognition, so replies aren't slower."
    }
    chips(modes.map { it.label }, modes.indexOf(vid.mode)) { vid.mode = modes[it]; modeHelp.text = helpFor(modes[it]) }
    modeHelp.text = helpFor(vid.mode)

    divider()
    title("Enrol")
    val prompt = text("", Type.H2, Neo.TEXT, Neo.heading, bottomDp = 4)
    val counter = muted("")
    val meter = MeterView(context).also { add(it, 8) }
    val feedback = muted("")
    fun renderPrompt() {
        prompt.text = "“Convict, open YouTube”"
        counter.text = when {
            takes.size < VoiceId.MIN_SAMPLES -> "Take ${takes.size + 1} of ${VoiceId.MIN_SAMPLES}–${VoiceId.MAX_SAMPLES}. Normal voice, the way you'd say it."
            takes.size < VoiceId.MAX_SAMPLES -> "${takes.size} good takes. Save now, or add up to ${VoiceId.MAX_SAMPLES} for a better voiceprint."
            else -> "${takes.size} good takes. Save your voiceprint."
        }
    }
    renderPrompt()

    fun say(view: TextView, t: String, ok: Boolean? = null) {
        view.text = (when (ok) { true -> "●  "; false -> "○  "; null -> "" }) + t
        view.setTextColor(when (ok) { true -> Neo.GOOD; false -> Neo.CRIT; null -> Neo.MUTED })
        view.enter(riseDp = 4)
    }

    var busy = false
    /** Records one take with the live meter; null if the mic was unavailable. */
    suspend fun take(): ShortArray? {
        if (host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            say(feedback, "Allow the microphone first (Permissions above).", false); return null
        }
        say(feedback, "Listening… speak now")
        val pcm = VoiceTakeRecorder.record(SpeakerVerifier.TAKE_MS) { db ->
            meter.post { meter.set((db + 70.0).coerceAtLeast(0.0), 70.0 * 1.25) } // ≈ −70…−14 dBFS; stays below the warning tint
        }
        meter.post { meter.set(0.0, 1.0) }
        if (pcm == null) say(feedback, "The microphone is busy. Try again in a moment.", false)
        return pcm
    }

    fun ready(): Boolean {
        if (vid.ready) return true
        host.toast(vid.brokenReason ?: "Get the voice engine and the speaker model first.")
        return false
    }

    lateinit var save: NeoPopButton
    fun renderSave() { save.alpha = if (takes.size >= VoiceId.MIN_SAMPLES) 1f else 0.4f }

    pop("Record take", Style.PRIMARY, compact = true) {
        if (busy || !ready()) return@pop
        if (takes.size >= VoiceId.MAX_SAMPLES) { say(feedback, "That's ${VoiceId.MAX_SAMPLES} takes. Save, or start over.", null); return@pop }
        busy = true
        scope.launch {
            try {
                val pcm = take() ?: return@launch
                when (val r = withContext(Dispatchers.Default) { vid.enrolTake(pcm) }) {
                    is SpeakerVerifier.Take.Rejected -> say(feedback, r.problem.en, false)
                    is SpeakerVerifier.Take.Failed -> say(feedback, r.why, false)
                    is SpeakerVerifier.Take.Ok -> {
                        takes += r.embedding
                        // A take that doesn't sound like the others is dropped right away.
                        val e = VoiceId.enrol(takes, SpeakerVerifier.MODEL_ID, System.currentTimeMillis())
                        if (e is VoiceId.Enrolment.Inconsistent) {
                            takes.removeAt(e.index)
                            say(feedback, "Take ${e.index + 1} didn't sound like the others (noise? someone else?). Recorded again, please.", false)
                        } else say(feedback, "Got it.", true)
                    }
                }
            } finally {
                busy = false; renderPrompt(); renderSave()
            }
        }
    }
    save = pop(if (vid.voicePrint == null) "Save voiceprint" else "Save · replaces the current one", Style.SECONDARY, compact = true) {
        if (busy) return@pop
        when (val e = VoiceId.enrol(takes, SpeakerVerifier.MODEL_ID, System.currentTimeMillis())) {
            is VoiceId.Enrolment.Ok -> scope.launch {
                withContext(Dispatchers.IO) { vid.save(e.print) }
                takes.clear(); renderPrompt(); renderSave()
                say(feedback, "Voiceprint saved. Threshold ${"%.2f".format(e.print.threshold)} (from how steady your takes were).", true)
                renderStatus(g.models.state.value)
                restartWake()
            }
            is VoiceId.Enrolment.NeedMore -> say(feedback, "${e.missing} more take${if (e.missing > 1) "s" else ""} first.", null)
            is VoiceId.Enrolment.Inconsistent -> { takes.removeAt(e.index); renderPrompt(); say(feedback, "One take didn't match; record it again.", false) }
            is VoiceId.Enrolment.Invalid -> { takes.clear(); renderPrompt(); say(feedback, "Something went wrong; start over.", false) }
        }
    }
    renderSave()
    pop("Start over", Style.SECONDARY, compact = true) { if (!busy) { takes.clear(); renderPrompt(); renderSave(); say(feedback, "Cleared.") } }

    divider()
    title("Test")
    val result = muted("Say the phrase; you'll see the score against your threshold.")
    pop("Test my voice", Style.LIGHT, compact = true) {
        val p = vid.voicePrint
        if (busy || !ready()) return@pop
        if (p == null) { say(result, "Enrol first.", false); return@pop }
        busy = true
        scope.launch {
            try {
                val pcm = take() ?: return@launch
                say(feedback, "")
                val c = withContext(Dispatchers.Default) { vid.verify(p, pcm, fromWakeWord = false) }
                val (word, ok) = when (c.verdict) {
                    SpeakerVerdict.OWNER -> "It's you" to true
                    SpeakerVerdict.UNSURE -> "Not sure (would ask on the screen)" to null
                    SpeakerVerdict.OTHER -> "Not you (would refuse)" to false
                }
                say(result, if (c.score.isNaN()) "$word: the take was too short, quiet or loud."
                    else "$word · score ${"%.2f".format(c.score)} vs threshold ${"%.2f".format(c.threshold)}", ok)
            } finally { busy = false }
        }
    }

    divider()
    pop("Delete voiceprint", Style.DANGER, compact = true, bottomDp = 0) {
        if (vid.voicePrint == null) { host.toast("No voiceprint saved"); return@pop }
        host.confirm("Delete your voiceprint?", "Voice ID turns inactive until you enrol again. The encryption key is deleted too.", "Delete") {
            scope.launch {
                withContext(Dispatchers.IO) { vid.delete() }
                renderStatus(g.models.state.value)
                restartWake()
                host.toast("Voiceprint deleted")
            }
        }
    }
}

/** The wake-word loop reads [SpeakerVerifier.active] when it opens the mic: bounce it so a change applies now. */
private fun restartWake() {
    com.skynet.jarvis.voice.JarvisService.pauseWakeWord("Voice ID setup")
    com.skynet.jarvis.voice.JarvisService.resumeWakeWord("Voice ID setup")
}
