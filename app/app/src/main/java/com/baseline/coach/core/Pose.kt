package com.baseline.coach.core

import kotlin.math.abs
import kotlin.math.hypot

/** A joint. x and y are in units of picture height. */
data class Pt(val x: Float, val y: Float, val p: Float)

/** The 17 COCO joints of the player nearest the camera. [aspect] is picture width / height. */
class Pose(val tMs: Long, val k: List<Pt>, val aspect: Float) {
    val shoulders get() = mid(5, 6)
    val hips get() = mid(11, 12)
    val footY get() = maxOf(k[15].y, k[16].y)
    /** Shoulder-to-ankle length, the yardstick for everything else. */
    val length get() = dist(shoulders, hips) + (dist(k[11], k[15]) + dist(k[12], k[16])) / 2
    val stance get() = abs(k[15].x - k[16].x)
    val shoulderWidth get() = abs(k[5].x - k[6].x)
    val minX get() = k.minOf { it.x }
    val maxX get() = k.maxOf { it.x }
    /** Below the bottom edge the tracker only guesses where the feet are, so nothing about the legs can be measured. */
    val feetSeen get() = footY < 0.985f
    /** Far enough from the edges, and big enough, to measure. */
    val usable get() = length > MIN_LENGTH && minX > 0.005f && maxX < aspect - 0.005f && feetSeen

    fun mid(a: Int, b: Int) = Pt((k[a].x + k[b].x) / 2, (k[a].y + k[b].y) / 2, minOf(k[a].p, k[b].p))

    companion object {
        /** Players on the far side are smaller than this and are ignored. */
        const val MIN_LENGTH = 0.06f
        fun dist(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)
    }
}
