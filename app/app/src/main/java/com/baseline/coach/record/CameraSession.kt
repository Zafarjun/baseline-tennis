package com.baseline.coach.record

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.hardware.camera2.params.MeteringRectangle
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.*
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import com.baseline.coach.core.Pose
import com.baseline.coach.core.Pt
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Back camera wired to three outputs: preview, video encoder and a small stream for pose detection.
 * [zoom] below 1 selects the ultra-wide lens on phones that have one.
 */
class CameraSession(ctx: Context, private val preview: Surface, private val encoder: Surface, displayDegrees: Int, private var zoom: Float, private var fps: Int,
                    private val onPose: (Pose) -> Unit, private val onError: (String) -> Unit) {
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val mgr = ctx.getSystemService(CameraManager::class.java)
    private val id = backCamera(mgr)
    private val chars = mgr.getCameraCharacteristics(id)
    private val rotation = rotationFor(ctx, displayDegrees)
    private val detector = PoseDetection.getClient(PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.STREAM_MODE).build())
    private val busy = AtomicBoolean(false)
    // Cameras often limit small pictures to 30 a second, and that would hold back the video too.
    private val reader = if (fps > 30) ImageReader.newInstance(1280, 720, ImageFormat.YUV_420_888, 3) else ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 3)
    private var device: CameraDevice? = null
    @Volatile private var closed = false
    private var lastPose = 0L
    private var session: CameraCaptureSession? = null
    private var showPreview = true
    /** Milliseconds between poses. Raised when the phone is hot. */
    @Volatile var poseEveryMs = 80L

    @SuppressLint("MissingPermission")
    fun open() {
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            val now = System.nanoTime() / 1_000_000
            // About 12 poses a second is enough to see a stroke and keeps the phone cool.
            if (closed || now - lastPose < poseEveryMs || !busy.compareAndSet(false, true)) { img.close(); return@setOnImageAvailableListener }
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
                session = s
                runCatching { request() }.onFailure { onError("Camera could not start") }
            }
            override fun onConfigureFailed(s: CameraCaptureSession) { onError("This phone can't record at this quality") }
        }, handler)
    }

    /** (Re)starts the stream with the current zoom, and without the preview while the screen is resting. */
    private fun request() {
        val d = device ?: return; val s = session ?: return
        val req = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            if (showPreview) addTarget(preview)
            addTarget(encoder); addTarget(reader.surface)
            chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.filter { it.upper == fps }?.maxByOrNull { it.lower }?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            if (Build.VERSION.SDK_INT >= 30) chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { set(CaptureRequest.CONTROL_ZOOM_RATIO, it.clamp(zoom)) }
            // A court is always metres away. Autofocus can jump to someone walking past and stay there, so it is not used
            // unless the lens cannot be set by distance.
            val nearest = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            val calibrated = chars.get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION) ?: 0
            if (nearest > 0f && calibrated != CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED) {
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                set(CaptureRequest.LENS_FOCUS_DISTANCE, chars.get(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE)?.takeIf { it > 0f } ?: 0.2f)
            } else set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            // Expose for the court, in the lower part of the picture, and not for bright lights or sky above it.
            if ((chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { a ->
                val top = if (rotation == 180) 0 else a.height() * 45 / 100
                set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(MeteringRectangle(a.width() / 10, top, a.width() * 8 / 10, a.height() * 45 / 100, MeteringRectangle.METERING_WEIGHT_MAX)))
            }
            // The phone stands still: stabilising would only crop the picture and use power.
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
            set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST)
            set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
        }
        s.setRepeatingRequest(req.build(), object : CameraCaptureSession.CaptureCallback() {
            private var n = 0; private var since = 0L
            override fun onCaptureCompleted(s: CameraCaptureSession, q: CaptureRequest, r: TotalCaptureResult) {
                if (n++ % 300 != 1) return
                // What the camera is really doing, for bug reports. No picture is logged.
                val t = System.nanoTime(); val rate = if (since > 0) 300e9 / (t - since) else 0.0; since = t
                Log.i("Baseline", "camera zoom %.1f lens %s focus %.2f exposure %.1f ms, %.1f frames a second".format(if (Build.VERSION.SDK_INT >= 30) r.get(CaptureResult.CONTROL_ZOOM_RATIO) ?: 1f else 1f,
                    r.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID), r.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f, (r.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0) / 1e6, rate))
            }
        }, handler)
    }

    fun setZoom(z: Float) = handler.post { zoom = z; if (!closed) runCatching { request() } }
    /** Drops to 30 frames a second to let a hot phone cool down. */
    fun setFps(f: Int) = handler.post { if (f != fps) { fps = f; if (!closed) runCatching { request() } } }
    fun setPreview(on: Boolean) = handler.post { if (on != showPreview) { showPreview = on; if (!closed) runCatching { request() } } }

    fun close() {
        closed = true
        runCatching { device?.close() }
        handler.post { reader.close(); detector.close(); thread.quitSafely() }
    }

    companion object {
        private fun backCamera(m: CameraManager) = m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
            ?: m.cameraIdList.firstOrNull() ?: error("No camera found")

        fun convert(p: com.google.mlkit.vision.pose.Pose, t: Long, w: Int, h: Int): Pose? {
            if (p.allPoseLandmarks.isEmpty()) return null
            // Same joint order as the COCO model used by the desktop engine.
            val ids = intArrayOf(PoseLandmark.NOSE, PoseLandmark.LEFT_EYE, PoseLandmark.RIGHT_EYE, PoseLandmark.LEFT_EAR, PoseLandmark.RIGHT_EAR,
                PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER, PoseLandmark.LEFT_ELBOW, PoseLandmark.RIGHT_ELBOW, PoseLandmark.LEFT_WRIST, PoseLandmark.RIGHT_WRIST,
                PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP, PoseLandmark.LEFT_KNEE, PoseLandmark.RIGHT_KNEE, PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE)
            // Heights are the unit for both axes, so angles and distances are not stretched.
            return Pose(t, ids.map { i -> p.getPoseLandmark(i)!!.let { Pt(it.position.x / h, it.position.y / h, it.inFrameLikelihood) } }, w.toFloat() / h)
        }

        /** The widest zoom this phone offers, for example 0.6 with an ultra-wide lens, or 1 without. */
        fun widest(ctx: Context): Float = runCatching {
            val m = ctx.getSystemService(CameraManager::class.java)
            if (Build.VERSION.SDK_INT >= 30) m.getCameraCharacteristics(backCamera(m)).get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.lower ?: 1f else 1f
        }.getOrDefault(1f).coerceAtMost(1f)

        /** Whether the back camera can film at 60 frames a second in this quality. */
        fun smooth(ctx: Context, q: com.baseline.coach.core.Quality): Boolean = runCatching {
            val c = ctx.getSystemService(CameraManager::class.java).let { it.getCameraCharacteristics(backCamera(it)) }
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            fun fast(d: Long) = d in 1..16_700_000
            c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)!!.any { it.lower == 60 && it.upper == 60 } &&
                fast(map.getOutputMinFrameDuration(android.media.MediaCodec::class.java, android.util.Size(q.width, q.height))) && fast(map.getOutputMinFrameDuration(ImageFormat.YUV_420_888, android.util.Size(1280, 720)))
        }.getOrDefault(false)

        /** Clockwise turn that makes the picture upright for how the phone is being held. */
        fun rotationFor(ctx: Context, displayDegrees: Int): Int {
            val m = ctx.getSystemService(CameraManager::class.java)
            return ((m.getCameraCharacteristics(backCamera(m)).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) - displayDegrees + 360) % 360
        }
    }
}
