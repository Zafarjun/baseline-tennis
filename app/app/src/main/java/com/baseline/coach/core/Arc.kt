package com.baseline.coach.core

import kotlin.math.*

/**
 * A ball in free flight, fitted to the places it was seen in the picture. One camera cannot see depth, but gravity is the
 * same everywhere, so how fast the ball seems to fall tells how far away it is.
 * [p] holds place and velocity at [tm], in metres and seconds. Spin bends a flight: [lift] is the extra pull down in g,
 * positive for topspin and negative for backspin, and [curve] the pull to the left of where the ball is going.
 */
class Arc(val court: Court, val tm: Double, val p: DoubleArray, val sd: DoubleArray, val miss: Double, val from: Double, val to: Double, val cost: Double = 0.0,
          private val cov: Array<DoubleArray>? = null) {
    val lift get() = p[6]
    val curve get() = p[7]

    /** x, y, z and velocity at a time in seconds. */
    fun at(t: Double): DoubleArray {
        val s = doubleArrayOf(p[0], p[1], p[2], p[3], p[4], p[5]); var left = t - tm; val h = .02 * sign(left)
        while (abs(left) > 1e-9) { val k = if (abs(left) < .02) left else h; step(s, k, lift, curve); left -= k }
        return s
    }
    /** How unsure the place along one axis is at a time. */
    fun unsure(axis: Int, t: Double): Double { val c = cov ?: return sd[axis]; val s = t - tm; return sqrt((c[axis][axis] + 2 * s * c[axis][3 + axis] + s * s * c[3 + axis][3 + axis]).coerceAtLeast(1e-6)) }
    val speed get() = sqrt(p[3] * p[3] + p[4] * p[4] + p[5] * p[5])

    /** Something that must be true of the flight: [row] times (x, y, z, vx, vy, vz, lift) at the middle time is about [value]. */
    class Fact(val t: Double, val axis: Int, val value: Double, val sd: Double)

    /** What a flight is usually like: place and velocity at its middle, and spin, with how much they vary. */
    class Guess(val mean: DoubleArray, val sd: DoubleArray)

    companion object {
        val ANY = Guess(doubleArrayOf(0.0, 11.0, 1.3, 0.0, 0.0, 0.0, 0.05, 0.0), doubleArrayOf(5.0, 12.0, 2.0, 7.0, 25.0, 7.0, .25, .1))
        const val G = 9.81
        /** Drag per metre for a tennis ball: half of air density x drag coefficient x area / mass. */
        const val DRAG = .0195
        const val RADIUS = .033

        private fun step(s: DoubleArray, k: Double, lift: Double, curve: Double) {
            val v = sqrt(s[3] * s[3] + s[4] * s[4] + s[5] * s[5]); val c = -DRAG * v
            val flat = hypot(s[3], s[4]).coerceAtLeast(.1); val a = doubleArrayOf(c * s[3] - G * curve * s[4] / flat, c * s[4] + G * curve * s[3] / flat, c * s[5] - G * (1 + lift))
            for (i in 0..2) { s[i] += k * s[3 + i] + k * k * a[i] / 2; s[3 + i] += k * a[i] }
        }

        /**
         * Fits places seen at [t] (seconds), [u] and [v] (picture heights). [pixel] is the size of a pixel in picture heights.
         * [facts] add what is known from elsewhere, such as the ball being on the ground at a bounce.
         */
        fun fit(court: Court, t: DoubleArray, u: DoubleArray, v: DoubleArray, pixel: Double, facts: List<Fact> = emptyList(), guess: Guess = ANY, rounds: Int = 14): Arc? {
            val n = t.size; if (n < 4) return null
            val tm = (t.first() + t.last()) / 2; val mean = guess.mean; val sd = guess.sd; val noise = pixel * 1.5; val few = min(1.0, 10.0 / n)
            /** Half the squared misses in the picture, plus how unusual the flight is. */
            fun cost(q: DoubleArray): Double {
                val a = Arc(court, tm, q, sd, 0.0, t.first(), t.last()); var e = 0.0; for (i in 0..7) e += ((q[i] - mean[i]) / sd[i]).pow(2)
                for (i in 0 until n) { val w = a.at(t[i]); val k = court.see(w[0], w[1], w[2]) ?: return 1e9; e += few * ((k[1] - u[i]).pow(2) + (k[2] - v[i]).pow(2)) / (noise * noise) }
                for (f in facts) e += ((a.at(f.t)[f.axis] - f.value) / f.sd).pow(2)
                return e / 2
            }
            var p = mean.copyOf(); var now = cost(p); var damp = 1e-2; var cov = sd; var full: Array<DoubleArray>? = null
            for (round in 0 until rounds) {
                val a = Arc(court, tm, p, sd, 0.0, t.first(), t.last()); val h = Array(8) { DoubleArray(8) }; val g = DoubleArray(8)
                for (i in 0..7) { h[i][i] = 1 / (sd[i] * sd[i]); g[i] = (mean[i] - p[i]) / (sd[i] * sd[i]) }
                fun add(row: DoubleArray, off: Double, w: Double) { for (i in 0..7) if (row[i] != 0.0) { g[i] += row[i] * off * w; for (j in 0..7) h[i][j] += row[i] * row[j] * w } }
                for (i in 0 until n) { val x = t[i] - tm; val w = a.at(t[i]); val k = court.see(w[0], w[1], w[2]) ?: continue
                    val d = court.slope(k); val flat = hypot(p[3], p[4]).coerceAtLeast(.1); val hx = G * x * x / 2
                    for (c in 0..1) { val r = d[c]; add(doubleArrayOf(r[0], r[1], r[2], r[0] * x, r[1] * x, r[2] * x, -r[2] * hx, (-r[0] * p[4] + r[1] * p[3]) / flat * hx), (if (c == 0) u[i] else v[i]) - k[1 + c], few / (noise * noise)) } }
                for (f in facts) { val x = f.t - tm; val row = DoubleArray(8); row[f.axis] = 1.0; row[3 + f.axis] = x; if (f.axis == 2) row[6] = -G * x * x / 2; add(row, f.value - a.at(f.t)[f.axis], 1 / (f.sd * f.sd)) }
                var better = false
                for (attempt in 0..4) {
                    val m = Array(8) { i -> h[i].copyOf().also { it[i] *= 1 + damp } }; val inv = invert(m) ?: return null
                    val q = DoubleArray(8) { i -> p[i] + (0..7).sumOf { inv[i][it] * g[it] } }; val c = cost(q)
                    if (c < now) { better = now - c > 1e-3; p = q; now = c; cov = DoubleArray(8) { sqrt(max(0.0, inv[it][it])) }; full = inv; damp = max(1e-6, damp / 6); break } else damp *= 8
                }
                if (!better) break
            }
            val a = Arc(court, tm, p, cov, 0.0, t.first(), t.last()); var e = 0.0
            for (i in 0 until n) { val q = a.at(t[i]); val k = court.see(q[0], q[1], q[2]) ?: return null; e += (k[1] - u[i]).pow(2) + (k[2] - v[i]).pow(2) }
            return Arc(court, tm, p, cov, sqrt(e / n) / pixel, t.first(), t.last(), now, full)
        }

        private fun invert(m: Array<DoubleArray>): Array<DoubleArray>? {
            val n = m.size; val a = Array(n) { i -> DoubleArray(2 * n) { j -> if (j < n) m[i][j] else if (j - n == i) 1.0 else 0.0 } }
            for (c in 0 until n) { val p = (c until n).maxByOrNull { abs(a[it][c]) }!!; if (abs(a[p][c]) < 1e-14) return null; val r = a[p]; a[p] = a[c]; a[c] = r
                val k = a[c][c]; for (j in 0 until 2 * n) a[c][j] /= k; for (i in 0 until n) if (i != c) { val q = a[i][c]; if (q != 0.0) for (j in 0 until 2 * n) a[i][j] -= q * a[c][j] } }
            return Array(n) { i -> a[i].copyOfRange(n, 2 * n) }
        }
    }
}
