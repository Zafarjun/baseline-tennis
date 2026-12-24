package com.baseline.coach.core

import kotlin.math.*

/** A sharp impact heard by the microphone. [level] is dB above the recent background. */
data class Hit(val tMs: Long, val level: Float)

/** Streaming detector for racket impacts: band-passed energy that jumps above the background. */
class HitDetector(private val rate: Int, private val onHit: (Hit) -> Unit) {
    private val hop = rate / 200                       // about 5 ms
    private val hopMs = hop * 1000.0 / rate            // exact: rounding here drifts by seconds per match
    private val hp = Biquad.highPass(900.0, rate); private val lp = Biquad.lowPass(5000.0, rate)
    private val hp2 = Biquad.highPass(900.0, rate); private val lp2 = Biquad.lowPass(5000.0, rate)
    private var acc = 0.0; private var n = 0
    private val hist = FloatArray(400) { Float.NaN }   // 2 s of levels
    private var idx = 0L
    private var base = Float.NaN
    private var t0Ms = Double.NaN
    private var lastHit = -1000L
    private val rel = FloatArray(16)

    fun process(pcm: ShortArray, len: Int, tUs: Long) {
        // Keep a steady sample clock; re-anchor only if the caller's clock jumps.
        val expected = t0Ms + idx * hopMs + n * 1000.0 / rate
        if (t0Ms.isNaN() || abs(expected - tUs / 1000.0) > 150) t0Ms = tUs / 1000.0 - idx * hopMs - n * 1000.0 / rate
        for (i in 0 until len) {
            val x = lp2.step(hp2.step(lp.step(hp.step(pcm[i] / 32768.0))))
            acc += x * x
            if (++n == hop) { level((20 * log10(sqrt(acc / hop) + 1e-6)).toFloat()); acc = 0.0; n = 0 }
        }
    }

    private fun level(db: Float) {
        hist[(idx % hist.size).toInt()] = db
        if (idx % 20 == 0L || base.isNaN()) base = hist.filter { !it.isNaN() }.sorted().let { it[it.size / 2] }
        rel[(idx % 16).toInt()] = db - base
        idx++
        if (idx < 200) return
        // Judge the level 10 ms ago, once it is known to be a local peak.
        val at = idx - 3
        fun r(k: Long) = rel[((k % 16 + 16) % 16).toInt()]
        val p = r(at)
        if (p < MIN_LEVEL || p < r(at + 1) || p < r(at + 2) || p < r(at - 1)) return
        val before = maxOf(r(at - 5), r(at - 6), r(at - 7), r(at - 8))
        if (p - before < MIN_RISE || at - lastHit < 30) return
        lastHit = at
        onHit(Hit((t0Ms + at * hopMs).toLong(), p))
    }

    companion object { const val MIN_LEVEL = 9f; const val MIN_RISE = 6f }
}

class Biquad private constructor(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
    private var z1 = 0.0; private var z2 = 0.0
    fun step(x: Double): Double { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
    companion object {
        private fun make(f: Double, rate: Int, high: Boolean): Biquad {
            val w = 2 * PI * f / rate; val c = cos(w); val al = sin(w) / sqrt(2.0); val a0 = 1 + al
            val k = if (high) (1 + c) / 2 else (1 - c) / 2
            return Biquad(k / a0, (if (high) -2 * k else 2 * k) / a0, k / a0, -2 * c / a0, (1 - al) / a0)
        }
        fun highPass(f: Double, rate: Int) = make(f, rate, true)
        fun lowPass(f: Double, rate: Int) = make(f, rate, false)
    }
}
