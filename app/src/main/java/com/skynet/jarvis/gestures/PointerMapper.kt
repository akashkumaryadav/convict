/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

/**
 * Air cursor (FR-34): a camera-normalised point (already upright, see [HandTracker.upright]) →
 * screen pixels; results in [x]/[y] (no allocation in portrait).
 *
 * 1. Mirror: the raw front camera sees you mirrored, so your hand moving to YOUR right moves the
 *    pointer right ([mirrored] = true flips x, the same switch as the gesture direction setting).
 * 2. Inner active box: only [box] (in your mirrored view) maps to the whole screen, so the corners
 *    are reachable without your fingertip leaving the camera's view (everything outside clamps).
 * 3. Edge gain: inside the box, `f(c) = c·(1 + g·c²)/(1 + g)` on the centred coordinate c ∈ [-1, 1]
 *    — slower (more precise) near the middle, faster towards the edges, still monotonic and
 *    exactly reaching ±1 at the box edge.
 * 4. Rotation: [rotationDeg] is how far the display turned since the camera frame was made upright
 *    (0 in portrait); the unit square is turned back with [HandTracker.upright].
 */
class PointerMapper(
    val screenW: Int,
    val screenH: Int,
    private val mirrored: Boolean = true,
    private val rotationDeg: Int = 0,
    private val box: Box = DEFAULT_BOX,
    private val edgeGain: Float = EDGE_GAIN,
) {
    /** Part of the (upright, unmirrored-for-you) camera frame that spans the screen. */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    var x = 0f; private set
    var y = 0f; private set

    /** Maps a camera-normalised point into [x]/[y]. */
    fun map(cx: Float, cy: Float) {
        val s = axis(if (mirrored) 1f - cx else cx, box.left, box.right)
        val t = axis(cy, box.top, box.bottom)
        // Turn the portrait-upright unit square by the inverse of the display's turn, with the tracker's transform.
        val turn = (360 - ((rotationDeg % 360) + 360) % 360) % 360
        if (turn == 0) { x = s * (screenW - 1); y = t * (screenH - 1); return }
        val r = HandTracker.upright(s, t, 0f, turn)
        x = r.x * (screenW - 1)
        y = r.y * (screenH - 1)
    }

    /** Box-normalise one axis, apply the edge gain, clamp to 0..1. */
    private fun axis(p: Float, lo: Float, hi: Float): Float {
        val s = ((p - lo) / (hi - lo)).coerceIn(0f, 1f)
        val c = 2f * s - 1f
        val g = c * (1f + edgeGain * c * c) / (1f + edgeGain)
        return ((g + 1f) / 2f).coerceIn(0f, 1f)
    }

    companion object {
        /** Your fingertip rarely reaches the frame's edges; the hand sits a little low in a selfie view. */
        val DEFAULT_BOX = Box(0.22f, 0.18f, 0.78f, 0.72f)
        const val EDGE_GAIN = 0.6f
    }
}
