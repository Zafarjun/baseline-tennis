package com.baseline.coach.record

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.view.Surface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.*
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import com.baseline.coach.core.Pose
import com.baseline.coach.core.Pt
import java.util.concurrent.atomic.AtomicBoolean

/** Back camera wired to three outputs: preview, video encoder and a small stream for pose detection. */
class CameraSession(ctx: Context, private val preview: Surface, private val encoder: Surface, displayDegrees: Int,
                    private val onPose: (Pose) -> Unit, private val onError: (String) -> Unit) {
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val mgr = ctx.getSystemService(CameraManager::class.java)
    private val id = backCamera(mgr)
    private val chars = mgr.getCameraCharacteristics(id)
    private val rotation = rotationFor(ctx, displayDegrees)
    private val detector = PoseDetection.getClient(PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.STREAM_MODE).build())
    private val busy = AtomicBoolean(false)
    private val reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 3)
    private var device: CameraDevice? = null
    @Volatile private var closed = false
    private var lastPose = 0L

    @SuppressLint("MissingPermission")
    fun open() {
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            val now = System.nanoTime() / 1_000_000
            // About 12 poses a second is enough to see a stroke and keeps the phone cool.
            if (closed || now - lastPose < 80 || !busy.compareAndSet(false, true)) { img.close(); return@setOnImageAvailableListener }
            lastPose = now
            val w = if (rotation % 180 == 0) img.width else img.height
            val h = if (rotation % 180 == 0) img.height else img.width
            detector.process(InputImage.fromMediaImage(img, rotation))
                .addOnSuccessListener { p -> if (!closed) convert(p, now, w, h)?.let(onPose) }
                .addOnCompleteListener { img.close(); busy.set(false) }
        }, handler)
        mgr.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) { device = d; if (closed) d.close() else start(d) }
            override fun onDisconnected(d: CameraDevice) { d.close(); if (!closed) onError("Another app took the camera") }
            override fun onError(d: CameraDevice, e: Int) { d.close(); if (!closed) onError("Camera error $e") }
        }, handler)
    }

    @Suppress("DEPRECATION")
    private fun start(d: CameraDevice) {
        val outs = listOf(preview, encoder, reader.surface)
        d.createCaptureSession(outs, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (closed) return
                val req = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                    outs.forEach { addTarget(it) }
                    val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                    ranges?.filter { it.upper == 30 }?.maxByOrNull { it.lower }?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                }
                runCatching { s.setRepeatingRequest(req.build(), null, handler) }.onFailure { onError("Camera could not start") }
            }
            override fun onConfigureFailed(s: CameraCaptureSession) { onError("This phone can't record at this quality") }
        }, handler)
    }

    private fun convert(p: com.google.mlkit.vision.pose.Pose, t: Long, w: Int, h: Int): Pose? {
        if (p.allPoseLandmarks.isEmpty()) return null
        // Same joint order as the COCO model used by the desktop engine.
        val ids = intArrayOf(PoseLandmark.NOSE, PoseLandmark.LEFT_EYE, PoseLandmark.RIGHT_EYE, PoseLandmark.LEFT_EAR, PoseLandmark.RIGHT_EAR,
            PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER, PoseLandmark.LEFT_ELBOW, PoseLandmark.RIGHT_ELBOW, PoseLandmark.LEFT_WRIST, PoseLandmark.RIGHT_WRIST,
            PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP, PoseLandmark.LEFT_KNEE, PoseLandmark.RIGHT_KNEE, PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE)
        // Heights are the unit for both axes, so angles and distances are not stretched.
        return Pose(t, ids.map { i -> p.getPoseLandmark(i)!!.let { Pt(it.position.x / h, it.position.y / h, it.inFrameLikelihood) } }, w.toFloat() / h)
    }

    fun close() {
        closed = true
        runCatching { device?.close() }
        handler.post { reader.close(); detector.close(); thread.quitSafely() }
    }

    companion object {
        private fun backCamera(m: CameraManager) = m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
            ?: m.cameraIdList.firstOrNull() ?: error("No camera found")

        /** Clockwise turn that makes the picture upright for how the phone is being held. */
        fun rotationFor(ctx: Context, displayDegrees: Int): Int {
            val m = ctx.getSystemService(CameraManager::class.java)
            return ((m.getCameraCharacteristics(backCamera(m)).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) - displayDegrees + 360) % 360
        }
    }
}
