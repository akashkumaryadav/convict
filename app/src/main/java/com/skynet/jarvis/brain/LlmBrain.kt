/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import android.content.ComponentCallbacks2
import android.content.Context
import android.util.Log
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.genai.llminference.GraphOptions
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.google.mediapipe.tasks.genai.llminference.ProgressListener
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.Resources
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-device LLM via MediaPipe LLM Inference (Gemma family, .task bundle).
 * Push the model to: /sdcard/Android/data/com.skynet.jarvis/files/models/llm.task
 *
 * Speed design (S25 Ultra, Adreno 830):
 *  - GPU backend first (`setPreferredBackend(Backend.GPU)`), CPU fallback if the GPU delegate or
 *    the model's GPU weights aren't usable. Needs `uses-native-library libOpenCL.so` in the manifest.
 *  - Warm, resident model: [warmUp] is called when the voice service starts and on every wake
 *    word; while [keepResident] is true the model is never idle-unloaded (only on memory pressure).
 *  - Prefix cache: the static rule-compile instructions ([Prompts.COMPILE_STATIC]) are added to a
 *    base session once; each command clones it, so only the short dynamic part is prefilled.
 *    Backends that can't clone (CPU) fall back to a fresh session with the full prompt.
 *    The screen agent's step instructions get their own cached prefix ([generateCached], FR-37).
 *  - Streaming + early stop: [generateJson] cancels decoding as soon as one complete JSON object
 *    has been produced (greedy, topK = 1); [generateCached] stops when the caller's [stop] says so.
 */
class LlmBrain(
    private val ctx: Context,
    private val scope: CoroutineScope,
    /** FR-12: installed / loading / ready / failed, shown to the user. */
    val status: ModelStatus = ModelStatus.shared,
) {

    val modelFile: File get() = File(ctx.getExternalFilesDir("models"), "llm.task")
    val available: Boolean get() = modelFile.exists().also(status::installed)

    /** "GPU", "CPU", or "not loaded" (shown in Debug / PERF logs). */
    @Volatile var backend: String = "not loaded"
        private set

    /** True while the voice service runs: keep the model in RAM (no idle unload). */
    @Volatile var keepResident: Boolean = false
        set(v) {
            field = v
            if (v) unloadJob?.cancel() else scheduleUnload()
        }

    val isLoaded: Boolean get() = engine != null

    private var engine: LlmInference? = null
    /** Static prompt prefix → a session with it already prefilled, cloned per call (compile; screen agent). */
    private val bases = HashMap<String, LlmInferenceSession>()
    @Volatile private var prefixCache = true          // turned off if cloning fails or misbehaves
    private val mutex = Mutex()
    private var unloadJob: Job? = null
    private val warming = AtomicBoolean(false)
    /** FR-25: the loaded model in [Resources]; stop / kill switch / pressure release it via [unload]. */
    private val modelHandle = Resources.slot(ResKind.MODEL, "AI model")

    /** Result of a JSON generation, with timings for PERF / Debug. */
    data class JsonResult(
        val raw: String?,
        val backend: String,
        val loadWaitMs: Long,
        val firstTokenMs: Long,   // ≈ prefill time of what wasn't cached
        val decodeMs: Long,
        val stoppedEarly: Boolean,
        val prefixCached: Boolean,
        val timedOut: Boolean,
    ) {
        fun summary() = "$backend load-wait ${loadWaitMs}ms, prefill≈${firstTokenMs}ms, decode ${decodeMs}ms" +
            (if (prefixCached) ", prefix cached" else "") +
            (if (stoppedEarly) ", early-stop" else "") + (if (timedOut) ", TIMEOUT" else "")
    }

    /** Starts loading the model in the background (no-op if loaded/loading/missing). Never blocks. */
    fun warmUp(reason: String) {
        if (!available || engine != null || !warming.compareAndSet(false, true)) return
        scope.launch(Dispatchers.Default) {
            try {
                mutex.withLock { runCatching { ensureEngine("warm-up: $reason") } }
            } finally {
                warming.set(false)
                scheduleUnload()
            }
        }
    }

    /**
     * FR-38: load the model with image input (Gemma 3n bundles only; the owner's setting). Takes effect
     * at the next load; [describeImage] returns null until then.
     */
    @Volatile var visionWanted: Boolean = false
    @Volatile private var visionLoaded = false

    /**
     * FR-38: a short answer about one small image (an icon crop — never a full screenshot; the caller
     * enforces that). Greedy; null if vision isn't loaded, on error or after [timeoutMs].
     */
    suspend fun describeImage(prompt: String, image: MPImage, timeoutMs: Long = 6_000): String? {
        if (!available || !visionWanted) return null
        val t0 = Perf.now()
        val out = withContext(Dispatchers.Default) {
            mutex.withLock {
                val e = runCatching { ensureEngine("vision") }.getOrNull() ?: return@withLock null
                if (!visionLoaded) return@withLock null
                runCatching {
                    val opts = LlmInferenceSession.LlmInferenceSessionOptions.builder()
                        .setTopK(1).setTemperature(0.05f).setRandomSeed(0)
                        .setGraphOptions(GraphOptions.builder().setEnableVisionModality(true).build())
                        .build()
                    LlmInferenceSession.createFromOptions(e, opts).use { s ->
                        s.addQueryChunk(TURN_START + prompt)
                        s.addImage(image)
                        s.addQueryChunk(TURN_END)
                        val f = s.generateResponseAsync()
                        try { f.get(timeoutMs, TimeUnit.MILLISECONDS) } catch (t: TimeoutException) {
                            runCatching { s.cancelGenerateResponseAsync() }
                            null
                        }
                    }
                }.onFailure { Log.w("Skynet", "LLM vision failed", it) }.getOrNull()
            }
        }
        inferred("LLM vision", Perf.now() - t0, backend)
        scheduleUnload()
        return out?.trim()
    }

    /** Free text (replies, message variations, categories). Normal sampling. */
    /** One inference finished: the PERF line, and its time in the battery ledger (FR-43). */
    private fun inferred(stage: String, ms: Long, detail: String?) {
        Perf.span(stage, ms, detail)
        com.skynet.jarvis.core.Power.span(com.skynet.jarvis.core.PowerFeature.LLM_INFERENCE, ms)
    }

    suspend fun generate(prompt: String): String? {
        if (!available) return null
        val t0 = Perf.now()
        val out = withContext(Dispatchers.Default) {
            mutex.withLock {
                runCatching {
                    val e = ensureEngine("generate")
                    LlmInferenceSession.createFromOptions(e, textOptions()).use { s ->
                        s.addQueryChunk(chat(prompt))
                        s.generateResponse()
                    }
                }.onFailure { Log.e("Skynet", "LLM failed", it) }.getOrNull()
            }
        }
        inferred("LLM text", Perf.now() - t0, backend)
        scheduleUnload()
        return out?.trim()
    }

    /**
     * Rule compilation: prompt = [Prompts.COMPILE_STATIC] (cached) + [dynamic], output primed with
     * [prime]. Streams tokens and stops at the first complete JSON object, [maxChars], or [timeoutMs].
     */
    suspend fun generateJson(
        dynamic: String,
        prime: String = "{",
        maxChars: Int = 700,
        timeoutMs: Long = 12_000,
    ): JsonResult? {
        if (!available) return null
        val tCall = Perf.now()
        val result = withContext(Dispatchers.Default) {
            mutex.withLock {
                val e = runCatching { ensureEngine("compile") }
                    .onFailure { Log.e("Skynet", "LLM load failed", it) }
                    .getOrNull() ?: return@withLock null
                val loadWait = Perf.now() - tCall
                runCatching {
                    stream(e, Prompts.COMPILE_STATIC, dynamic, prime, maxChars, timeoutMs, loadWait, cache = true) {
                        JsonExtract.firstCompleteObject(it) != null
                    }
                }
                    .onFailure {
                        Log.e("Skynet", "LLM compile failed", it)
                        status.compiled(timedOut = false, planned = false, raw = "error: ${it.message ?: it.javaClass.simpleName}")
                    }
                    .getOrNull()
            }
        }
        scheduleUnload()
        result?.let { inferred("LLM", Perf.now() - tCall, it.summary()) }
        return result
    }

    /**
     * Greedy generation with a [static] prompt prefix ([cache] = keep it prefilled and clone it per call,
     * so only [dynamic] is prefilled) — the screen agent's plan / step / replan calls (FR-36, FR-37).
     * Stops decoding as soon as [stop] holds for the text so far, at [maxChars], or at [timeoutMs].
     */
    suspend fun generateCached(
        static: String,
        dynamic: String,
        cache: Boolean,
        maxChars: Int = 200,
        timeoutMs: Long = 15_000,
        stop: (String) -> Boolean,
    ): JsonResult? {
        if (!available) return null
        val tCall = Perf.now()
        val result = withContext(Dispatchers.Default) {
            mutex.withLock {
                val e = runCatching { ensureEngine("agent") }.onFailure { Log.e("Skynet", "LLM load failed", it) }.getOrNull()
                    ?: return@withLock null
                runCatching { stream(e, static, dynamic, "", maxChars, timeoutMs, Perf.now() - tCall, cache, stop) }
                    .onFailure { Log.e("Skynet", "LLM agent call failed", it) }
                    .getOrNull()
            }
        }
        scheduleUnload()
        result?.let { inferred("LLM agent", Perf.now() - tCall, it.summary()) }
        return result
    }

    /** Called when cached-prefix output didn't parse: maybe this backend clones badly. */
    fun disablePrefixCache() {
        if (!prefixCache) return
        prefixCache = false
        DebugLog.log("PERF", "LLM prefix cache disabled")
        scope.launch { mutex.withLock { closeBases() } }
    }

    private fun closeBases() {
        bases.values.forEach { runCatching { it.close() } }
        bases.clear()
    }

    val prefixCacheEnabled: Boolean get() = prefixCache

    /** Must hold [mutex]. The prefilled [static] prefix session, created on first use. */
    private fun base(e: LlmInference, static: String): LlmInferenceSession? {
        if (!prefixCache) return null
        bases[static]?.let { return it }
        return runCatching {
            LlmInferenceSession.createFromOptions(e, jsonOptions()).apply { addQueryChunk(TURN_START + static + "\n") }
        }.onFailure { Log.w("Skynet", "prefix session failed", it) }.getOrNull()?.also { bases[static] = it }
    }

    /** Must hold [mutex]. */
    private suspend fun stream(
        e: LlmInference, static: String, dynamic: String, prime: String, maxChars: Int, timeoutMs: Long, loadWait: Long,
        cache: Boolean, done: (String) -> Boolean,
    ): JsonResult {
        val cloned = if (cache) base(e, static)?.let { b -> runCatching { b.cloneSession() }.onFailure {
            Log.w("Skynet", "session clone unsupported on $backend", it)
            prefixCache = false
            closeBases()
        }.getOrNull() } else null
        val session = cloned ?: LlmInferenceSession.createFromOptions(e, jsonOptions())
        val tail = dynamic + TURN_END + prime
        try {
            session.addQueryChunk(if (cloned != null) tail else TURN_START + static + "\n" + tail)
        } catch (t: Throwable) {
            runCatching { session.close() }
            throw t
        }

        val acc = StringBuilder(prime)
        val stop = CompletableDeferred<Boolean>()   // true = stopped early, false = model finished
        val finished = CompletableDeferred<Unit>()
        var firstTokenAt = 0L
        val tGen = Perf.now()
        val listener = ProgressListener<String> { partial, done ->
            synchronized(acc) {
                if (firstTokenAt == 0L) firstTokenAt = Perf.now()
                if (!partial.isNullOrEmpty() && !stop.isCompleted) acc.append(partial)
                if (!stop.isCompleted && (acc.length > maxChars || done(acc.toString()))) stop.complete(true)
            }
            if (done) {
                stop.complete(false)
                finished.complete(Unit)
            }
        }
        val future = try {
            session.generateResponseAsync(listener)
        } catch (t: Throwable) {
            runCatching { session.close() }
            throw t
        }
        future.addListener({ stop.complete(false); finished.complete(Unit) }, Runnable::run)

        val early = withTimeoutOrNull(timeoutMs) { stop.await() }
        val timedOut = early == null
        if (early != false) runCatching { session.cancelGenerateResponseAsync() }
        val end = Perf.now()
        val text = synchronized(acc) { acc.toString() }

        // Close the session after decoding has actually stopped; next calls queue on the mutex.
        scope.launch(Dispatchers.Default) {
            withTimeoutOrNull(2_000) { finished.await() }
            mutex.withLock { runCatching { session.close() } }
        }
        val ft = if (firstTokenAt == 0L) end - tGen else firstTokenAt - tGen
        return JsonResult(
            raw = text, backend = backend, loadWaitMs = loadWait,
            firstTokenMs = ft, decodeMs = (end - tGen - ft).coerceAtLeast(0),
            stoppedEarly = early == true, prefixCached = cloned != null, timedOut = timedOut,
        )
    }

    /** Must hold [mutex]. Loads GPU → CPU, then prepares the cached compile prefix. */
    private fun ensureEngine(why: String): LlmInference {
        engine?.let { return it }
        status.loading()
        val t0 = Perf.now()
        val images = visionWanted
        fun options(b: LlmInference.Backend, img: Boolean) = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(modelFile.absolutePath)
            .setMaxTokens(MAX_TOKENS)
            .setMaxTopK(TEXT_TOP_K)
            .setPreferredBackend(b)
            .apply { if (img) setMaxNumImages(1) } // FR-38: Gemma 3n's vision encoder, only when asked for
            .build()
        fun load(img: Boolean) = runCatching { LlmInference.createFromOptions(ctx, options(LlmInference.Backend.GPU, img)).also { backend = "GPU" } }
            .recoverCatching { gpuError ->
                Log.w("Skynet", "LLM GPU backend unavailable, using CPU", gpuError)
                DebugLog.log("PERF", "LLM GPU failed (${gpuError.message?.take(80)}) → CPU")
                LlmInference.createFromOptions(ctx, options(LlmInference.Backend.CPU, img)).also { backend = "CPU" }
            }
        // A model that can't take images still loads (vision just stays off).
        var withImages = images
        val e = load(images).recoverCatching { if (images) { withImages = false; DebugLog.log("PERF", "LLM vision load failed → text only"); load(false).getOrThrow() } else throw it }
            .onFailure { status.loadFailed(it.message ?: it.javaClass.simpleName) }
            .getOrThrow()
        visionLoaded = withImages
        engine = e
        modelHandle.acquire { scope.launch { unload() } }
        status.loaded()
        // The first session fixes the engine's max top-K: create a top-K 40 one first.
        runCatching { LlmInferenceSession.createFromOptions(e, textOptions()).close() }
        base(e, Prompts.COMPILE_STATIC) // the agent's prefix is prefilled on its first use
        DebugLog.log("PERF", "LLM loaded on $backend in ${Perf.now() - t0}ms ($why)")
        return e
    }

    /** Release the model now (e.g. before replacing llm.task with a new download). */
    suspend fun unload() = mutex.withLock {
        unloadJob?.cancel()
        releaseLocked()
    }

    private fun releaseLocked() {
        closeBases()
        runCatching { engine?.close() }
        if (engine != null) DebugLog.log("PERF", "LLM unloaded")
        engine = null
        modelHandle.release()
        visionLoaded = false
        backend = "not loaded"
    }

    /** Wire from Service/Application.onTrimMemory: only real memory pressure unloads the model. */
    fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) scope.launch { unload() }
    }

    private fun scheduleUnload() {
        unloadJob?.cancel()
        if (keepResident) return
        unloadJob = scope.launch {
            delay(IDLE_UNLOAD_MS)
            mutex.withLock { if (!keepResident) releaseLocked() }
        }
    }

    private fun jsonOptions() = LlmInferenceSession.LlmInferenceSessionOptions.builder()
        .setTopK(1)              // greedy: deterministic, and the cheapest sampler
        .setTemperature(0.05f)
        .setRandomSeed(0)
        .build()

    private fun textOptions() = LlmInferenceSession.LlmInferenceSessionOptions.builder()
        .setTopK(TEXT_TOP_K)
        .setTemperature(0.8f)
        .build()

    /** Gemma chat template. Change if you switch to a model family with a different template. */
    private fun chat(user: String) = "$TURN_START$user$TURN_END"

    companion object {
        /** Prompt (~350–600 tokens) + output (≤ ~150). Smaller KV cache = faster load, less RAM. */
        const val MAX_TOKENS = 1280
        const val TEXT_TOP_K = 40
        const val IDLE_UNLOAD_MS = 15 * 60_000L
        const val TURN_START = "<start_of_turn>user\n"
        const val TURN_END = "<end_of_turn>\n<start_of_turn>model\n"
    }
}
