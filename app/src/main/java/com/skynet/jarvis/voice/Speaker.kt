/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.core.Prefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Skynet's voice. Devanagari text → Hindi, anything else → English. Everything is on-device:
 *  1. the downloaded neural voice (Piper via sherpa-onnx, [NeuralVoice]) when installed and enabled;
 *  2. otherwise the best on-device system voice of the chosen engine (Samsung / Google…), picked by
 *     [VoiceRanking] or by you in Setup → Voice. Network voices are never used.
 * Utterances play one at a time from a queue; [stop] cuts the current one off mid-sentence.
 * Blank text plays a soft tone (quick actions with "Speak confirmations: only when needed").
 */
class Speaker(context: Context, private val prefs: Prefs) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val neural = NeuralVoice(app)

    private class Utterance(val text: String, val gen: Int, val done: CompletableDeferred<Unit> = CompletableDeferred())
    private val queue = Channel<Utterance>(Channel.UNLIMITED)
    @Volatile private var generation = 0

    @Volatile private var tts: TextToSpeech? = null
    private val _ready = MutableStateFlow(false)
    /** True once the system engine is initialised (voices can be listed). */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()
    private val _changes = MutableStateFlow(0)
    /** Bumped whenever the engine (re)initialises — the Voice card re-lists voices. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val started = ConcurrentHashMap<String, Long>()
    private val applied = HashMap<String, String>() // lang → voice name currently set
    private var tone: ToneGenerator? = null

    init {
        initEngine(prefs.ttsEngine)
        scope.launch { for (u in queue) if (u.gen == generation) speakOne(u.text).also { u.done.complete(Unit) } else u.done.complete(Unit) }
        if (prefs.neuralVoice) scope.launch { neural.warmUp() }
    }

    // ── Public API ──

    fun say(text: String) {
        if (text.isBlank()) return
        queue.trySend(Utterance(text, generation))
    }

    /** Speaks and suspends until finished — needed before listening again so we don't hear ourselves. */
    suspend fun sayAndWait(text: String) {
        val u = Utterance(text, generation)
        queue.trySend(u)
        withTimeoutOrNull(30_000) { u.done.await() }
    }

    /** Stops whatever is being said, and drops anything queued. */
    fun stop() {
        generation++
        neural.stop()
        runCatching { tts?.stop() }
        waiting.values.forEach { it.complete(Unit) }
        waiting.clear()
    }

    /** Setup → Voice "Preview": cuts off anything playing, then speaks a sample in [lang]. */
    fun preview(lang: String) {
        stop()
        say(if (lang == "hi") "नमस्ते! मैं स्काईनेट हूँ। बताइए, क्या करूँ?" else "Hi! I'm Skynet. Sure, opening YouTube for you.")
    }

    /** Switches the system engine (package name; "" = phone default). */
    fun setEngine(pkg: String) {
        prefs.ttsEngine = pkg
        stop()
        initEngine(pkg)
    }

    /** Voice / speed / pitch changed in Setup: re-apply on the next utterance. */
    fun invalidate() = synchronized(applied) { applied.clear() }

    /** A neural voice was installed or removed for [lang]. */
    fun onNeuralVoiceChanged(lang: String) {
        neural.unload(lang)
        if (prefs.neuralVoice) scope.launch { neural.warmUp() }
    }

    /** Loads the neural voices now (if enabled) so the next reply starts fast. */
    fun warmUpNeural() { if (prefs.neuralVoice) scope.launch { neural.warmUp() } }

    /** Installed system engines: package → label. */
    fun engines(): List<Pair<String, String>> = tts?.engines?.map { it.name to it.label }.orEmpty()

    /** Package of the engine actually in use. */
    fun currentEngine(): String = tts?.defaultEngine.orEmpty().let { def -> prefs.ttsEngine.ifBlank { def } }

    /** Usable on-device voices of the current engine for [lang], best first. */
    fun voices(lang: String): List<VoiceInfo> = VoiceRanking.rank(allVoices(), lang)

    /** The system voice that would be used for [lang] right now. */
    fun systemVoice(lang: String): VoiceInfo? = VoiceRanking.choose(allVoices(), lang, preferred(lang))

    /** True if only low-quality (or no) on-device voices exist for [lang] in the current engine. */
    fun needsBetterVoice(lang: String): Boolean = VoiceRanking.needsBetterVoice(allVoices(), lang)

    /** True if replies in [lang] will use the neural voice (not while the power policy pauses it, FR-26). */
    fun usesNeural(lang: String) = prefs.neuralVoice &&
        com.skynet.jarvis.context.PowerEngine.plan.value.allows(com.skynet.jarvis.context.Capability.NEURAL_TTS) &&
        neural.installed(lang)

    /** Power policy paused the neural voice: free its models (the system voice speaks meanwhile). */
    fun releaseNeural() { neural.unload("en"); neural.unload("hi") }

    // ── Engine ──

    private fun initEngine(pkg: String) {
        _ready.value = false
        val old = tts
        tts = null
        runCatching { old?.shutdown() }
        synchronized(applied) { applied.clear() }
        val holder = CompletableDeferred<TextToSpeech>()
        val listener = TextToSpeech.OnInitListener { status ->
            // onInit can arrive before the constructor below has returned: wait for the instance.
            scope.launch {
                val created = holder.await()
                if (status != TextToSpeech.SUCCESS) {
                    DebugLog.log("VOICE", "TTS engine ${pkg.ifBlank { "default" }} failed to start ($status)")
                    runCatching { created.shutdown() }
                    if (pkg.isNotBlank()) { prefs.ttsEngine = ""; initEngine("") } // fall back to the phone default
                    return@launch
                }
                created.setOnUtteranceProgressListener(progress)
                tts = created
                _ready.value = true
                _changes.value++
                DebugLog.log("VOICE", "TTS engine ready: ${pkg.ifBlank { created.defaultEngine }} · " +
                    "en=${systemVoice("en")?.label ?: "none"} · hi=${systemVoice("hi")?.label ?: "none"}")
            }
        }
        holder.complete(if (pkg.isBlank()) TextToSpeech(app, listener) else TextToSpeech(app, listener, pkg))
    }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(id: String) {
            started.remove(id)?.let { Perf.span("tts first audio", SystemClock.elapsedRealtime() - it, "system voice") }
        }
        override fun onDone(id: String) { waiting.remove(id)?.complete(Unit) }
        @Deprecated("Deprecated in Java")
        override fun onError(id: String) { waiting.remove(id)?.complete(Unit) }
        override fun onError(id: String, errorCode: Int) { waiting.remove(id)?.complete(Unit) }
        override fun onStop(id: String, interrupted: Boolean) { waiting.remove(id)?.complete(Unit) }
    }

    // ── Speaking (queue worker thread) ──

    private suspend fun speakOne(text: String) {
        if (text.isBlank()) { softTone(); return }
        val lang = if (Lang.isDevanagari(text)) "hi" else "en"
        if (usesNeural(lang) && neural.speak(text, lang, prefs.ttsRate)) return
        speakSystem(text, lang)
    }

    private suspend fun speakSystem(text: String, lang: String) {
        val engine = withTimeoutOrNull(8_000) { ready.first { it }; tts } ?: run {
            DebugLog.log("VOICE", "TTS not ready — dropped: ${text.take(40)}")
            return
        }
        applyVoice(engine, lang)
        engine.setSpeechRate(prefs.ttsRate)
        engine.setPitch(prefs.ttsPitch)
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        waiting[id] = done
        started[id] = SystemClock.elapsedRealtime()
        val params = Bundle().apply {
            // Ask engines that honour these legacy hints to synthesise on the device only.
            @Suppress("DEPRECATION") putString(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS, "true")
            @Suppress("DEPRECATION") putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false")
        }
        if (engine.speak(text, TextToSpeech.QUEUE_ADD, params, id) != TextToSpeech.SUCCESS) {
            waiting.remove(id); started.remove(id); return
        }
        withTimeoutOrNull(30_000) { done.await() }
        started.remove(id)
    }

    private fun applyVoice(engine: TextToSpeech, lang: String) = synchronized(applied) {
        val all = runCatching { engine.voices?.toList() }.getOrNull().orEmpty()
        val pick = VoiceRanking.choose(all.map(::info), lang, preferred(lang))
        val key = pick?.name ?: "locale"
        if (applied[lang] == key) return
        applied.clear() // one voice is active at a time in the engine
        val voice = pick?.let { p -> all.firstOrNull { it.name == p.name } }
        if (voice != null && !voice.isNetworkConnectionRequired) {
            engine.voice = voice
        } else {
            engine.language = if (lang == "hi") Locale("hi", "IN") else Locale("en", "IN")
            if (engine.voice?.isNetworkConnectionRequired == true) {
                // Never let the engine fall back to a cloud voice: take any installed on-device one.
                all.firstOrNull { VoiceRanking.usable(info(it)) && VoiceRanking.matches(info(it), lang) }?.let { engine.voice = it }
            }
        }
        applied[lang] = key
    }

    private fun preferred(lang: String) = if (lang == "hi") prefs.ttsVoiceHi else prefs.ttsVoiceEn

    private fun allVoices(): List<VoiceInfo> =
        runCatching { tts?.voices?.map(::info) }.getOrNull().orEmpty()

    private fun info(v: Voice) = VoiceInfo(
        name = v.name,
        language = v.locale.language,
        country = v.locale.country,
        quality = v.quality,
        latency = v.latency,
        networkRequired = v.isNetworkConnectionRequired,
        notInstalled = v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true,
    )

    private suspend fun softTone() {
        val t = tone ?: runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 30) }.getOrNull()?.also { tone = it } ?: return
        t.startTone(ToneGenerator.TONE_PROP_ACK, 80)
        delay(120)
    }
}
