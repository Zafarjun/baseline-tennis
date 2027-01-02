package com.baseline.coach.core

import kotlin.math.*

/** Everything seen and heard in one clip. Times are milliseconds from the start of the clip. */
class Sight(val court: Court?, val fps: Float, val flights: List<Flight>, val bodies: List<Body>, val hits: List<Hit>, val pixel: Double, val lengthMs: Long) {
    private val sides = java.util.IdentityHashMap<Body, Side?>()
    /**
     * Which end a player is at, or null for someone beside the court. Goes by where the feet are. When only the arms move, the box stops above
     * the feet and seems further away, so anyone as tall in the picture as a person at the net is near too.
     */
    fun side(b: Body): Side? = sides.getOrPut(b) {
        val c = court ?: return@getOrPut if (b.y2 - b.y1 > .2f) Side.NEAR else Side.FAR
        if (b.y2 > .96f || b.y2 - b.y1 > c.f * 1.75 / (Court.NET - c.y)) return@getOrPut Side.NEAR
        val g = c.ground((b.x1 + b.x2) / 2.0, b.y2.toDouble()) ?: return@getOrPut Side.FAR
        if (abs(g[0]) > 9) null else if (g[1] < Court.NET) Side.NEAR else Side.FAR
    }
    /** The player at one end who was closest to the ball at a moment: in doubles there are two. */
    fun hitter(at: Side, tMs: Long, within: Long, u: Float, v: Float): Body? = bodies.filter { abs(it.tMs - tMs) < within && side(it) == at }
        .minByOrNull { b -> hypot(max(0f, max(b.x1 - u, u - b.x2)), max(0f, max(b.y1 - v, v - b.y2))) / (b.y2 - b.y1).coerceAtLeast(.03f) - b.mass }
}

/**
 * Picks the ball in play out of everything that flew. There is one ball, so its flights follow each other, and where one
 * ends the next begins. Arms, shoes and balls on the next court do not make a long unbroken path.
 */
object BallPath {
    private class Node(val f: Flight, val worth: Double)

    /** [dull] holds flights that were looked at before and did not move like a ball in play. */
    fun pick(s: Sight, dull: Set<Flight> = emptySet()): List<Flight> {
        val k = s.fps / 30.0
        val byTime = s.bodies.groupBy { it.tMs }
        val n = s.flights.mapNotNull { f ->
            var len = 0.0; for (i in 1 until f.size) len += hypot((f.x[i] - f.x[i - 1]).toDouble(), (f.y[i] - f.y[i - 1]).toDouble())
            val frames = f.size / k; val pace = len / s.pixelsOf(1.0) / ((f.to - f.from) / 1000.0 * 30).coerceAtLeast(1.0)
            val net = hypot((f.x.last() - f.x[0]).toDouble(), (f.y.last() - f.y[0]).toDouble()).let { max(it, rise(f)) } / s.pixelsOf(1.0)
            if (net < 9 || !onCourt(s, f)) return@mapNotNull null
            // Spots on the outline of a player move with the player.
            val near = (0 until f.size).count { i -> byTime[f.t[i]]?.any { b -> f.x[i] in b.x1 - .012f..b.x2 + .012f && f.y[i] in b.y1 - .012f..b.y2 + .012f } == true }.toDouble() / f.size
            Node(f, (frames - 2.5) * (pace / 3.2).coerceIn(.08, 1.0) * (1 - .6 * near) * min(1.0, net / 24) * if (f in dull) .2 else 1.0)
        }.filter { it.worth > .25 }.sortedBy { it.f.from }
        if (n.isEmpty()) return emptyList()
        val best = DoubleArray(n.size); val back = IntArray(n.size) { -1 }
        for (j in n.indices) {
            best[j] = n[j].worth
            for (i in j - 1 downTo 0) {
                if (n[j].f.from - n[i].f.to < -70 || n[j].f.to <= n[i].f.to) continue
                val v = best[i] + n[j].worth - gap(s, n[i].f, n[j].f); if (v > best[j]) { best[j] = v; back[j] = i }
            }
        }
        var j = best.indices.maxByOrNull { best[it] }!!; val out = ArrayList<Flight>()
        while (j >= 0) { out.add(n[j].f); j = back[j] }
        return out.reversed()
    }

    private fun Sight.pixelsOf(n: Double) = n / 720

    /** How far the middle of a flight rises above the line between its ends. */
    private fun rise(f: Flight): Double { var m = 0.0; val t0 = f.from; val d = (f.to - t0).toDouble(); for (i in 0 until f.size) { val q = (f.t[i] - t0) / d; m = max(m, hypot(f.x[i] - (f.x[0] + q * (f.x.last() - f.x[0])), f.y[i] - (f.y[0] + q * (f.y.last() - f.y[0])))) }; return m }

    /** False for balls that can only belong to a neighbouring court: too far to the side however far away they are. */
    private fun onCourt(s: Sight, f: Flight): Boolean {
        val c = s.court ?: return true; val i = f.size / 2; val d = c.ray(f.x[i].toDouble(), f.y[i].toDouble())
        // Somewhere between the near fence and the far one, the line of sight must pass over this court or its edges.
        return (0..14).any { k -> val y = -3.0 + k * 2.2; val q = (y - c.y) / d[1]; q > 0 && abs(c.x + q * d[0]) < 8.2 && c.z + q * d[2] in -.6..13.0 }
    }

    /** What it costs to believe that the ball went from the end of one flight to the start of the next. */
    private fun gap(s: Sight, a: Flight, b: Flight): Double {
        val gap = (b.from - a.to) / 1000.0; var d = 9.0; if (gap > 1.4) return 13 + gap * .6   // too long ago for the ends to say anything
        for (q in 0..6) { val t = min(a.to, b.from) - 30 + q * (max(a.to, b.from) + 60 - min(a.to, b.from)) / 6.0; val p = near(a, t, true); val r = near(b, t, false); d = min(d, hypot(p[0] - r[0], p[1] - r[1])) }
        val apart = d / s.pixelsOf(1.0)
        // A short gap with the ends meeting is a bounce or a hit. A longer one may hide behind a player, or be above the picture.
        return min(1.0 + max(0.0, gap) * 9 + max(0.0, apart - 6) * .22, 13.0 + max(0.0, gap) * .6)
    }

    /** Where a flight was or would be at a time near one of its ends, from a curve through its last few places. */
    fun near(f: Flight, t: Double, end: Boolean): DoubleArray {
        val m = min(f.size, 7); val r = if (end) f.size - m until f.size else 0 until m; val t0 = if (end) f.to else f.from
        fun curve(v: FloatArray): Double {
            val a = Array(3) { DoubleArray(3) }; val g = DoubleArray(3)
            for (i in r) { val x = (f.t[i] - t0) / 100.0; val p = doubleArrayOf(1.0, x, x * x); for (c in 0..2) { g[c] += p[c] * v[i]; for (e in 0..2) a[c][e] += p[c] * p[e] } }
            a[2][2] += .02   // far outside the seen part, prefer a straight line
            val z = Solve.linear(a, g) ?: return v[if (end) v.size - 1 else 0].toDouble(); val x = (t - t0) / 100.0; return z[0] + z[1] * x + z[2] * x * x
        }
        return doubleArrayOf(curve(f.x), curve(f.y))
    }
}
