package com.baseline.coach.core

/** One shot by the player the report is about: how it was swung, and what the ball did if it was seen. */
class Hitting(val tMs: Long, val type: StrokeType, val ball: Ball?) {
    /** For example "Topspin forehand", or just "Forehand" when the ball could not be read. */
    val name get() = ball?.spin?.let { "${it.label} ${type.label.lowercase()}" } ?: type.label
    val kmh get() = ball?.kmh?.takeIf { it > 0 }
    val rpm get() = ball?.rpm?.takeIf { it > 0 && ball.spin != null }
    /** True for in, false for out, null if it was too close to say or not seen. */
    val good get() = ball?.takeIf { it.landed }?.let { if (it.good > .62f) true else if (it.good < .38f) false else null }
}

/** All shots of one kind together. Speeds are the middle one and the fastest. */
class Kind(val type: StrokeType, val count: Int, val kmh: Int?, val best: Int?, val rpm: Int?, val spins: Map<Spin, Int>, val good: Int, val called: Int)

object ShotLog {
    /** Whether player A, whom the report is about, is the one near the camera at a moment. */
    fun mine(s: Session): (Long) -> Boolean {
        if (!s.keepsScore) return { true }
        val away = s.rulings().filter { !it.aNear }.map { it.seen.clip }.toSet(); if (away.isEmpty()) return { true }
        return { t -> s.clipFor(t)?.startMs !in away }
    }

    /** The ball a swing sent off. The hand is fastest a little before the racket meets the ball, most of all on a serve. */
    private fun ball(h: Stroke, balls: List<Ball>) = balls.filter { h.tMs - it.tMs in -600L..450L && beside(h, it) }.minByOrNull { kotlin.math.abs(it.tMs - 150 - h.tMs) }

    /** False if the ball left from somewhere this player could not reach: a partner hit it. */
    private fun beside(h: Stroke, b: Ball) = h.look == null || b.at.isNaN() || kotlin.math.abs(b.at - h.x) < h.look[People.SIZE - 1] * 1.6f + .05f

    /**
     * The swings that hit a ball, by the player the report is about. An arm also moves fast when walking, pointing or passing a ball back, and
     * the start of a serve can look like a forehand. Where the ball was followed it settles both. Serves are kept without a ball, because
     * nothing else looks like one.
     */
    fun strokes(s: Session): List<Stroke> {
        val mine = mine(s); val near = s.balls.filter { it.near }; val followed = s.balls.mapNotNull { s.clipFor(it.tMs)?.startMs }.toSet()
        val taken = HashMap<Long, Stroke>(); val l = ArrayList<Stroke>(); val me = if (s.doubles) People.chosen(s) else null
        for (h in s.strokes) {
            if (if (me != null) h.tMs !in me else !mine(h.tMs)) continue
            val b = ball(h, near)
            if (b == null) { if (h.type == StrokeType.SERVE || s.clipFor(h.tMs)?.startMs !in followed) l.add(h); continue }
            val other = taken[b.tMs]; if (other != null) { if (other.speed >= h.speed) continue; l.remove(other) }
            val x = if (b.serve && h.type != StrokeType.SERVE && h.speed >= SERVING) h.copy(type = StrokeType.SERVE) else h
            taken[b.tMs] = x; l.add(x)
        }
        return l
    }
    /** Body lengths a second. A point can also begin with a gentle feed, which is a groundstroke. */
    private const val SERVING = 4f

    fun of(s: Session): List<Hitting> {
        val mine = mine(s); val balls = s.balls.filter { it.near }; val used = HashSet<Long>()
        val l = strokes(s).map { h -> Hitting(h.tMs, h.type, ball(h, balls)?.also { used.add(it.tMs) }) }
        // In doubles a serve without a seen swing could be anyone's.
        if (s.doubles && s.me != null) return l.sortedBy { it.tMs }
        return (l + balls.filter { it.serve && it.tMs !in used && mine(it.tMs) && l.none { h -> kotlin.math.abs(h.tMs - it.tMs) < 1500 } }.map { Hitting(it.tMs, StrokeType.SERVE, it) }).sortedBy { it.tMs }
    }

    fun kinds(l: List<Hitting>): List<Kind> = l.groupBy { it.type }.toSortedMap().map { (t, h) ->
        val v = h.mapNotNull { it.kmh }.sorted(); val r = h.mapNotNull { it.rpm }.sorted()
        Kind(t, h.size, v.getOrNull(v.size / 2), v.lastOrNull(), r.getOrNull(r.size / 2), h.mapNotNull { it.ball?.spin }.groupingBy { it }.eachCount(), h.count { it.good == true }, h.count { it.good != null })
    }
}
