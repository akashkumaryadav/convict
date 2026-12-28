// Copyright (c)  2024  Xiaomi Corporation
//
// Vendored from https://github.com/k2-fsa/sherpa-onnx (v1.13.8) sherpa-onnx/kotlin-api/Speaker.kt and
// OnlineStream.kt. Licensed under the Apache License, Version 2.0: https://www.apache.org/licenses/LICENSE-2.0
// Changes for Skynet: only the speaker-embedding extractor and the stream it needs (no SpeakerEmbeddingManager,
// no asset-manager helpers), and no System.loadLibrary() call: the engine is the downloaded, SHA-256-pinned
// libsherpa-onnx-jni.so that NeuralVoice.loadNative() loads (see models.ModelCatalog.voiceEngine).
// Field names/types and the native method signatures must stay exactly as upstream: the native library
// binds them by name via JNI (cross-checked against the JNI exports and class files of a sherpa-onnx AAR).
package com.k2fsa.sherpa.onnx

import android.content.res.AssetManager

data class SpeakerEmbeddingExtractorConfig(
    val model: String = "",
    var numThreads: Int = 1,
    var debug: Boolean = false,
    var provider: String = "cpu",
)

class OnlineStream(var ptr: Long = 0) {
    fun acceptWaveform(samples: FloatArray, sampleRate: Int) = acceptWaveform(ptr, samples, sampleRate)

    fun inputFinished() = inputFinished(ptr)

    protected fun finalize() {
        if (ptr != 0L) {
            delete(ptr)
            ptr = 0
        }
    }

    fun release() = finalize()

    private external fun acceptWaveform(ptr: Long, samples: FloatArray, sampleRate: Int)
    private external fun inputFinished(ptr: Long)
    private external fun delete(ptr: Long)
}

class SpeakerEmbeddingExtractor(
    assetManager: AssetManager? = null,
    config: SpeakerEmbeddingExtractorConfig,
) {
    private var ptr: Long

    init {
        ptr = if (assetManager != null) newFromAsset(assetManager, config) else newFromFile(config)
    }

    protected fun finalize() {
        if (ptr != 0L) {
            delete(ptr)
            ptr = 0
        }
    }

    fun release() = finalize()

    fun createStream(): OnlineStream = OnlineStream(createStream(ptr))

    fun isReady(stream: OnlineStream) = isReady(ptr, stream.ptr)

    fun compute(stream: OnlineStream) = compute(ptr, stream.ptr)

    fun dim() = dim(ptr)

    private external fun newFromAsset(assetManager: AssetManager, config: SpeakerEmbeddingExtractorConfig): Long
    private external fun newFromFile(config: SpeakerEmbeddingExtractorConfig): Long
    private external fun delete(ptr: Long)
    private external fun createStream(ptr: Long): Long
    private external fun isReady(ptr: Long, streamPtr: Long): Boolean
    private external fun compute(ptr: Long, streamPtr: Long): FloatArray
    private external fun dim(ptr: Long): Int
}
