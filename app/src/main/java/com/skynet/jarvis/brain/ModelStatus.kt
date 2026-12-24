/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.core.Lang
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * FR-12: what the on-device model is doing, as one [StateFlow] for the router's spoken reply, the
 * Setup / Debug screens and the assistant state pill. Written by [LlmBrain] (installed, loading,
 * loaded, load failed), [RuleCompiler] (timed out, no usable plan) and the model manager (installed).
 *
 * READY means "installed and usable" (it may still be loaded on demand); TIMED_OUT / NO_PLAN describe
 * the last attempt and stay visible until the next one. Pure Kotlin, JVM-tested.
 */
class ModelStatus {
    enum class Kind { MISSING, LOADING, READY, FAILED, TIMED_OUT, NO_PLAN }

    /** [detail] = the load error, or the model's unusable output for NO_PLAN. */
    data class Status(val kind: Kind, val detail: String? = null)

    private val state = MutableStateFlow(Status(Kind.MISSING))
    val flow: StateFlow<Status> = state.asStateFlow()
    val kind: Kind get() = state.value.kind

    /** The model file is (not) on the phone. Present only lifts MISSING; it never hides a load or the last result. */
    fun installed(present: Boolean) {
        if (!present) set(Kind.MISSING) else if (kind == Kind.MISSING) set(Kind.READY)
    }

    fun loading() = set(Kind.LOADING)
    fun loaded() = set(Kind.READY)
    fun loadFailed(message: String?) = set(Kind.FAILED, message?.take(120))

    /** Outcome of one rule compilation. A plan that arrived counts even if the time limit hit. */
    fun compiled(timedOut: Boolean, planned: Boolean, raw: String?) = when {
        planned -> set(Kind.READY)
        timedOut -> set(Kind.TIMED_OUT)
        else -> set(Kind.NO_PLAN, raw?.trim()?.take(120))
    }

    /** Waits up to [timeoutMs] for a load in progress to finish. False = still loading. */
    suspend fun awaitSettled(timeoutMs: Long): Boolean {
        if (kind != Kind.LOADING) return true
        return withTimeoutOrNull(timeoutMs) { state.first { it.kind != Kind.LOADING } } != null
    }

    /** The spoken reply when a request fell to the AI and it couldn't help; null when the model is fine. */
    fun reply(lang: String): String? {
        val d = state.value.detail
        return when (kind) {
            Kind.READY -> null
            Kind.MISSING -> Lang.t(lang,
                "The on-device model isn't installed, so I can only do simple commands. Add it in Setup.",
                "ऑन-डिवाइस मॉडल इंस्टॉल नहीं है, इसलिए मैं सिर्फ़ आसान कमांड कर सकता हूँ। इसे सेटअप में जोड़ें।")
            Kind.LOADING -> Lang.t(lang,
                "The on-device model is still loading — try again in a few seconds.",
                "ऑन-डिवाइस मॉडल अभी लोड हो रहा है — कुछ सेकंड में फिर कोशिश करें।")
            Kind.FAILED -> Lang.t(lang,
                "The on-device model couldn't load${d?.let { " ($it)" } ?: ""}. Try again, or reinstall it in Setup.",
                "ऑन-डिवाइस मॉडल लोड नहीं हो पाया। फिर कोशिश करें, या सेटअप में दोबारा इंस्टॉल करें।")
            Kind.TIMED_OUT -> Lang.t(lang,
                "The on-device model timed out on that. Try a shorter command.",
                "ऑन-डिवाइस मॉडल का समय ख़त्म हो गया। छोटी कमांड आज़माएँ।")
            Kind.NO_PLAN -> Lang.t(lang,
                "The on-device model couldn't turn that into a plan. Try saying it another way.",
                "ऑन-डिवाइस मॉडल उसे किसी योजना में नहीं बदल पाया। किसी और तरह कहकर देखें।")
        }
    }

    /** Short text for a status pill / Setup / Debug. */
    fun label(): String = when (kind) {
        Kind.MISSING -> "Model missing"
        Kind.LOADING -> "Model loading…"
        Kind.READY -> "Model ready"
        Kind.FAILED -> "Model failed to load" + (state.value.detail?.let { ": $it" } ?: "")
        Kind.TIMED_OUT -> "Model timed out (last request)"
        Kind.NO_PLAN -> "Model gave no usable plan (last request)"
    }

    private fun set(kind: Kind, detail: String? = null) { state.value = Status(kind, detail) }

    companion object {
        /** The app-wide instance (the Graph's LLM, compiler and model manager all write here). */
        val shared = ModelStatus()

        /** How long a command waits for a load already in progress before saying "still loading". */
        const val LOAD_WAIT_MS = 6_000L
    }
}
