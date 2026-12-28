/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.vision

import com.skynet.jarvis.exec.Untrusted
import com.skynet.jarvis.os.ProtectedAppsHook
import com.skynet.jarvis.os.ScreenSnapshot
import com.skynet.jarvis.os.UiNode

/**
 * FR-38 (after Ferret-UI: look only at the region that matters): names interactive elements that have
 * no label at all, from a crop of just that element. Optional: [NoOp] unless a vision model is installed
 * and the owner turned it on.
 */
interface IconDescriber {
    val enabled: Boolean

    /** Node index ([UiNode.i]) → a short description, for the unlabelled [nodes] it could describe. */
    suspend fun describe(snap: ScreenSnapshot, nodes: List<UiNode>): Map<Int, String>

    object NoOp : IconDescriber {
        override val enabled = false
        override suspend fun describe(snap: ScreenSnapshot, nodes: List<UiNode>): Map<Int, String> = emptyMap()
    }
}

/** Port: pixels of the window in front. [T] = the image type (Bitmap on the phone). */
interface CropSource<T> {
    /** The window in front is FLAG_SECURE (or its pixels can't be read safely): no crops at all. */
    suspend fun secureWindow(): Boolean
    /** Just the [l],[t],[r],[b] region of the screen, or null. Never the full screen. */
    suspend fun crop(l: Int, t: Int, r: Int, b: Int): T?
    /** This screen is done: drop any frame held for cropping. */
    fun done() = Unit
}

/** Port: the on-device vision model (Gemma 3n through MediaPipe). */
interface VisionModel<T> {
    val available: Boolean
    suspend fun describe(crop: T): String?
}

/** The hard rules, pure so they are unit-tested. */
object VisionGate {
    /** A crop may cover at most this share of the screen ("never a full screenshot"). */
    const val MAX_CROP_FRACTION = 0.10
    const val MAX_LABEL = 24

    fun cropAllowed(n: UiNode, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        if (n.l < 0 || n.t < 0 || n.r > width || n.b > height) return false // wholly on screen only
        if (n.r - n.l < 8 || n.b - n.t < 8) return false
        return n.area <= width.toLong() * height * MAX_CROP_FRACTION
    }

    /** Gemma 3n (E2B / E4B) bundles take images in MediaPipe tasks-genai ≥ 0.10.24; Gemma 3 1B does not. */
    fun isVisionModel(name: String): Boolean = Regex("gemma[\\s_-]*3n", RegexOption.IGNORE_CASE).containsMatchIn(name)

    /** The model read app pixels: its words are untrusted, short, plain text only. */
    fun label(raw: String?): String? = Untrusted.replyText(raw, MAX_LABEL)?.takeIf { it.isNotBlank() }
}

/**
 * Crops each unlabelled element, asks the vision model what it is, caches the answer per app and element
 * (view id, else bounds). At most [MAX_PER_SCREEN] model calls per screen (each costs ~1 s on the phone).
 * Never runs on FLAG_SECURE windows or protected apps; never sends more than an element-sized crop.
 */
class CroppingIconDescriber<T>(
    private val source: CropSource<T>,
    private val model: VisionModel<T>,
    private val isProtected: (String) -> Boolean = ProtectedAppsHook::isProtected,
    private val isOn: () -> Boolean = { true },
) : IconDescriber {
    private val cache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > CACHE_SIZE
    }

    override val enabled: Boolean get() = isOn() && model.available

    override suspend fun describe(snap: ScreenSnapshot, nodes: List<UiNode>): Map<Int, String> {
        if (!enabled || nodes.isEmpty() || isProtected(snap.pkg)) return emptyMap()
        val allowed = nodes.filter { VisionGate.cropAllowed(it, snap.width, snap.height) }
        if (allowed.isEmpty()) return emptyMap()
        val out = HashMap<Int, String>()
        val todo = ArrayList<UiNode>()
        for (n in allowed) synchronized(cache) { cache[key(snap.pkg, n)] }?.let { out[n.i] = it } ?: todo.add(n)
        if (todo.isEmpty()) return out
        if (source.secureWindow()) return out
        try {
            for (n in todo.take(MAX_PER_SCREEN)) {
                val crop = source.crop(n.l, n.t, n.r, n.b) ?: continue
                val label = VisionGate.label(com.skynet.jarvis.os.AgentLoop.orNull { model.describe(crop) }) ?: continue
                synchronized(cache) { cache[key(snap.pkg, n)] = label }
                out[n.i] = label
            }
        } finally {
            source.done()
        }
        return out
    }

    private fun key(pkg: String, n: UiNode) = pkg + "|" + n.viewId.ifBlank { "${n.l},${n.t},${n.r},${n.b}" }

    companion object {
        const val MAX_PER_SCREEN = 3
        const val CACHE_SIZE = 256
    }
}
