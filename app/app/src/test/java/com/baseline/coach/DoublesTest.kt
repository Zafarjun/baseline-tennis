package com.baseline.coach

import com.baseline.coach.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** What the first doubles matches on a real court taught: the wide lens, four players, and a busy court next door. */
class DoublesTest {
    /** Where the phone stood that day: 5.5 metres behind the baseline, 2 metres up, filming with the wide lens. */
    private val wide = Court.of(doubleArrayOf(.7007, -.053, -5.486, 1.962, .0249, .1763, .004), 16.0 / 9)

    /** White lines on a blue court, as the phone would film them. */
    private fun picture(c: Court, w: Int = 960, h: Int = 540) = ShortArray(w * h) { 90 }.also { s ->
        for (l in Court.lines) for (i in 0..6000) { val t = i / 6000.0; val p = c.see(l.x1 + (l.x2 - l.x1) * t, l.y1 + (l.y2 - l.y1) * t) ?: continue
            val x = (p[1] * h).roundToInt(); val y = (p[2] * h).roundToInt(); for (dx in 0..1) for (dy in 0..1) if (x + dx in 0 until w && y + dy in 0 until h) s[(y + dy) * w + x + dx] = 190 }
    }

    @Test fun findsTheCourtThroughEitherLens() {
        for (c in listOf(wide, Court.of(doubleArrayOf(1.18, .4, -7.5, 2.4, -.03, .10, .0), 16.0 / 9))) { val k = Court.find(picture(c), 960, 540, null, listOf(1.18, .70))!!
            assertEquals(c.f, k.f, .04); assertEquals(c.x, k.x, .3); assertEquals(c.y, k.y, .6); assertEquals(c.z, k.z, .3) }
    }

    /** With the wide lens a near player can look small, so only the place on the court tells the ends apart. */
    @Test fun endsGoByThePlaceOnTheCourt() {
        fun body(x: Double, y: Double): Body { val f = wide.see(x, y)!!; val t = wide.see(x, y, 1.75)!!; return Body(0, (f[1] - .03).toFloat(), t[2].toFloat(), (f[1] + .03).toFloat(), f[2].toFloat(), 1f) }
        val s = Sight(wide, 60f, emptyList(), emptyList(), emptyList(), 1.0 / 720, 1000)
        assertEquals(Side.NEAR, s.side(body(2.0, 1.0))); assertEquals(Side.NEAR, s.side(body(-2.0, 9.0))); assertEquals(Side.FAR, s.side(body(2.0, 15.0))); assertEquals(Side.FAR, s.side(body(-1.0, 24.0)))
        assertNull("someone on the next court", s.side(body(13.0, 20.0)))
    }

    private fun look(vararg c: Float) = FloatArray(People.SIZE) { if (it < 12) c[it / 3] + (if (it % 3 == 1) c[it / 3] / 4 else 0f) else .5f }
    private val four = listOf(look(20f, 150f, 30f, 120f), look(210f, 25f, 30f, 30f), look(120f, 30f, 140f, 30f), look(220f, 60f, 230f, 120f))
    private fun seen(i: Int, k: Int) = FloatArray(People.SIZE) { four[i][it] + if (it < 12) ((k * 7 + it * 3) % 5 - 2).toFloat() else 0f }

    @Test fun partnersAreToldApartByTheirClothes() {
        val p = People.of(List(40) { k -> stroke(k).copy(look = seen(if (k < 20) k % 2 else 2 + k % 2, k)) })
        assertEquals(4, p.size); assertTrue(p.all { it.strokes.size == 10 }); assertTrue(p.all { q -> q.strokes.map { (it.tMs / 1000) % 2 }.distinct().size == 1 })
        assertTrue("one passer-by is not a player", People.of(List(40) { k -> stroke(k).copy(look = seen(if (k == 7) 3 else k % 2, k)) }).size == 2)
    }

    /** Two people practised at the near end: one upright, one low. A match is only held against the practice of the same person. */
    @Test fun aMatchIsComparedWithYourOwnPractice() {
        fun session(at: Long, kind: String) = Session(java.nio.file.Files.createTempDirectory("s").toFile(), Quality.NORMAL, at, kind, doubles = true).apply {
            strokes = List(40) { k -> Stroke(k * 1000L, StrokeType.FOREHAND, 4f + k % 2, if (k % 2 == 0) 0f else .5f, .5f, 60f, 1f, true, reset = k % 2 == 0, look = seen(k % 2, k)) } }
        val practice = session(1, "Practice"); val match = session(2, "Match"); fun lines() = Coach.report(match, practice).comparison.associate { it.label to (it.now to it.other) }
        assertTrue("nobody was picked, so it would mix two people", lines().isEmpty())
        for ((i, p) in People.of(match.strokes).sortedBy { it.strokes.first().tMs }.withIndex()) { match.pick(p); val share = if (i == 0) "100%" else "0%"
            assertEquals(share to share, lines()["Forehands hit upright"]); assertEquals(share to share, lines()["Reset after a shot"]) }
    }

    /** Partners take turns near the camera all the time. Only a change of ends brings two new people. */
    @Test fun pairsShowTheChangeOfEnds() {
        val near = List(8) { it % 2 } + List(8) { 2 + it % 2 } + List(6) { it % 2 }
        val e = People.ends(near.mapIndexed { k, i -> List(10) { seen(i, k + it) } })!!
        near.forEachIndexed { k, i -> if (i < 2) assertTrue("clip $k: ${e[k]}", e[k] > .8) else assertTrue("clip $k: ${e[k]}", e[k] < .2) }
    }
    private fun stroke(i: Int) = Stroke(i * 1000L, StrokeType.FOREHAND, 5f, .1f, .5f, 60f, 1f, true)

    /** The near player at ([x], [y]) on the court, with or without a hand up. */
    private fun player(t: Long, x: Double, y: Double, up: Boolean) = Pose(t, List(17) { i -> val z = when (i) { 0 -> 1.6; in 1..4 -> 1.62; 5, 6 -> 1.4; 7, 8 -> 1.1; 9 -> if (up) 2.2 else .9; 10 -> .9; 11, 12 -> .9; 13, 14 -> .5; else -> .05 }; wide.see(x, y, z)!!.let { Pt(it[1].toFloat(), it[2].toFloat(), .9f) } }, 16f / 9)
    private fun start(served: Boolean, server: Side, x: Double, y: Double, up: Boolean) = Seen(0, 5000, 9000, served, server, .5, if (served) .9 else 0.0, .1).with((0..40).map { player(3000 + it * 70L, x, y, up && it in 20..32) }, wide).checked()

    /** Who serves shows in what the near player does, even in doubles, where a server may stand almost as wide as a receiver. */
    @Test fun standingAndReachingTellWhoServes() {
        start(false, Side.FAR, -3.4, .9, false).let { assertEquals(Side.FAR, it.server); assertTrue(it.right < .2 && it.known > .9 && it.idle < .3) }
        start(false, Side.FAR, 2.6, .3, false).let { assertEquals(Side.FAR, it.server); assertTrue(it.right > .8) }
        start(true, Side.NEAR, -2.9, .1, true).let { assertEquals(Side.NEAR, it.server); assertTrue(it.served && it.right < .2 && it.fault > .8) }
        assertEquals("a ball knocked away while waiting is no fault", 0.0, start(true, Side.NEAR, -3.3, -.2, false).fault, 0.0)
        assertTrue("bouncing the ball before the serve", start(false, Side.FAR, .5, -.3, false).idle > .8)
        assertTrue("walking past the net", start(false, Side.FAR, 1.0, 9.0, false).stood == null)
        val s = start(false, Side.FAR, -3.4, .9, false); assertEquals(s.stood, Seen.fromJson(s.toJson()).stood)
    }

    /** The player gave the first point away, and there was a long pause after it. It still counts. */
    @Test fun aPointThePlayerGaveIsNeverDropped() {
        fun seen(t: Long, right: Double, near: Double, hand: Boolean?) = Seen(t, t, t + 8000, true, Side.FAR, right, .02, near, null, hand)
        val r = Scorer.rule(listOf(seen(56_000, .05, .9, false), seen(163_000, .95, .1, true), seen(183_000, .05, .9, true), seen(236_000, .9, .9, null)))
        assertEquals(listOf(false, true, true), r.take(3).map { it.a }); assertTrue("${r.last().after}", r.last().after.points.first >= 2)
    }
}
