/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.net

import com.skynet.jarvis.core.Redact

/**
 * The rules every network request must pass. Pure Kotlin so it's unit-tested.
 * Skynet only ever talks to these domains, only over HTTPS, and only to download models.
 */
object NetPolicy {
    val allowedDomains = listOf(
        "huggingface.co",           // Gemma models (+ cdn-lfs*.huggingface.co)
        "hf.co",                    // Hugging Face CDN redirects (cdn-lfs.hf.co, cas-bridge.xethub.hf.co)
        "alphacephei.com",          // Vosk wake-word model
        "storage.googleapis.com",   // MediaPipe models
    )

    /** Allowed as exactly these hosts (no subdomains): GitHub release downloads of the neural voices. */
    val allowedHosts = listOf(
        "github.com",                            // k2-fsa/sherpa-onnx "tts-models" release (Piper voices)
        "release-assets.githubusercontent.com",  // where GitHub redirects release downloads
        "objects.githubusercontent.com",         // older release-asset redirect host
    )

    /** Everything, for display. */
    val allAllowed get() = allowedDomains + allowedHosts

    fun isAllowed(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return allowedDomains.any { h == it || h.endsWith(".$it") } || h in allowedHosts
    }

    /** The Hugging Face token is only ever sent to huggingface.co itself — never to CDNs or anyone else. */
    fun sendsToken(host: String) = host.lowercase() == "huggingface.co"

    /** Strips query strings (CDN URLs carry signatures) so the log is safe to show/share: see [Redact.url]. */
    fun redact(url: String): String = Redact.url(url)
}
