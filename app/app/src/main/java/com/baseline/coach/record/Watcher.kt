package com.baseline.coach.record

import android.media.Image
import com.baseline.coach.core.Pose
import com.baseline.coach.core.Pt
import com.baseline.coach.core.Spotter
import com.baseline.coach.core.Window
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import kotlin.math.roundToInt

/** Finds the player nearest the camera in one picture after another, both while filming and afterwards. Use from one thread at a time. */
class Watcher : AutoCloseable {
    private fun finder(mode: Int) = PoseDetection.getClient(PoseDetectorOptions.Builder().setDetectorMode(mode).build())
    private val follow = finder(PoseDetectorOptions.STREAM_MODE)
    private val glance = finder(PoseDetectorOptions.SINGLE_IMAGE_MODE)
    private var spotter: Spotter? = null; private var aspect = 0f
    /** Pictures in a row that could not be searched. If parts of pictures do not work on a phone, whole ones will have to do. */
    private var failed = 0

    /** One picture being searched. Hand it back to [take] with the answer. */
    class Job(val task: Task<com.google.mlkit.vision.pose.Pose>, val look: Spotter.Look, val w: Int, val h: Int, val x: Int, val y: Int, val by: Spotter)

    /** Starts searching [img], which has to be turned clockwise by [turn] to be upright. */
    fun look(img: Image, turn: Int): Job {
        val up = turn % 180 == 0; val w = if (up) img.width else img.height; val h = if (up) img.height else img.width; val a = w.toFloat() / h
        val s = spotter?.takeIf { a == aspect } ?: Spotter(a).also { spotter = it; aspect = a }; val l = if (failed >= 3) Spotter.Look(Window.WHOLE, false) else s.next(); val q = l.window; val f = if (l.glance) glance else follow
        // The finder only takes sizes that divide by four.
        val side = ((q.side * h / 16).roundToInt() * 16).coerceAtMost(minOf(w, h) / 16 * 16); if (side == 0) return Job(f.process(InputImage.fromMediaImage(img, turn)), l, w, h, 0, 0, s)
        val x = ((q.x * h).toInt() / 2 * 2).coerceIn(0, (w - side) / 2 * 2); val y = ((q.y * h).toInt() / 2 * 2).coerceIn(0, (h - side) / 2 * 2); val p = img.planes
        val part = Spotter.cut(p[0].buffer, p[0].rowStride, p[1].buffer, p[2].buffer, p[1].rowStride, p[1].pixelStride, img.width, img.height, turn, x, y, side)
        return Job(f.process(InputImage.fromByteArray(part, side, side, turn, InputImage.IMAGE_FORMAT_NV21)), l, w, h, x, y, s)
    }

    /** The player, if they were found in this picture. Without an answer, because the search failed, give null. */
    fun take(j: Job, p: com.google.mlkit.vision.pose.Pose?, tMs: Long): Pose? { if (p != null) { if (failed < 3) failed = 0 } else if (++failed == 3) android.util.Log.w("Baseline", "Searching whole pictures from now on", j.task.exception); return j.by.take(j.look, p?.let { convert(it, tMs, j) }) }

    private fun convert(p: com.google.mlkit.vision.pose.Pose, t: Long, j: Job): Pose? {
        if (p.allPoseLandmarks.isEmpty()) return null
        // Heights are the unit for both axes, so angles and distances are not stretched.
        return Pose(t, JOINTS.map { i -> p.getPoseLandmark(i)!!.let { Pt((it.position.x + j.x) / j.h, (it.position.y + j.y) / j.h, it.inFrameLikelihood) } }, j.w.toFloat() / j.h)
    }

    override fun close() { follow.close(); glance.close() }

    private companion object {
        // Same joint order as the COCO model used by the desktop engine.
        val JOINTS = intArrayOf(PoseLandmark.NOSE, PoseLandmark.LEFT_EYE, PoseLandmark.RIGHT_EYE, PoseLandmark.LEFT_EAR, PoseLandmark.RIGHT_EAR,
            PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER, PoseLandmark.LEFT_ELBOW, PoseLandmark.RIGHT_ELBOW, PoseLandmark.LEFT_WRIST, PoseLandmark.RIGHT_WRIST,
            PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP, PoseLandmark.LEFT_KNEE, PoseLandmark.RIGHT_KNEE, PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE)
    }
}
