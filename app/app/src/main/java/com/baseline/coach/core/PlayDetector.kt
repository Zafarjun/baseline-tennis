package com.baseline.coach.core

import kotlin.math.max

/**
 * Decides when the ball is in play from two live signals: impacts heard by the microphone and the
 * near player's swing. A point opens on a real stroke (or a steady rally rhythm when the player is
 * out of view) and closes when nothing has happened for [QUIET_MS].
 */
class PlayDetector(private val listener: Listener) {
    interface Listener {
        fun onStart(fromMs: Long)
        /** Play is confirmed up to [untilMs]; later footage is still undecided. */
        fun onConfirmed(untilMs: Long)
        fun onEnd(untilMs: Long)
    }

    private class Swing(val t: Long, val speed: Float)
    private val swings = ArrayDeque<Swing>()
    private val pending = ArrayDeque<Hit>()
    private val recent = ArrayDeque<Hit>()
    private var last: Pose? = null
    private var liveFrom = -1L
    private var anchor = 0L       // last strong evidence
    private var until = 0L        // confirmed end of play
    private var lastEnd = Long.MIN_VALUE / 2
    val live get() = liveFrom >= 0

    fun onPose(p: Pose) {
        val q = last
        last = p
        if (q == null || p.length < Pose.MIN_LENGTH) return
        val dt = (p.tMs - q.tMs) / 1000f
        if (dt <= 0f || dt > 0.3f) return
        swings.addLast(Swing(p.tMs, swingSpeed(q, p, dt)))
        while (swings.isNotEmpty() && swings.first().t < p.tMs - 3000) swings.removeFirst()
    }

    fun onHit(h: Hit) { pending.addLast(h) }

    /** Call a few times a second with the current time. */
    fun tick(now: Long) {
        // Wait a moment after each impact so the follow-through has been seen.
        while (pending.isNotEmpty() && pending.first().tMs <= now - SETTLE_MS) judge(pending.removeFirst())
        if (live && now - max(anchor, until - TAIL_MS) > QUIET_MS) {
            val end = until; liveFrom = -1; lastEnd = end; recent.clear(); listener.onEnd(end)
        }
    }

    fun finish(now: Long) { tick(now + SETTLE_MS); if (live) { val end = minOf(until, now); liveFrom = -1; listener.onEnd(end) } }

    private fun judge(h: Hit) {
        recent.addLast(h); while (recent.first().tMs < h.tMs - 9000) recent.removeFirst()
        val near = swings.filter { it.t in h.tMs - 350..h.tMs + 350 }
        val stroke = h.level >= 10f && (near.maxOfOrNull { it.speed } ?: 0f) >= SWING
        val unseen = near.isEmpty()
        if (!live) {
            if (stroke || (unseen && rhythm(h))) {
                liveFrom = max(h.tMs - PRE_MS, lastEnd); anchor = h.tMs; until = h.tMs + TAIL_MS
                listener.onStart(liveFrom); listener.onConfirmed(until)
            }
            return
        }
        // Other impacts (the opponent, a bounce) extend a point but cannot keep it alive for long.
        if (stroke || (unseen && h.level >= LOUD)) anchor = h.tMs
        if (stroke || h.level >= 12f && h.tMs - anchor < 4500) { until = max(until, h.tMs + TAIL_MS); listener.onConfirmed(until) }
    }

    /** Three or more impacts spaced like a rally, at least one of them close by. */
    private fun rhythm(h: Hit): Boolean {
        val l = recent.filter { it.level >= 12f }
        if (h.level < 12f || l.size < 3 || l.none { it.level >= LOUD }) return false
        val gaps = l.takeLast(3).zipWithNext { a, b -> b.tMs - a.tMs }
        return gaps.all { it in 700..2800 }
    }

    companion object {
        const val PRE_MS = 2500L; const val TAIL_MS = 1800L; const val QUIET_MS = 4200L; const val SETTLE_MS = 450L
        const val SWING = 2.6f; const val LOUD = 17f

        /** Fastest wrist, relative to the shoulders, in body lengths per second. */
        fun swingSpeed(a: Pose, b: Pose, dt: Float): Float {
            val len = (a.length + b.length) / 2
            fun v(i: Int) = Pose.dist(Pt(b.k[i].x - b.shoulders.x, b.k[i].y - b.shoulders.y, 1f), Pt(a.k[i].x - a.shoulders.x, a.k[i].y - a.shoulders.y, 1f)) / len / dt
            return max(v(9), v(10))
        }
    }
}
