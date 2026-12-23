package com.skynet.jarvis.gestures

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.concurrent.Executors

/**
 * Front camera → MediaPipe Hand Landmarker (21 points) → callback.
 * Battery saver: ~5 fps while no hand is visible, full rate once a hand appears.
 * Debug mode passes a [preview] surface to also show the camera feed (4:3, same as analysis,
 * so the landmark overlay lines up).
 */
class HandTracker(
    private val ctx: Context,
    private val owner: LifecycleOwner,
    private val preview: Preview.SurfaceProvider? = null,
    private val throttleIdle: Boolean = true,
    private val onHand: (List<P>?, Long) -> Unit,
) {
    private val exec = Executors.newSingleThreadExecutor()
    private var landmarker: HandLandmarker? = null
    private var provider: ProcessCameraProvider? = null
    private var frame = 0L
    @Volatile private var lastHandAt = 0L
    @Volatile var fps = 0f
        private set
    private var fpsWindowStart = 0L
    private var fpsFrames = 0

    private fun build(delegate: Delegate) = HandLandmarker.createFromOptions(
        ctx,
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(
                BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(delegate).build()
            )
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.6f)
            .setMinHandPresenceConfidence(0.6f)
            .setMinTrackingConfidence(0.5f)
            .build()
    )

    /** @return false if the hand model couldn't be loaded. */
    fun start(): Boolean {
        landmarker = runCatching { build(Delegate.GPU) }
            .recoverCatching { Log.w("Skynet", "GPU delegate failed, using CPU", it); build(Delegate.CPU) }
            .getOrElse { Log.e("Skynet", "hand landmarker unavailable", it); return false }

        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val p = future.get().also { provider = it }
            val fourByThree = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(fourByThree)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(exec, ::analyze)
            p.unbindAll()
            if (preview != null) {
                val pv = Preview.Builder().setResolutionSelector(fourByThree).build().also { it.setSurfaceProvider(preview) }
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, pv, analysis)
            } else {
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            }
        }, ContextCompat.getMainExecutor(ctx))
        return true
    }

    private fun analyze(img: ImageProxy) {
        img.use {
            val lm = landmarker ?: return
            frame++
            val now = SystemClock.uptimeMillis()
            val idle = now - lastHandAt > 2000
            if (throttleIdle && idle && frame % 6 != 0L) return // ~5 fps scan while idle

            val bitmap = img.toBitmap()
            val opts = ImageProcessingOptions.builder().setRotationDegrees(img.imageInfo.rotationDegrees).build()
            val result = runCatching { lm.detectForVideo(BitmapImageBuilder(bitmap).build(), opts, now) }.getOrNull()
            val hand = result?.landmarks()?.firstOrNull()?.map { P(it.x(), it.y(), it.z()) }
            if (hand != null) lastHandAt = now

            fpsFrames++
            if (now - fpsWindowStart >= 1000) {
                fps = fpsFrames * 1000f / (now - fpsWindowStart).coerceAtLeast(1)
                fpsFrames = 0; fpsWindowStart = now
            }
            onHand(hand, now)
        }
    }

    fun lastHandSeenAt() = lastHandAt

    /** Call on the main thread. */
    fun close() {
        runCatching { provider?.unbindAll() }
        exec.execute {
            landmarker?.close()
            landmarker = null
        }
        exec.shutdown()
    }
}
