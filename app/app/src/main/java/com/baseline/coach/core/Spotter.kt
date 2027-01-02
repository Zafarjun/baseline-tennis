package com.baseline.coach.core

import java.nio.ByteBuffer
import kotlin.math.*

/** A square part of the upright picture, in picture heights. With a [side] of 0 it is the whole picture. */
data class Window(val x: Float, val y: Float, val side: Float) { companion object { val WHOLE = Window(0f, 0f, 0f) } }

/**
 * Decides which part of the picture to search for the player nearest the camera. The pose finder shrinks whatever it is given, and through a wide
 * lens a player in the whole picture ends up too small to find. So it is shown a square around the player that follows them, and while nobody is
 * followed, one part of the court after the other. Now and then it also glances elsewhere, because the one being followed may be a partner at the net.
 */
class Spotter(private val aspect: Float) {
    /** One picture's task: where to look, and whether this is a [glance] at a new place instead of following someone. */
    class Look(val window: Window, val glance: Boolean)

    private val places: List<Window> = min(WIDTH, aspect).let { side -> val n = ceil((aspect - .1f) / (side * .86f)).toInt().coerceAtLeast(1)
        List(n) { i -> Window(if (n == 1) (aspect - side) / 2 else .03f + (aspect - side - .06f) * i / (n - 1), 1 - side - .05f, side) } + Window.WHOLE }
    private var at: Window? = null; private var last: Pose? = null; private var missed = 0; private var place = 0; private var n = 0

    fun next(): Look {
        val w = at ?: return Look(places[place++ % places.size], true)
        return if (++n % GLANCE == 0 && last!!.length < CLOSE) Look(places[place++ % places.size], true) else Look(w, false)
    }

    /** Hands back what was found there. Returns the pose if it is the player being followed. */
    fun take(l: Look, p: Pose?): Pose? {
        val q = p?.takeIf { it.length >= Pose.MIN_LENGTH && min(it.shoulders.p, it.hips.p) >= .5f }; val old = last
        if (l.glance) {
            if (q == null) return null
            if (old != null && !PlayDetector.same(old, q)) { if (q.footY < old.footY + .05f || q.length < old.length * 1.25f) return null; at = null }
        } else if (q == null) { if (++missed >= 3) { at = null; last = null }; return null }
        missed = 0; last = q; follow(q!!); return q
    }

    private fun follow(p: Pose) {
        val side = (p.length * 2.8f).coerceAtLeast(.42f); val x = p.hips.x; val y = p.hips.y - p.length * .1f; val w = at
        // The square stays put while it still fits, because every move makes the pose finder start afresh.
        if (w != null && (if (w.side == 0f) side > .85f else side / w.side in .7f..1.4f && (abs(x - w.x - w.side / 2) < w.side * .2f || w.x <= 0f || w.x >= aspect - w.side) && (abs(y - w.y - w.side / 2) < w.side * .2f || w.y <= 0f || w.y >= 1 - w.side))) return
        at = if (side > min(1f, aspect)) Window.WHOLE else Window((x - side / 2).coerceIn(0f, aspect - side), (y - side / 2).coerceIn(0f, 1 - side), side)
    }

    companion object {
        private const val WIDTH = .62f; private const val GLANCE = 9; private const val CLOSE = .24f

        /**
         * Cuts [side] x [side] pixels at [x], [y] of the upright picture out of a camera picture of [w] x [h], as NV21. The camera picture has to be turned
         * clockwise by [turn] degrees to be upright, and so does the part that is returned. All numbers are even.
         */
        fun cut(ys: ByteBuffer, yRow: Int, us: ByteBuffer, vs: ByteBuffer, uvRow: Int, uvStep: Int, w: Int, h: Int, turn: Int, x: Int, y: Int, side: Int): ByteArray {
            val (l, t) = when (turn) { 90 -> y to h - x - side; 180 -> w - x - side to h - y - side; 270 -> w - y - side to x; else -> x to y }
            val out = ByteArray(side * side * 3 / 2); val b = ys.duplicate()
            for (r in 0 until side) { b.position((t + r) * yRow + l); b.get(out, r * side, side) }
            var o = side * side
            for (r in 0 until side / 2) { var i = (t / 2 + r) * uvRow + l / 2 * uvStep; for (c in 0 until side / 2) { out[o++] = vs.get(i); out[o++] = us.get(i); i += uvStep } }
            return out
        }
    }
}
