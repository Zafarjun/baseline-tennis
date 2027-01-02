package com.baseline.coach.core

import kotlin.math.*

enum class Side { NEAR, FAR; val other get() = if (this == NEAR) FAR else NEAR }

/** Where and when the ball touched the ground. [sdY] is how sure the length is, in metres: far from the camera it is hard to see. */
class Bounce(val tMs: Long, val x: Double, val y: Double, val sdX: Double, val sdY: Double)

/** One hit and what the ball did next. Times are milliseconds from the start of the clip. */
class Shot(val by: Side, val tMs: Long, val bounce: Bounce?, val arcs: List<Arc>, val bounces: List<Bounce>, val sound: Float, val endMs: Long, val serve: Boolean,
           /** The moment the racket was heard, or null. More exact than [tMs], because the ball is often first seen well after the hit. */
           val struckMs: Long? = null) { var inPlay = .5 }

/**
 * Reads the ball's path as tennis. Every flight is going away or coming back, before or after its bounce, or has nothing
 * to do with play. Only some orders are possible, so the best legal reading of the whole clip corrects flights that are unclear alone.
 */
class Rally(val s: Sight) {
    /** Away or coming, before or after a bounce, or not in play. */
    private enum class St(val side: Side?, val late: Boolean, val serve: Boolean = false) {
        A0(Side.NEAR, false), A1(Side.NEAR, true), C0(Side.FAR, false), C1(Side.FAR, true), SN(Side.NEAR, false, true), SF(Side.FAR, false, true), X(null, false) }

    class Join(val tMs: Long, val u: Double, val v: Double, val gapMs: Long, val apart: Double, val fall: Double, val rise: Double)
    var path = BallPath.pick(s); private set
    val shots = ArrayList<Shot>()
    val labels = ArrayList<String>()

    private var joins = emptyList<Join>()
    private val fits = java.util.IdentityHashMap<Flight, List<Arc?>>()
    private val bodiesAt = s.bodies.sortedBy { it.tMs }

    init { if (path.isNotEmpty() && s.court != null) {
        // Shoes and arms can outshine a ball. Look again without whatever turned out not to be play, and keep the fullest reading.
        val dull = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Flight, Boolean>()); var best: Reading? = null
        for (round in 0..2) {
            joins = path.zipWithNext { a, b -> join(a, b) }; val r = read(s.court); if (best == null || r.worth > best.worth) best = r
            val out = path.filterIndexed { i, _ -> r.seq[i] == St.X }.filter { it !in dull }; if (out.isEmpty()) break
            dull.addAll(out); val next = BallPath.pick(s, dull); if (next == path || next.isEmpty()) break; path = next
        }
        path = best!!.path; joins = path.zipWithNext { a, b -> join(a, b) }; best.seq.forEach { labels.add(it.name) }; gather(s.court, best.seq, path.map { fits[it]!! })
    } }

    private class Reading(val path: List<Flight>, val seq: List<St>, val worth: Double)

    private fun join(a: Flight, b: Flight): Join {
        val lo = min(a.to, b.from) - 40.0; val hi = max(a.to, b.from) + 40.0; var best = 9.0; var bt = (lo + hi) / 2; var bu = 0.0; var bv = 0.0
        for (i in 0..16) { val t = lo + (hi - lo) * i / 16; val p = BallPath.near(a, t, true); val q = BallPath.near(b, t, false); val d = hypot(p[0] - q[0], p[1] - q[1]); if (d < best) { best = d; bt = t; bu = (p[0] + q[0]) / 2; bv = (p[1] + q[1]) / 2 } }
        fun speed(f: Flight, t: Double, end: Boolean) = (BallPath.near(f, t + 15, end)[1] - BallPath.near(f, t - 15, end)[1]) / .030
        return Join(bt.toLong(), bu, bv, b.from - a.to, best, speed(a, a.to.toDouble(), true), speed(b, b.from.toDouble(), false))
    }

    private fun sound(t: Long, far: Boolean): Float { val late = if (far) 75L else 15L; return s.hits.filter { it.tMs - t in late - 75..late + 75 }.maxOfOrNull { it.level } ?: 0f }

    /** Distance, in picture heights, from a place to the nearest moving body of the kind that could hit the ball there. */
    private fun reach(c: Court, j: Join, near: Boolean): Double {
        var best = 1.0
        for (b in bodiesAt) { if (abs(b.tMs - j.tMs) > 120) continue; val tall = b.y2 - b.y1; if (s.side(b) != if (near) Side.NEAR else Side.FAR) continue
            val dx = max(0.0, max(b.x1 - j.u, j.u - b.x2)); val dy = max(0.0, max(b.y1 - j.v, j.v - b.y2)); best = min(best, hypot(dx, dy) / tall.coerceAtLeast((.068 * c.f).toFloat())) }
        return best
    }

    private fun read(c: Court): Reading {
        val n = path.size; val st = St.entries
        val fit = path.map { f -> fits.getOrPut(f) { val t = DoubleArray(f.size) { f.t[it] / 1000.0 }; val u = DoubleArray(f.size) { f.x[it].toDouble() }; val v = DoubleArray(f.size) { f.y[it].toDouble() }
            st.map { if (it == St.X) null else Arc.fit(c, t, u, v, 1.0 / 720, guess = GUESS[it.ordinal]) } } }
        fun own(i: Int, q: St): Double {
            val f = path[i]; var len = 0.0; for (k in 1 until f.size) len += hypot((f.x[k] - f.x[k - 1]).toDouble(), (f.y[k] - f.y[k - 1]).toDouble())
            val pace = len * 720 / ((f.to - f.from) / 33.3).coerceAtLeast(1.0)
            // Something slow is probably not the ball; something long and quick probably is.
            return if (q == St.X) 2.0 + min(f.size, 24) * .45 * (pace / 4).coerceIn(.15, 1.0) else min((fit[i][q.ordinal]?.let { it.cost + strays(it) }) ?: 60.0, 60.0)
        }
        val cost = Array(n) { DoubleArray(St.entries.size) { 1e9 } }; val back = Array(n) { IntArray(St.entries.size) { -1 } }
        for (q in st) cost[0][q.ordinal] = own(0, q) + if (q == St.X) 0.0 else if (q.serve) .5 else 2.0
        for (i in 1 until n) for (q in st) { val e = own(i, q)
            for (r in st) { val w = cost[i - 1][r.ordinal] + move(c, joins[i - 1], r, q, fit[i - 1][r.ordinal], fit[i][q.ordinal]) + e; if (w < cost[i][q.ordinal]) { cost[i][q.ordinal] = w; back[i][q.ordinal] = r.ordinal } } }
        val seq = IntArray(n); seq[n - 1] = cost[n - 1].indices.minByOrNull { cost[n - 1][it] }!!; for (i in n - 1 downTo 1) seq[i - 1] = back[i][seq[i]]
        // How much better the whole reading is than calling everything "not play".
        return Reading(path, seq.map { st[it] }, (0 until n).sumOf { own(it, St.X) } - cost[n - 1][seq[n - 1]])
    }

    /** Balls from the next court fly just as well, but far to one side. Wide balls of this court do not go that far. */
    private fun strays(a: Arc): Double { val x = a.at((a.from + a.to) / 2)[0]; return min(max(0.0, abs(x) - ASIDE) * STRAY, 40.0) }

    /** What it costs to go from one kind of flight to the next at a place in the picture. */
    private fun move(c: Court, j: Join, a: St, b: St, fa: Arc?, fb: Arc?): Double {
        if (a == St.X && b == St.X) return 0.0
        val kink = (j.fall - j.rise) * 720 / 30      // change in vertical speed, pixels per picture
        if (b == St.X) return 1.5
        if (a == St.X) return 2.0 + (if (b.late) 4.0 else heard(j, b.side == Side.FAR) + if (b.serve) 0.0 else 2.0)   // play starts with a serve
        if (b.serve && (a != b || j.gapMs > 200)) return if (a.side == b.side && a.late || j.gapMs > 900) 6.0 + heard(j, b.side == Side.FAR) else 14.0
        val late = j.gapMs > 260
        val loose = if (late) 1.5 + (j.gapMs - 260) / 250.0 else max(0.0, j.apart * 720 - 7) * .12
        if (a.side == b.side) {
            if (a.late && !b.late) return 9.0
            if (a == b || a.side == b.side && !a.late && !b.late) return loose + max(0.0, abs(kink) - 1.5) * .9 + .3    // the same flight, seen in two parts
            // A bounce: falling before, rising after, somewhere on the ground.
            val g = c.ground(j.u, j.v, Arc.RADIUS); val y = g?.get(1) ?: 60.0; val x = g?.get(0) ?: 0.0
            val lo = if (a.side == Side.NEAR) 9.0 else -4.5; val hi = if (a.side == Side.NEAR) 31.0 else 13.5
            val place = max(0.0, max(lo - y, y - hi)).let { min(it * .8, 8.0) } + max(0.0, abs(x) - 7) * .5
            return loose + (if (late) 1.0 else place + max(0.0, 2.2 - kink) * 1.2 + max(0.0, -j.fall * 720 / 30) * .4)
        }
        // A hit by the other player, off the ground or out of the air.
        if (b.late) return if (late) 4.5 + loose else 10.0
        val near = b.side == Side.NEAR; val r = reach(c, j, near)
        return loose * .6 + heard(j, !near) + min(r * 1.5, 3.0) + if (a.late) 0.0 else 1.6
    }
    private fun heard(j: Join, far: Boolean): Double { val l = sound(j.tMs, far); return if (l >= 12) 0.0 else if (l >= 9) .6 else 1.8 }

    private fun gather(c: Court, seq: List<St>, fit: List<List<Arc?>>) {
        var i = 0
        while (i < seq.size) {
            if (seq[i] == St.X) { i++; continue }
            val side = seq[i].side!!; var e = i; while (e + 1 < seq.size && seq[e + 1].side == side && !(seq[e].late && !seq[e + 1].late)) e++
            val from = if (i > 0 && joins[i - 1].gapMs < 700) joins[i - 1].tMs else path[i].from
            val hit = if (side == Side.NEAR && abs(from - path[i].from) < 200) stood(c, from, path[i].x[0], path[i].y[0]) else null
            val b = ArrayList<Bounce>(); val arcs = (i..e).mapNotNull { fit[it][seq[it].ordinal] }.toMutableList()
            for (k in i until e) if (!seq[k].late && seq[k + 1].late) { val r = bounce(c, k, seq[k], seq[k + 1], if (k == i) hit else null) ?: continue; b.add(r.first); if (k - i < arcs.size) arcs[k - i] = r.second; if (k - i + 1 < arcs.size) arcs[k - i + 1] = r.third }
            if (b.isEmpty() && hit != null) points(path[i]).let { p -> Arc.fit(c, p[0], p[1], p[2], 1.0 / 720, listOf(hit), GUESS[seq[i].ordinal]) }?.let { if (arcs.isNotEmpty()) arcs[0] = it }
            shots.add(Shot(side, from, b.firstOrNull(), arcs, b, sound(from, side == Side.FAR), path[e].to, seq[i].serve, struck(from, path[i].from, side == Side.FAR)))
            i = e + 1
        }
    }

    private fun struck(from: Long, seen: Long, far: Boolean): Long? { val late = if (far) 85L else 15L
        return s.hits.filter { it.level >= (if (far) 8f else 11f) && it.tMs - late in min(from, seen) - 330..min(from, seen) + 70 }.maxByOrNull { it.level }?.let { it.tMs - late } }

    /** About how far from the net the near player met the ball: half a metre in front of the feet. Feet below the picture are further back. */
    private fun stood(c: Court, tMs: Long, u: Float, v: Float): Arc.Fact? {
        val b = s.hitter(Side.NEAR, tMs, 200, u, v) ?: return null
        val out = b.y2 > .965f; val g = c.ground((b.x1 + b.x2) / 2.0, min(b.y2, .975f).toDouble()) ?: return null
        return Arc.Fact(tMs / 1000.0, 1, g[1] + if (out) -.2 else .5, if (out) 1.1 else .7)
    }

    /**
     * Finds a bounce from the flight before it and the flight after it. Both must be on the ground at the same place and time, and a
     * ball keeps about two thirds of its speed and three quarters of its height speed, which helps where the picture alone is too coarse.
     */
    private fun bounce(c: Court, k: Int, before: St, after: St, hit: Arc.Fact?): Triple<Bounce, Arc, Arc>? {
        val j = joins[k]; val a = points(path[k]); val b = points(path[k + 1]); val lo = min(path[k].to, j.tMs) - 20; val hi = max(path[k + 1].from, j.tMs) + 20
        val got = ArrayList<Triple<Double, Bounce, Pair<Arc, Arc>>>(); val n = ((hi - lo) / 17).toInt().coerceIn(4, 14)
        for (i in 0..n) { val t = (lo + (hi - lo) * i.toDouble() / n) / 1000
            val p = Arc.fit(c, a[0], a[1], a[2], 1.0 / 720, listOfNotNull(Arc.Fact(t, 2, Arc.RADIUS, .03), hit), GUESS[before.ordinal], 8) ?: continue; val v = p.at(t)
            val near = listOf(Arc.Fact(t, 2, Arc.RADIUS, .03), Arc.Fact(t, 0, v[0], hypot(p.unsure(0, t), .05)), Arc.Fact(t, 1, v[1], hypot(p.unsure(1, t), .05)))
            val q = Arc.fit(c, b[0], b[1], b[2], 1.0 / 720, near, GUESS[after.ordinal], 8) ?: continue; val w = q.at(t)
            val keep = ((w[4] / v[4].let { if (abs(it) < 2) 2 * sign(it) else it } - .66) / .16).pow(2) + ((w[5] / -v[5].coerceAtMost(-1.0) - .75) / .17).pow(2)
            got.add(Triple(p.cost + q.cost + keep / 2, Bounce((t * 1000).toLong(), w[0], w[1], q.unsure(0, t), q.unsure(1, t)), p to q)) }
        // A landing that was hidden, by the net for example, could have been anywhere in the gap.
        val blind = 1 / (1 + max(0.0, joins[k].gapMs - 70.0) / 50)
        val best = got.minByOrNull { it.first } ?: return null; var ws = 0.0; var x = 0.0; var y = 0.0; var xx = 0.0; var yy = 0.0; var tt = 0.0
        for (g in got) { val w = exp((best.first - g.first) * blind); ws += w; x += w * g.second.x; y += w * g.second.y; tt += w * g.second.tMs; xx += w * (g.second.x.pow(2) + g.second.sdX.pow(2)); yy += w * (g.second.y.pow(2) + g.second.sdY.pow(2)) }
        x /= ws; y /= ws
        // The court itself is known to about a pixel, which matters most far away.
        val px = s.pixel * .6 * (y - c.y) / c.f; val deep = px * (y - c.y) / c.z
        return Triple(Bounce((tt / ws).toLong(), x, y, sqrt(max(0.0, xx / ws - x * x) + px * px), sqrt(max(0.0, yy / ws - y * y) + deep * deep)), best.third.first, best.third.second)
    }
    private fun points(f: Flight) = arrayOf(DoubleArray(f.size) { f.t[it] / 1000.0 }, DoubleArray(f.size) { f.x[it].toDouble() }, DoubleArray(f.size) { f.y[it].toDouble() })

    companion object {
        /** Metres from the middle of the court where the next one begins to be likelier, and what each metre more costs. */
        private const val ASIDE = 8.0; private const val STRAY = 4.0
        private fun g(vararg v: Double) = Arc.Guess(doubleArrayOf(v[0], v[2], v[4], v[6], v[8], v[10], .08, 0.0), doubleArrayOf(v[1], v[3], v[5], v[7], v[9], v[11], .25, if (v[8] * v[8] > 400) .35 else .12))
        private val GUESS = listOf(g(0.0, 4.0, 12.0, 6.0, 2.0, 1.5, 0.0, 5.0, 17.0, 7.0, 0.0, 5.0), g(0.0, 4.5, 21.0, 5.0, .7, .5, 0.0, 4.0, 8.0, 5.0, 0.0, 3.0),
            g(0.0, 4.0, 12.0, 6.0, 2.0, 1.5, 0.0, 5.0, -17.0, 7.0, 0.0, 5.0), g(0.0, 4.5, .5, 4.0, .7, .5, 0.0, 4.0, -8.0, 5.0, 0.0, 3.0),
            g(0.0, 3.0, 9.0, 3.0, 1.9, .8, 0.0, 4.0, 27.0, 8.0, -2.5, 2.5), g(0.0, 3.0, 14.8, 3.0, 1.9, .8, 0.0, 4.0, -27.0, 8.0, -2.5, 2.5))
    }
}
