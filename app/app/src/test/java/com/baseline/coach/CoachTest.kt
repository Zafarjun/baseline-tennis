package com.baseline.coach

import com.baseline.coach.core.*
import org.junit.Assert.*
import org.junit.Test

class CoachTest {
    private fun stroke(i: Int, type: StrokeType = StrokeType.FOREHAND, drop: Float = .2f, ahead: Float = .3f, finish: Float = .2f, unwind: Float = 50f, stance: Float = .4f, measured: Boolean = true) =
        Stroke(i * 5000L + 2000, type, 4f, drop, stance, 70f, .3f, measured, .5f, true, ahead, 0f, -.5f, 2f, finish, unwind)
    private fun session(l: List<Stroke>, balls: List<Ball> = emptyList(), kind: String = "Match") = Session(java.io.File("none"), Quality.NORMAL, 0, kind, 0, mutableListOf(Clip("a", 0, 1_000_000, 1)), l).also { it.balls = balls }
    private fun titles(s: Session) = Coach.report(s, null).findings.map { it.title }

    @Test fun goodTennisIsPraisedNotCorrected() { val r = Coach.report(session(List(12) { stroke(it) }), null); assertTrue("${r.findings.map { it.title }}", r.findings.isEmpty()); assertTrue(r.strengths.size >= 3) }

    @Test fun saysWhatACoachWouldSay() {
        assertTrue(titles(session(List(12) { stroke(it, ahead = if (it % 2 == 0) -.4f else .3f) })).any { "forward" in it })
        assertTrue(titles(session(List(12) { stroke(it, finish = -.2f) })).any { "full swing" in it })
        assertTrue(titles(session(List(12) { stroke(it, drop = .03f) })).any { "Bend your knees" in it })
        assertTrue(titles(session(List(12) { stroke(it, unwind = 5f) })).any { "Turn your body" in it })
        assertTrue(titles(session(List(12) { stroke(it, type = if (it < 6) StrokeType.BACKHAND else StrokeType.FOREHAND, drop = if (it < 6) .02f else .25f) })).contains("Bend your knees more on the backhand"))
    }

    /** Smaller things fill the list up to three. They never push out a clear pattern, and they never make it longer. */
    @Test fun thereAreUsuallyThreeTips() {
        val l = List(20) { stroke(it, drop = .02f, ahead = if (it % 7 == 0) -.4f else .3f, finish = if (it % 4 == 0) -.2f else .2f, unwind = if (it % 10 < 3) 5f else 50f, stance = if (it % 3 == 0) .1f else .4f) }
        val t = titles(session(l)); assertEquals(t.toString(), 3, t.size); assertEquals("Bend your knees more", t[0])
    }

    @Test fun neverBlamesTheCamera() { val all = List(20) { stroke(it, measured = it < 8) }; assertTrue(Coach.report(session(all), null).findings.none { "picture" in it.title || "camera" in it.detail }) }

    @Test fun neverGuessesFromAFewStrokes() = assertTrue(titles(session(List(4) { stroke(it, drop = 0f, ahead = -1f, finish = -.5f) })).isEmpty())

    private fun ball(i: Int, y: Float, good: Float, kmh: Int = 80, spin: Spin? = Spin.TOPSPIN) = Ball(i * 5000L + 1950, true, false, kmh, spin, 1500, 0f, y, good)
    @Test fun readsTheBallToo() {
        val s = List(20) { stroke(it) }
        assertTrue(titles(session(s, List(20) { ball(it, if (it % 4 == 0) 25f else 21f, if (it % 4 == 0) .05f else .95f) })).any { "topspin" in it })
        assertTrue(titles(session(s, List(20) { ball(it, if (it % 4 == 0) 11.8f else 21f, if (it % 4 == 0) .05f else .95f) })).any { "over the net" in it })
        assertTrue(titles(session(s, List(20) { ball(it, 15f, .95f) })).contains("Hit deeper"))
    }

    @Test fun shotsAreNamedWithSpinAndSpeed() {
        val l = ShotLog.of(session(listOf(stroke(0), stroke(1, StrokeType.BACKHAND), stroke(2)), listOf(ball(0, 20f, .9f), ball(1, 20f, .1f, 65, Spin.FLAT), ball(2, Float.NaN, .5f, 0, null))))
        assertEquals(listOf("Topspin forehand", "Flat backhand", "Forehand"), l.map { it.name }); assertEquals(listOf(80, 65, null), l.map { it.kmh }); assertEquals(listOf(true, false, null), l.map { it.good })
        val k = ShotLog.kinds(l).first { it.type == StrokeType.FOREHAND }; assertEquals(2, k.count); assertEquals(80, k.best); assertEquals(1, k.called)
    }

    @Test fun strokesAndBallsSurviveSaving() { val s = stroke(3).copy(ahead = Float.NaN); assertEquals(s, Stroke.fromJson(s.toJson())); val b = ball(1, 20f, .5f); assertEquals(b, Ball.fromJson(b.toJson())); val n = b.copy(x = Float.NaN, y = Float.NaN, spin = null); assertEquals(n, Ball.fromJson(n.toJson())) }

    /** Walking about swings the arms too, and the start of a serve looks like a forehand. The ball settles it. */
    @Test fun onlySwingsThatHitABallCount() {
        val serve = Ball(2200, true, true, 110, null, 0, 0f, 18f, .9f); val l = listOf(stroke(0), stroke(1), stroke(2), stroke(3, StrokeType.SERVE))
        val s = session(l, listOf(serve, ball(2, 20f, .9f))); assertEquals(listOf(StrokeType.SERVE, StrokeType.FOREHAND, StrokeType.SERVE), ShotLog.strokes(s).map { it.type }); assertEquals(listOf(2000L, 12_000L, 17_000L), ShotLog.strokes(s).map { it.tMs })
        assertEquals("without the ball every swing counts", 4, ShotLog.strokes(session(l)).size)
        assertEquals(110, ShotLog.of(s).first().kmh)
    }
}
