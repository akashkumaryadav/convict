/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-device LLM via MediaPipe LLM Inference (Gemma family, .task bundle).
 * Push the model to: /sdcard/Android/data/com.skynet.jarvis/files/models/llm.task
 *
 * The model takes ~2–4 GB RAM, so it is loaded lazily and unloaded after 3 idle minutes.
 */
class LlmBrain(private val ctx: Context, private val scope: CoroutineScope) {

    val modelFile: File get() = File(ctx.getExternalFilesDir("models"), "llm.task")
    val available: Boolean get() = modelFile.exists()

    private var engine: LlmInference? = null
    private val mutex = Mutex()
    private var unloadJob: Job? = null

    suspend fun generate(prompt: String): String? {
        if (!available) return null
        val out = mutex.withLock {
            withContext(Dispatchers.Default) {
                runCatching {
                    val e = engine ?: LlmInference.createFromOptions(
                        ctx,
                        LlmInference.LlmInferenceOptions.builder()
                            .setModelPath(modelFile.absolutePath)
                            .setMaxTokens(2048) // input + output
                            .build()
                    ).also { engine = it }
                    e.generateResponse(chat(prompt))
                }.onFailure { Log.e("Skynet", "LLM failed", it) }.getOrNull()
            }
        }
        scheduleUnload()
        return out?.trim()
    }

    /** Release the model now (e.g. before replacing llm.task with a new download). */
    suspend fun unload() = mutex.withLock {
        unloadJob?.cancel()
        engine?.close()
        engine = null
    }

    private fun scheduleUnload() {
        unloadJob?.cancel()
        unloadJob = scope.launch {
            delay(3 * 60_000L)
            mutex.withLock {
                engine?.close()
                engine = null
            }
        }
    }

    /** Gemma chat template. Change if you switch to a model family with a different template. */
    private fun chat(user: String) =
        "<start_of_turn>user\n$user<end_of_turn>\n<start_of_turn>model\n"
}
