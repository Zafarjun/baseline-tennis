package com.baseline.coach.core

import kotlin.math.max

/**
 * Decides when the ball is in play from two live signals: impacts heard by the microphone and the
 * near player's swing. A point opens on a real stroke (or a steady rally rhythm when the player is
 * out of view) and closes when nothing has happened for [Tuning.quietMs].
 */
class PlayDetector(private val listener: Listener, private val tune: Tuning = Tuning()) {
    /**
     * How patient to be. A high lob can take four seconds to come down, so closing sooner than that cuts points in half.
     * [preMs] and [tailMs] are kept either side of the ball; [chainMs] is how long other impacts can carry a point without a stroke.
     * Drop shots are quiet and hit with a slow swing, so once a point is on, a swing of [touch] with any impact counts,
     * and so does running at [run] body lengths a second.
     * A player who runs out of the picture during a point is usually chasing the ball, so filming goes on for [goneMs], or until they are back,
     * and impacts that are only heard keep the point going for [farMs].
     */
    class Tuning(val preMs: Long = 2500, val tailMs: Long = 3500, val quietMs: Long = 6000, val chainMs: Long = 4500, val touch: Float = 1.4f, val run: Float = 1.25f, val goneMs: Long = 5000, val farMs: Long = 9000)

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
    private val track = ArrayDeque<Pose>()
    private var last: Pose? = null
    private var liveFrom = -1L
    private var anchor = 0L       // last strong evidence
    private var until = 0L        // confirmed end of play
    private var lastEnd = Long.MIN_VALUE / 2
    private var movedAt = Long.MIN_VALUE / 2
    private var seenAt = Long.MIN_VALUE / 2     // when the player was last in the picture
    private var leftAt = Long.MIN_VALUE / 2     // when they ran out of it during a point
    val live get() = liveFrom >= 0

    fun onPose(p: Pose) {
        val q = last
        last = p
        if (p.length >= Pose.MIN_LENGTH) seenAt = p.tMs
        if (q == null || p.length < Pose.MIN_LENGTH) return
        val dt = (p.tMs - q.tMs) / 1000f
        if (dt <= 0f || dt > 0.3f) return
        if (!same(q, p)) { track.clear(); return }
        swings.addLast(Swing(p.tMs, swingSpeed(q, p, dt)))
        while (swings.isNotEmpty() && swings.first().t < p.tMs - 3000) swings.removeFirst()
        track.addLast(p); while (track.first().tMs < p.tMs - RUN_MS - 250) track.removeFirst()
        val from = track.lastOrNull { it.tMs <= p.tMs - RUN_MS } ?: return
        if (live && p.tMs - anchor < tune.chainMs && runSpeed(from, p) >= tune.run) extend(p.tMs)
    }

    fun onHit(h: Hit) { pending.addLast(h) }

    /** The phone itself moved: someone is setting it up or picking it up, so nothing heard or seen counts. */
    fun onMoved(tMs: Long) {
        movedAt = tMs; swings.clear(); track.clear(); pending.clear(); recent.clear()
        if (live) { val end = max(liveFrom, minOf(until, tMs - 300)); liveFrom = -1; lastEnd = end; listener.onEnd(end) }
    }

    /** Call a few times a second with the current time. */
    fun tick(now: Long) {
        // Wait a moment after each impact so the follow-through has been seen.
        while (pending.isNotEmpty() && pending.first().tMs <= now - SETTLE_MS) judge(pending.removeFirst())
        if (live && now - seenAt in GONE_MS..tune.goneMs) {
            if (leftAt != seenAt && seenAt > liveFrom && seenAt - anchor < tune.chainMs) leftAt = seenAt
            if (leftAt == seenAt && now + AFTER_MS > until) { until = now + AFTER_MS; listener.onConfirmed(until) }
        }
        if (live && now - max(anchor, until - tune.tailMs) > tune.quietMs && now >= until) {
            val end = until; liveFrom = -1; lastEnd = end; recent.clear(); listener.onEnd(end)
        }
    }

    fun finish(now: Long) { tick(now + SETTLE_MS); if (live) { val end = minOf(until, now); liveFrom = -1; listener.onEnd(end) } }

    private fun judge(h: Hit) {
        if (h.tMs - movedAt < HANDLED_MS) return
        recent.addLast(h); while (recent.first().tMs < h.tMs - 9000) recent.removeFirst()
        val near = swings.filter { it.t in h.tMs - 350..h.tMs + 350 }
        val stroke = h.level >= 10f && (near.maxOfOrNull { it.speed } ?: 0f) >= SWING
        val unseen = near.isEmpty()
        if (!live) {
            if (stroke || (unseen && rhythm(h))) {
                liveFrom = max(h.tMs - tune.preMs, lastEnd); anchor = h.tMs; until = h.tMs + tune.tailMs
                listener.onStart(liveFrom); listener.onConfirmed(until)
            }
            return
        }
        // Other impacts (the opponent, a bounce) extend a point but cannot keep it alive for long.
        val touch = (near.maxOfOrNull { it.speed } ?: 0f) >= tune.touch && h.tMs - anchor < tune.quietMs
        val chase = unseen && leftAt == seenAt && h.tMs - leftAt < tune.farMs && h.level >= 12f
        if (stroke || touch || chase || (unseen && h.level >= LOUD)) anchor = h.tMs
        if (stroke || touch || h.level >= 12f && h.tMs - anchor < tune.chainMs) extend(h.tMs)
    }

    private fun extend(t: Long) { if (t + tune.tailMs > until) { until = t + tune.tailMs; listener.onConfirmed(until) } }

    /** Three or more impacts spaced like a rally, at least one of them close by. */
    private fun rhythm(h: Hit): Boolean {
        val l = recent.filter { it.level >= 12f }
        if (h.level < 12f || l.size < 3 || l.none { it.level >= LOUD }) return false
        val gaps = l.takeLast(3).zipWithNext { a, b -> b.tMs - a.tMs }
        return gaps.all { it in 700..2800 }
    }

    companion object {
        const val SETTLE_MS = 450L; const val GONE_MS = 700L; const val AFTER_MS = 1500L; const val HANDLED_MS = 2500L
        const val SWING = 2.6f; const val LOUD = 17f; const val RUN_MS = 500L

        /** How fast the player covers ground, in body lengths a second. Moving up or down the picture is moving away or closer, which looks slower than it is. */
        fun runSpeed(a: Pose, b: Pose) = kotlin.math.hypot(b.hips.x - a.hips.x, (b.hips.y - a.hips.y) * 3) / ((a.length + b.length) / 2) / ((b.tMs - a.tMs) / 1000f)

        /** False if the tracker jumped to someone else, which would look like a very fast swing. */
        fun same(a: Pose, b: Pose) = kotlin.math.hypot(b.hips.x - a.hips.x, b.hips.y - a.hips.y) < max(a.length, b.length) * (.4f + 4 * ((b.tMs - a.tMs) / 1000f).coerceIn(0f, .3f)) && b.length / a.length in .55f..1.8f

        /** Fastest wrist, relative to the shoulders, in body lengths per second. */
        fun swingSpeed(a: Pose, b: Pose, dt: Float): Float {
            val len = (a.length + b.length) / 2
            fun v(i: Int) = Pose.dist(Pt(b.k[i].x - b.shoulders.x, b.k[i].y - b.shoulders.y, 1f), Pt(a.k[i].x - a.shoulders.x, a.k[i].y - a.shoulders.y, 1f)) / len / dt
            return max(v(9), v(10))
        }
    }
}
