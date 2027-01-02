package com.baseline.coach.core

import org.json.JSONObject
import kotlin.math.*

enum class Spin(val label: String) { TOPSPIN("Topspin"), FLAT("Flat"), SLICE("Slice") }

/**
 * One shot as the player sees it. Times are since the session began; [x] and [y] are where it landed, in court metres, or NaN.
 * [kmh] is the speed off the racket and [rpm] how fast the ball turned, both estimates from the curve of the flight; 0 if it was not seen well enough.
 * [good] is how likely it landed in, [net] how high it crossed the net in metres, and [at] where across the picture it was struck, in picture heights.
 */
data class Ball(val tMs: Long, val near: Boolean, val serve: Boolean, val kmh: Int, val spin: Spin?, val rpm: Int, val x: Float, val y: Float, val good: Float, val net: Float = Float.NaN, val at: Float = Float.NaN) {
    val landed get() = !x.isNaN()
    fun toJson(): JSONObject = JSONObject().put("t", tMs).put("near", near).put("serve", serve).put("kmh", kmh).put("rpm", rpm).put("good", good.toDouble())
        .also { o -> spin?.let { o.put("spin", it.name) }; if (landed) o.put("x", x.toDouble()).put("y", y.toDouble()); if (!net.isNaN()) o.put("net", net.toDouble()); if (!at.isNaN()) o.put("at", at.toDouble()) }

    companion object {
        fun fromJson(o: JSONObject) = Ball(o.getLong("t"), o.getBoolean("near"), o.getBoolean("serve"), o.getInt("kmh"), if (o.has("spin")) Spin.valueOf(o.getString("spin")) else null, o.getInt("rpm"),
            o.optDouble("x", Double.NaN).toFloat(), o.optDouble("y", Double.NaN).toFloat(), o.getDouble("good").toFloat(), o.optDouble("net", Double.NaN).toFloat(), o.optDouble("at", Double.NaN).toFloat())

        /** Reads speed and spin from a shot's flight. [at] is when the clip starts. */
        fun of(h: Shot, at: Long): Ball {
            val a = h.arcs.firstOrNull(); var kmh = 0; var spin: Spin? = null; var rpm = 0; var net = Float.NaN; val b = h.bounce
            if (a != null && a.miss < 2.2) {
                val t0 = max(h.tMs / 1000.0, a.from - .25); val q = a.at(t0); val v = sqrt(q[3] * q[3] + q[4] * q[4] + q[5] * q[5]); val doubt = a.sd[4] / abs(q[4]).coerceAtLeast(1.0)
                // Away from the hitter, at a speed people can hit, and known to about a fifth.
                if (doubt < .2 && v in 6.0..68.0 && q[4] * (if (h.by == Side.NEAR) 1 else -1) > 4) {
                    kmh = check((v * 3.6).roundToInt(), timed(h), h.serve, doubt)
                    val s = spin(a.lift, a.speed); if (kmh > 0 && a.sd[6] < .2) { rpm = (abs(s) / 100).roundToInt() * 100; spin = if (a.lift - .25 * a.sd[6] > .09) Spin.TOPSPIN else if (a.lift + .25 * a.sd[6] < -.05) Spin.SLICE else Spin.FLAT }
                    // How high above the net it crossed.
                    val cross = t0 + (Court.NET - q[1]) / q[4]; if (cross in t0..t0 + 2.5) net = (a.at(cross)[2] - .95).toFloat()
                }
            }
            return Ball(at + h.tMs, h.by == Side.NEAR, h.serve, kmh, spin, rpm, b?.x?.toFloat() ?: Float.NaN, b?.y?.toFloat() ?: Float.NaN, h.inPlay.toFloat(), net,
                a?.let { it.at(it.from) }?.let { a.court.see(it[0], it[1], it[2]) }?.get(1)?.toFloat() ?: Float.NaN)
        }

        /** One speed from both ways of measuring it, or 0 if they disagree: a wrong number is worse than none. */
        private fun check(curve: Int, timed: Int?, serve: Boolean, doubt: Double): Int = when {
            timed == null -> if (if (serve) doubt < .06 && curve in 50..150 else curve in 25..130) curve else 0
            abs(ln(curve.toDouble() / timed)) > (if (serve) .25 else .35) -> 0
            else -> sqrt(curve.toDouble() * timed).roundToInt().let { if (it > (if (serve) 210 else 160)) 0 else it }
        }

        /**
         * Speed off the racket in km/h from how long the ball took to come down, slowed by the air on the way, or null if the landing was not seen.
         * It needs no depth from the picture except where the ball landed, so it catches flights whose curve was misread.
         */
        fun timed(h: Shot): Int? {
            val b = h.bounce ?: return null; val a = h.arcs.firstOrNull() ?: return null; val t = (b.tMs - (h.struckMs ?: if (h.serve) return null else h.tMs)) / 1000.0; if (t < .25 || t > 2.6) return null
            val s = a.at(max(h.tMs / 1000.0, a.from - .25)); val near = h.by == Side.NEAR
            // Serves are struck from the baseline. Otherwise trust the fit only for a place where a player can stand.
            val y = if (h.serve) (if (near) .4 else Court.LENGTH - .4) else if (near) s[1].coerceIn(-3.5, 8.0) else s[1].coerceIn(Court.LENGTH - 8, Court.LENGTH + 3.5)
            val far = sqrt((b.x - s[0].coerceIn(-6.0, 6.0)).pow(2) + (b.y - y).pow(2) + (if (h.serve) 2.6 else 1.0).pow(2)); if (far < 4) return null
            return ((exp(Arc.DRAG * far) - 1) / (Arc.DRAG * t) * 3.6).roundToInt()
        }

        /** Turns a minute that bend a ball moving at [v] metres a second with a pull of [lift] g. From wind-tunnel measurements of tennis balls: lift coefficient = 1 / (2.02 + 0.98 v / surface speed). */
        fun spin(lift: Double, v: Double): Double {
            val cl = (abs(lift) * 9.81 / (.0357 * v * v)).coerceIn(.0, .33); if (cl < .01) return 0.0
            val surface = .981 * v / (1 / cl - 2.02); return sign(lift) * (surface / .033 * 60 / (2 * PI)).coerceAtMost(3800.0)
        }
    }
}
