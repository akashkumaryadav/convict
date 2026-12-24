/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import android.content.ComponentCallbacks2
import android.content.Context
import android.util.Log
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
 *  - Streaming + early stop: [generateJson] cancels decoding as soon as one complete JSON object
 *    has been produced (greedy, topK = 1).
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
    private var base: LlmInferenceSession? = null   // static compile prefix, cloned per command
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

    /** Free text (replies, message variations, categories). Normal sampling. */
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
        Perf.span("LLM text", Perf.now() - t0, backend)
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
                runCatching { streamJson(e, dynamic, prime, maxChars, timeoutMs, loadWait) }
                    .onFailure {
                        Log.e("Skynet", "LLM compile failed", it)
                        status.compiled(timedOut = false, planned = false, raw = "error: ${it.message ?: it.javaClass.simpleName}")
                    }
                    .getOrNull()
            }
        }
        scheduleUnload()
        result?.let { Perf.span("LLM", Perf.now() - tCall, it.summary()) }
        return result
    }

    /** Called when cached-prefix output didn't parse: maybe this backend clones badly. */
    fun disablePrefixCache() {
        if (!prefixCache) return
        prefixCache = false
        DebugLog.log("PERF", "LLM prefix cache disabled")
        scope.launch { mutex.withLock { base?.close(); base = null } }
    }

    val prefixCacheEnabled: Boolean get() = prefixCache

    /** Must hold [mutex]. */
    private suspend fun streamJson(
        e: LlmInference, dynamic: String, prime: String, maxChars: Int, timeoutMs: Long, loadWait: Long,
    ): JsonResult {
        val cloned = if (prefixCache) base?.let { b -> runCatching { b.cloneSession() }.onFailure {
            Log.w("Skynet", "session clone unsupported on $backend", it)
            prefixCache = false
            b.close(); base = null
        }.getOrNull() } else null
        val session = cloned ?: LlmInferenceSession.createFromOptions(e, jsonOptions())
        val tail = dynamic + TURN_END + prime
        try {
            session.addQueryChunk(if (cloned != null) tail else TURN_START + Prompts.COMPILE_STATIC + "\n" + tail)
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
                if (!stop.isCompleted &&
                    (JsonExtract.firstCompleteObject(acc.toString()) != null || acc.length > maxChars)
                ) stop.complete(true)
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
        fun options(b: LlmInference.Backend) = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(modelFile.absolutePath)
            .setMaxTokens(MAX_TOKENS)
            .setMaxTopK(TEXT_TOP_K)
            .setPreferredBackend(b)
            .build()
        val e = runCatching { LlmInference.createFromOptions(ctx, options(LlmInference.Backend.GPU)).also { backend = "GPU" } }
            .recoverCatching { gpuError ->
                Log.w("Skynet", "LLM GPU backend unavailable, using CPU", gpuError)
                DebugLog.log("PERF", "LLM GPU failed (${gpuError.message?.take(80)}) → CPU")
                LlmInference.createFromOptions(ctx, options(LlmInference.Backend.CPU)).also { backend = "CPU" }
            }
            .onFailure { status.loadFailed(it.message ?: it.javaClass.simpleName) }
            .getOrThrow()
        engine = e
        modelHandle.acquire { scope.launch { unload() } }
        status.loaded()
        // The first session fixes the engine's max top-K: create a top-K 40 one first.
        runCatching { LlmInferenceSession.createFromOptions(e, textOptions()).close() }
        if (prefixCache) {
            base = runCatching {
                LlmInferenceSession.createFromOptions(e, jsonOptions()).apply {
                    addQueryChunk(TURN_START + Prompts.COMPILE_STATIC + "\n")
                }
            }.onFailure { Log.w("Skynet", "prefix session failed", it) }.getOrNull()
        }
        DebugLog.log("PERF", "LLM loaded on $backend in ${Perf.now() - t0}ms ($why)")
        return e
    }

    /** Release the model now (e.g. before replacing llm.task with a new download). */
    suspend fun unload() = mutex.withLock {
        unloadJob?.cancel()
        releaseLocked()
    }

    private fun releaseLocked() {
        runCatching { base?.close() }
        base = null
        runCatching { engine?.close() }
        if (engine != null) DebugLog.log("PERF", "LLM unloaded")
        engine = null
        modelHandle.release()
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
