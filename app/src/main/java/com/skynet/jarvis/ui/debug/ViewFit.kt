/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.debug

/**
 * FR-42: the geometry the hand views compute every frame, pulled out of onDraw so it is pure,
 * allocation-free (results go into caller-owned arrays) and JVM-tested in ViewFitTest.
 */
object ViewFit {
    // letterbox() slots
    const val X = 0; const val Y = 1; const val W = 2; const val H = 3
    // fitMirrored() slots
    const val SCALE = 0; const val OX = 1; const val OY = 2

    /** An image of [aspect] (w / h) fitted (FIT_CENTER) into a [w]×[h] view → x, y, width, height. */
    fun letterbox(w: Float, h: Float, aspect: Float, out: FloatArray) {
        val iw: Float; val ih: Float
        if (w / h > aspect) { ih = h; iw = h * aspect } else { iw = w; ih = w / aspect }
        out[X] = (w - iw) / 2; out[Y] = (h - ih) / 2; out[W] = iw; out[H] = ih
    }

    /** Scale + offsets that fit the box [minX]..[maxX] × [minY]..[maxY] into [w]×[h] with [pad], mirrored on x. */
    fun fitMirrored(minX: Float, maxX: Float, minY: Float, maxY: Float, w: Float, h: Float, pad: Float, out: FloatArray) {
        val s = minOf((w - 2 * pad) / maxOf(maxX - minX, 1e-3f), (h - 2 * pad) / maxOf(maxY - minY, 1e-3f))
        out[SCALE] = s
        out[OX] = w / 2 + (minX + maxX) / 2 * s // mirrored: x → −x
        out[OY] = h / 2 - (minY + maxY) / 2 * s
    }

    fun mx(fit: FloatArray, x: Float) = fit[OX] - x * fit[SCALE]
    fun my(fit: FloatArray, y: Float) = fit[OY] + y * fit[SCALE]
}
