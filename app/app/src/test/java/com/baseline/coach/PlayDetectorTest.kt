package com.baseline.coach

import com.baseline.coach.core.*
import org.junit.Assert.*
import org.junit.Test

class PlayDetectorTest {
    /** Impacts at the given seconds, all loud, with nobody in view. */
    private fun points(vararg hits: Double, moved: List<Double> = emptyList()): List<LongRange> {
        val out = ArrayList<LongRange>(); var from = 0L
        val d = PlayDetector(object : PlayDetector.Listener { override fun onStart(fromMs: Long) { from = fromMs }; override fun onConfirmed(untilMs: Long) {}; override fun onEnd(untilMs: Long) { out.add(from..untilMs) } })
        val h = ArrayDeque(hits.map { (it * 1000).toLong() }); val m = ArrayDeque(moved.map { (it * 1000).toLong() })
        for (now in 0L..60_000 step 25) {
            while (h.isNotEmpty() && h.first() <= now) d.onHit(Hit(h.removeFirst(), 20f))
            while (m.isNotEmpty() && m.first() <= now) d.onMoved(m.removeFirst())
            d.tick(now)
        }
        d.finish(60_000); return out
    }

    @Test fun aHighLobDoesNotEndThePoint() = assertEquals(1, points(10.0, 11.4, 12.8, 14.2, 19.2, 20.6).size)

    @Test fun showsTheBallLandingAfterTheLastHit() { val p = points(10.0, 11.4, 12.8, 14.2).single(); assertTrue("ends ${p.last}", p.last >= 14_200 + 2400) }

    @Test fun handlingThePhoneIsNotTennis() {
        assertTrue(points(10.0, 11.4, 12.8, moved = (90..130).map { it / 10.0 }).isEmpty())
        val p = points(10.0, 11.4, 12.8, 14.2, 15.0, moved = (145..200).map { it / 10.0 }).single(); assertTrue("ends ${p.last}", p.last <= 14_500)
    }

    /** A player standing at x, with the racket hand swinging at the given speed, in body lengths a second. */
    private fun pose(t: Long, x: Float, hand: Float): Pose {
        fun p(dx: Float, y: Float) = Pt(x + dx, y, 1f)
        val k = MutableList(17) { p(0f, .3f) }
        k[5] = p(-.03f, .4f); k[6] = p(.03f, .4f); k[9] = p(-.03f, .5f); k[10] = p(hand, .5f); k[11] = p(-.02f, .55f); k[12] = p(.02f, .55f); k[15] = p(-.02f, .8f); k[16] = p(.02f, .8f)
        return Pose(t, k, 1.78f)
    }

    @Test fun aQuietDropShotAndTheChaseAreKept() {
        var end = 0L; var n = 0
        val d = PlayDetector(object : PlayDetector.Listener { override fun onStart(fromMs: Long) {}; override fun onConfirmed(untilMs: Long) {}; override fun onEnd(untilMs: Long) { end = untilMs; n++ } })
        // A full stroke at 10.0 s, a sprint from 11.5 to 13.5 s, a soft touch at 13.6 s, then standing still.
        for (now in 0L..30_000 step 25) {
            if (now % 100 == 0L) {
                val x = .4f + .9f * ((now - 11_500).coerceIn(0, 2000) / 1000f) * .4f
                val hand = when (now) { in 9_800..10_200 -> .03f + (now - 9_800) / 100 * .16f; in 13_400..13_800 -> .03f + (now - 13_400) / 100 * .08f; else -> .03f }
                d.onPose(pose(now, x, hand))
            }
            if (now == 10_000L) d.onHit(Hit(now, 20f)); if (now == 13_600L) d.onHit(Hit(now, 9.5f))
            d.tick(now)
        }
        assertEquals(1, n); assertTrue("ends $end", end >= 13_600 + 2400)
    }

    /** A stroke at 10 s, then a sprint out of the picture from 11 s. The ball is still in play: heard, but not loud, until [lastHit]. */
    private fun chase(lastHit: Double, back: Double?): List<LongRange> {
        val out = ArrayList<LongRange>(); var from = 0L
        val d = PlayDetector(object : PlayDetector.Listener { override fun onStart(fromMs: Long) { from = fromMs }; override fun onConfirmed(untilMs: Long) {}; override fun onEnd(untilMs: Long) { out.add(from..untilMs) } })
        val hits = listOf(10.0, 11.2, 12.6, 14.0, 15.4, 16.8).filter { it <= lastHit }.map { (it * 1000).toLong() }
        for (now in 0L..40_000 step 25) {
            val t = now / 1000.0; val seen = t < 11.8 || back != null && t > back
            if (now % 100 == 0L && seen) d.onPose(pose(now, if (t < 11) .8f else .8f + (t - 11).toFloat() * .4f, if (now in 9_800..10_200) .03f + (now - 9_800) / 100 * .16f else .03f))
            if (now in hits) d.onHit(Hit(now, if (now == 10_000L) 20f else 13f))
            d.tick(now)
        }
        d.finish(40_000); return out
    }

    @Test fun runningOutOfThePictureDoesNotEndThePoint() { val p = chase(16.8, 17.5); assertEquals(1, p.size); assertTrue("ends ${p[0].last}", p[0].last >= 16_800 + 2000) }

    @Test fun aPlayerWhoWalksOffDoesNotFilmForever() { val p = chase(11.2, null); assertEquals(1, p.size); assertTrue("ends ${p[0].last}", p[0].last in 14_000..21_000) }
}
