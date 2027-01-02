package com.baseline.coach.core

import kotlin.math.*

/** Small dense equations. */
internal object Solve {
    /** Solves a x = b in place, or returns null if there is no single answer. */
    fun linear(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        for (c in 0 until n) {
            val p = (c until n).maxByOrNull { abs(a[it][c]) }!!; if (abs(a[p][c]) < 1e-12) return null
            val r = a[p]; a[p] = a[c]; a[c] = r; val t = b[p]; b[p] = b[c]; b[c] = t
            for (i in c + 1 until n) { val k = a[i][c] / a[c][c]; if (k != 0.0) { for (j in c until n) a[i][j] -= k * a[c][j]; b[i] -= k * b[c] } }
        }
        for (i in n - 1 downTo 0) { var s = b[i]; for (j in i + 1 until n) s -= a[i][j] * b[j]; b[i] = s / a[i][i] }
        return b
    }
    /** Nelder and Mead's downhill search, which needs no derivatives. */
    fun descend(x0: DoubleArray, size: DoubleArray, rounds: Int, f: (DoubleArray) -> Double): DoubleArray {
        val n = x0.size; val s = Array(n + 1) { i -> x0.copyOf().also { if (i > 0) it[i - 1] += size[i - 1] } }; val v = DoubleArray(n + 1) { f(s[it]) }
        repeat(rounds) {
            val o = (0..n).sortedBy { v[it] }; val w = o[n]; val c = DoubleArray(n) { j -> (0 until n).sumOf { s[o[it]][j] } / n }
            fun at(k: Double) = DoubleArray(n) { c[it] + k * (s[w][it] - c[it]) }
            val r = at(-1.0); val fr = f(r)
            if (fr < v[o[0]]) { val e = at(-2.0); val fe = f(e); if (fe < fr) { s[w] = e; v[w] = fe } else { s[w] = r; v[w] = fr } }
            else if (fr < v[o[n - 1]]) { s[w] = r; v[w] = fr }
            else { val k = at(if (fr < v[w]) -.5 else .5); val fk = f(k); if (fk < min(fr, v[w])) { s[w] = k; v[w] = fk } else for (i in 1..n) { val q = o[i]; for (j in 0 until n) s[q][j] = (s[q][j] + s[o[0]][j]) / 2; v[q] = f(s[q]) } }
        }
        return s[(0..n).minByOrNull { v[it] }!!]
    }
}

/**
 * Where the camera stands, in court metres: x to the right from the centre of the near baseline, y towards the far end, z up.
 * Picture positions are in picture heights from the top left. [f] is the focal length in picture heights.
 */
class Court(val f: Double, val x: Double, val y: Double, val z: Double, val yaw: Double, val pitch: Double, val roll: Double, val aspect: Double, val fit: Float = 0f) {
    private val r: Array<DoubleArray>    // rows: right, down, forward
    init {
        val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch); val cr = cos(roll); val sr = sin(roll)
        val fwd = doubleArrayOf(sy * cp, cy * cp, -sp); val right = doubleArrayOf(cy, -sy, 0.0); val down = doubleArrayOf(-sy * sp, -cy * sp, -cp)
        r = arrayOf(DoubleArray(3) { right[it] * cr + down[it] * sr }, DoubleArray(3) { down[it] * cr - right[it] * sr }, fwd)
    }
    val params get() = doubleArrayOf(f, x, y, z, yaw, pitch, roll)

    /** Depth in metres, then picture x and y. Null behind the camera. */
    fun see(px: Double, py: Double, pz: Double = 0.0): DoubleArray? {
        val a = px - x; val b = py - y; val c = pz - z
        val d = r[2][0] * a + r[2][1] * b + r[2][2] * c; if (d < .2) return null
        return doubleArrayOf(d, aspect / 2 + f * (r[0][0] * a + r[0][1] * b + r[0][2] * c) / d, .5 + f * (r[1][0] * a + r[1][1] * b + r[1][2] * c) / d)
    }
    /** The direction, in court metres, from the camera through a place in the picture. */
    fun ray(u: Double, v: Double): DoubleArray { val a = (u - aspect / 2) / f; val b = (v - .5) / f; return DoubleArray(3) { r[0][it] * a + r[1][it] * b + r[2][it] } }
    /** The place on the ground, or [up] metres above it, seen at a place in the picture. Null above the horizon. */
    fun ground(u: Double, v: Double, up: Double = 0.0): DoubleArray? { val d = ray(u, v); val k = (up - z) / d[2]; return if (k <= 0 || k > 80) null else doubleArrayOf(x + k * d[0], y + k * d[1]) }
    /** How picture x and y change for a metre in each direction, at a place given by [see]. */
    fun slope(s: DoubleArray): Array<DoubleArray> { val a = (s[1] - aspect / 2) / f; val b = (s[2] - .5) / f; return arrayOf(DoubleArray(3) { f / s[0] * (r[0][it] - a * r[2][it]) }, DoubleArray(3) { f / s[0] * (r[1][it] - b * r[2][it]) }) }

    companion object {
        const val LENGTH = 23.77; const val NET = LENGTH / 2; const val SERVICE = 5.485; const val SINGLES = 4.115; const val DOUBLES = 5.485
        class Line(val x1: Double, val y1: Double, val x2: Double, val y2: Double)
        private val across = doubleArrayOf(0.0, SERVICE, LENGTH - SERVICE, LENGTH); private val along = doubleArrayOf(-DOUBLES, -SINGLES, 0.0, SINGLES, DOUBLES)
        val lines = listOf(Line(-DOUBLES, 0.0, DOUBLES, 0.0), Line(-SINGLES, SERVICE, SINGLES, SERVICE), Line(-SINGLES, LENGTH - SERVICE, SINGLES, LENGTH - SERVICE), Line(-DOUBLES, LENGTH, DOUBLES, LENGTH),
            Line(-DOUBLES, 0.0, -DOUBLES, LENGTH), Line(DOUBLES, 0.0, DOUBLES, LENGTH), Line(-SINGLES, 0.0, -SINGLES, LENGTH), Line(SINGLES, 0.0, SINGLES, LENGTH), Line(0.0, SERVICE, 0.0, LENGTH - SERVICE))

        fun of(p: DoubleArray, aspect: Double, fit: Float = 0f) = Court(p[0], p[1], p[2], p[3], p[4], p[5], p[6], aspect, fit)

        /** Finds the court in a still [scene] (see [BallTracker.still]), or null. Give [near] to follow a small move of the phone, and [lenses], the focal lengths in picture heights that the phone may have filmed with. */
        fun find(scene: ShortArray, w: Int, h: Int, near: Court? = null, lenses: List<Double> = emptyList()): Court? = Finder(scene, w, h, lenses).run {
            // The phone rarely moves between points, so the last place is usually still right. If it only half fits, look everywhere.
            val same = near?.let { refine(it) }; if (same != null && same.fit > SURE) return same
            listOfNotNull(same, search()).filter { it.fit > GOOD && abs(it.x) < 8 }.maxByOrNull { it.fit }
        }
        const val GOOD = .62f; const val SURE = .78f
        /** The scene without players: the middle value of each pixel over several pictures. */
        fun scene(pictures: List<ShortArray>): ShortArray { val b = ShortArray(pictures.size); return ShortArray(pictures[0].size) { p -> for (k in b.indices) b[k] = pictures[k][p]; b.sort(); b[b.size / 2] } }

        /** From four places in the picture where these court points were seen. */
        fun fromPoints(court: List<DoubleArray>, seen: List<DoubleArray>, aspect: Double): Court? {
            val a = Array(8) { DoubleArray(8) }; val b = DoubleArray(8)
            for (i in 0..3) { val (X, Y) = court[i]; val u = seen[i][0] - aspect / 2; val v = seen[i][1] - .5
                a[2 * i] = doubleArrayOf(X, Y, 1.0, 0.0, 0.0, 0.0, -u * X, -u * Y); b[2 * i] = u; a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, X, Y, 1.0, -v * X, -v * Y); b[2 * i + 1] = v }
            val m = Solve.linear(a, b) ?: return null
            // The court's x and y directions must come out at right angles and equally long, which gives the focal length.
            val p = m[0] * m[0] + m[3] * m[3]; val q = m[1] * m[1] + m[4] * m[4]; val f2 = (q - p) / (m[6] * m[6] - m[7] * m[7]); if (!(f2 > .04 && f2 < 16)) return null
            val f = sqrt(f2); var s = 1 / sqrt(p / f2 + m[6] * m[6]); if (s * 1.0 < 0) s = -s
            val r1 = doubleArrayOf(m[0] / f * s, m[3] / f * s, m[6] * s); val r2 = doubleArrayOf(m[1] / f * s, m[4] / f * s, m[7] * s); val t = doubleArrayOf(m[2] / f * s, m[5] / f * s, s)
            if (abs(r1[0] * r2[0] + r1[1] * r2[1] + r1[2] * r2[2]) > .25) return null
            // r1, r2 and up are the court's axes as the camera sees them (right, down, forward). The camera stands at -R't.
            val up = doubleArrayOf(r1[1] * r2[2] - r1[2] * r2[1], r1[2] * r2[0] - r1[0] * r2[2], r1[0] * r2[1] - r1[1] * r2[0])
            fun dot(k: DoubleArray) = -(k[0] * t[0] + k[1] * t[1] + k[2] * t[2])
            return Court(f, dot(r1), dot(r2), dot(up), atan2(r1[2], r2[2]), asin((-up[2]).coerceIn(-1.0, 1.0)), atan2(-up[0], -up[1]).let { -it }, aspect)
        }
    }

    /** True for somewhere a phone could stand and still film the court. */
    val sensible get() = z in .25..9.0 && y in -14.0..-.3 && abs(x) < 9 && abs(yaw) < .8 && abs(roll) < .25 && pitch in -.3.. .8 && f in .25..2.2

    private class Finder(val s: ShortArray, val w: Int, val h: Int, val lenses: List<Double>) {
        /** How far a focal length is from the nearest lens, as a share of it. */
        private fun off(f: Double) = lenses.minOfOrNull { abs(f / it - 1) } ?: 0.0

        val white = BooleanArray(w * h); val far = ShortArray(w * h); val aspect = w.toDouble() / h; val u = w / 960f
        class Edge(val c: Double, val sn: Double, val d: Double, val votes: Int) { fun x(y: Double) = (d - sn * y) / c; fun y(x: Double) = (d - c * x) / sn }

        init {
            // White paint is a thin bright strip: brighter than the ground on both sides, whichever way the line runs.
            for (r in intArrayOf((4 * u).roundToInt().coerceAtLeast(3), (11 * u).roundToInt())) for (y in r until h - r) for (x in r until w - r) { val i = y * w + x; val v = s[i] - 22
                if (v > s[i - r] && v > s[i + r] && abs(s[i - r] - s[i + r]) < 40 || v > s[i - r * w] && v > s[i + r * w] && abs(s[i - r * w] - s[i + r * w]) < 40) white[i] = true }
            // Distance from every pixel to the nearest paint, in thirds of a pixel.
            for (i in far.indices) far[i] = if (white[i]) 0 else 3000
            for (y in 1 until h) for (x in 1 until w - 1) { val i = y * w + x; far[i] = min(far[i].toInt(), min(min(far[i - 1] + 3, far[i - w] + 3), min(far[i - w - 1] + 4, far[i - w + 1] + 4))).toShort() }
            for (y in h - 2 downTo 0) for (x in w - 2 downTo 1) { val i = y * w + x; far[i] = min(far[i].toInt(), min(min(far[i + 1] + 3, far[i + w] + 3), min(far[i + w + 1] + 4, far[i + w - 1] + 4))).toShort() }
        }

        fun edges(): List<Edge> {
            val na = 360; val nd = (hypot(w.toDouble(), h.toDouble()) / 2).toInt() + 2; val acc = IntArray(na * nd * 2); val c = DoubleArray(na) { cos(it * PI / na) }; val sn = DoubleArray(na) { sin(it * PI / na) }
            val step = if (w > 1000) 2 else 1
            for (y in h / 4 until h step step) for (x in 0 until w step step) if (white[y * w + x]) for (a in 0 until na) { val d = ((x * c[a] + y * sn[a]) / 2 + nd).toInt(); if (d in 0 until 2 * nd) acc[a * 2 * nd + d]++ }
            val out = ArrayList<Edge>()
            while (out.size < 26) {
                val m = acc.indices.maxByOrNull { acc[it] }!!; if (acc[m] < 45 * u / step) break
                val a = m / (2 * nd); val d = m % (2 * nd); out.add(Edge(c[a], sn[a], (d - nd) * 2.0 + 1, acc[m]))
                for (da in -5..5) for (dd in -6..6) { val aa = a + da; val (q, e) = if (aa < 0) aa + na to 2 * nd - d + dd else if (aa >= na) aa - na to 2 * nd - d + dd else aa to d + dd; if (e in 0 until 2 * nd) acc[q * 2 * nd + e] = 0 }
            }
            return out
        }

        private fun gap(c: Court, x: Double, y: Double): Double { val p = c.see(x, y) ?: return -1.0; val i = (p[1] * h).roundToInt(); val j = (p[2] * h).roundToInt(); return if (i < 2 || j < 2 || i >= w - 2 || j >= h - 2) -1.0 else far[j * w + i] / 3.0 }

        /** Share of the lines in view that lie on paint. Long stretches out of view count a little against, so a tiny corner cannot win. */
        fun score(c: Court): Float {
            var on = 0.0; var all = 0.0; var out = 0.0
            for (l in lines) { val a = c.see(l.x1, l.y1); val b = c.see(l.x2, l.y2); val k = 24
                for (i in 0..k) { val t = i / k.toDouble(); val g = gap(c, l.x1 + (l.x2 - l.x1) * t, l.y1 + (l.y2 - l.y1) * t); if (g < 0) { out++; continue }; all++; if (g < 1.8 * u) on++ } }
            return if (all < 60) 0f else (on / (all + out * .15)).toFloat()
        }

        fun refine(c: Court): Court {
            var best = c; val near = doubleArrayOf(.03, .15, .2, .08, .01, .01, .005)
            for (cap in doubleArrayOf(14.0, 5.0, 2.5)) {
                val p = Solve.descend(best.params, near.map { it * if (cap > 10) 1.0 else .3 }.toDoubleArray(), 260) { q -> val k = of(q, aspect); if (!k.sensible) 1e9 else cost(k, cap * u) + (off(k.f) / .03).pow(2) }
                best = of(p, aspect)
            }
            return of(best.params, aspect, score(best))
        }
        private fun cost(c: Court, cap: Double): Double { var e = 0.0; var n = 0; for (l in lines) for (i in 0..30) { val t = i / 30.0; val g = gap(c, l.x1 + (l.x2 - l.x1) * t, l.y1 + (l.y2 - l.y1) * t); if (g >= 0) { e += min(g, cap).pow(2); n++ } }; return if (n < 60) 1e6 else e / n + (279 - n) * .004 * cap }

        fun search(): Court? {
            val e = edges(); val flat = e.filter { abs(it.c) < .2 }; val steep = e.filter { abs(it.c) >= .2 }
            fun cross(a: Edge, b: Edge): DoubleArray? { val k = a.c * b.sn - b.c * a.sn; return if (abs(k) < 1e-6) null else doubleArrayOf((a.d * b.sn - b.d * a.sn) / k / h, (a.c * b.d - b.c * a.d) / k / h) }
            val top = ArrayList<Pair<Float, Court>>()
            for (lo in flat) for (hi in flat) { if (lo.y(w / 2.0) < hi.y(w / 2.0) + 6 * u) continue
                for (i in steep.indices) for (j in steep.indices) { if (i == j) continue
                    val p = listOf(cross(lo, steep[i]) ?: continue, cross(lo, steep[j]) ?: continue, cross(hi, steep[j]) ?: continue, cross(hi, steep[i]) ?: continue)
                    if (p[0][0] >= p[1][0] - .05 || p[3][0] >= p[2][0]) continue
                    for (a in 0 until 3) for (b in a + 1 until 4) for (l in 0 until 4) for (m in l + 1 until 5) {
                        val c = fromPoints(listOf(doubleArrayOf(along[l], across[a]), doubleArrayOf(along[m], across[a]), doubleArrayOf(along[m], across[b]), doubleArrayOf(along[l], across[b])), p, aspect) ?: continue
                        if (!c.sensible || off(c.f) > .3) continue
                        val q = score(c); if (top.size < 12 || q > top.last().first) { top.add(q to c); top.sortByDescending { it.first }; if (top.size > 12) top.removeAt(12) }
                    } } }
            return top.map { refine(it.second) }.maxByOrNull { it.fit }?.takeIf { it.fit > GOOD }
        }
    }
}
