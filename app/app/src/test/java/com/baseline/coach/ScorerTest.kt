package com.baseline.coach

import com.baseline.coach.core.*
import org.junit.Assert.*
import org.junit.Test

class ScorerTest {
    private var t = 0L
    /** A rally as the camera would see it: who served from which side, and how clear the result was. Player A is near unless [far]. */
    private fun rally(aServes: Boolean, right: Boolean, aWon: Boolean?, clear: Double = .9, swapped: Boolean = false, gap: Long = 20_000): Seen {
        t += gap; val near = aWon == null || aWon != swapped; val from = t; t += 6000
        return Seen(from, from, t, true, if (aServes != swapped) Side.NEAR else Side.FAR, if (right) .95 else .05, if (aWon == null) .95 else .02, if (aWon == null) .05 else if (near) clear else 1 - clear)
    }
    /** Plays points in order, "a" or "b" for the winner, with the right server and side for each. */
    private fun play(won: String, clear: Double = .9): List<Seen> {
        t = 0; var s = Score(); var aServes = true; var swapped = false
        return won.map { c -> val even = (s.points.first + s.points.second) % 2 == 0; val r = rally(aServes, even, c == 'a', clear, swapped); val n = s.plus(c == 'a')
            if (n.games != s.games || n.sets != s.sets) { aServes = !aServes; if ((n.games.first + n.games.second) % 2 == 1) swapped = !swapped }; s = n; r }
    }

    /** The clothes show that the players changed ends after the first game. */
    @Test fun clearPointsAddUp() { val r = Scorer.rule(play("aabaa" + "bbb").mapIndexed { i, s -> s.copy(aNear = if (i < 5) .95 else .05) }); assertEquals(Score(games = 1 to 0, points = 0 to 3), r.last().after); assertEquals("1-0, 0-40", r.last().after.toString()); assertTrue(r.map { "%.2f".format(it.sure) }.toString(), r.all { it.sure > .7 }) }

    /** After an odd number of games the players change ends, so the same end now belongs to someone else. */
    @Test fun followsTheChangeOfEnds() { val r = Scorer.rule(play("aaaa" + "bbbb" + "aaaa")); assertEquals(2 to 1, r.last().after.games); assertTrue(r[3].aNear); assertFalse(r[5].aNear) }

    @Test fun aFaultIsNotAPointButTwoAre() {
        t = 0; val l = listOf(rally(true, true, null), rally(true, true, true, gap = 8000), rally(true, false, null), rally(true, false, null, gap = 8000), rally(true, true, true))
        val r = Scorer.rule(l); assertTrue(r[0].fault && r[0].a == null); assertEquals(false, r[3].a); assertEquals(2 to 1, r.last().after.points)
    }

    /** One rally that could not be seen is settled by the side of the next serves. */
    @Test fun thePlayersWordIsFinal() {
        val l = play("abab", clear = .6); val r = Scorer.rule(l.mapIndexed { i, s -> s.copy(hand = i % 2 == 1) }); assertEquals(listOf(false, true, false, true), r.map { it.a }); assertTrue(r.all { it.sure > .99 })
    }

    @Test fun aCorrectedScoreCountsOnFromThere() {
        val l = play("aab"); val at = Score(listOf(6 to 4), 2 to 1, 1 to 0); val r = Scorer.rule(l, listOf(Fix(l[1].endMs + 1000, at)))
        assertEquals(at, r[1].after); assertEquals(Score(listOf(6 to 4), 2 to 1, 1 to 1), r[2].after)
        assertEquals(at, Scorer.rule(l, listOf(Fix(0, at)))[0].before)
        assertEquals(at, Scorer.rule(l, listOf(Fix(l[2].endMs + 90_000, at))).last().after)
    }

    @Test fun nothingSeenIsNothingScored() = assertTrue(Scorer.rule(emptyList()).isEmpty())

    private fun shot(by: Side, ms: Long, serve: Boolean = false) = Shot(by, ms, null, emptyList(), emptyList(), 0f, ms + 800, serve)
    private fun exchange(from: Long, to: Long, by: Side = Side.NEAR, right: Double = .9, fault: Double = .02, served: Boolean = true) = Exchange(listOf(shot(by, from, served)), served, right, fault, .5, End.WINNER, shot(by, from), from, to)
    private fun hits(vararg ms: Long) = ms.map { Hit(it, 20f) }

    @Test fun twoPointsInOneVideoAreParted() {
        val c = Umpire.cuts(40_000, listOf(exchange(3000, 12_000), exchange(28_000, 35_000, right = .1)), emptyList())!!
        assertEquals(listOf(0L..15_000L, 25_000L..40_000L), c)
        // If something was hit in between, nothing is thrown away.
        val kept = Umpire.cuts(40_000, listOf(exchange(3000, 12_000), exchange(28_000, 35_000, right = .1)), hits(17_000, 19_000, 21_000))!!
        assertEquals(0L, kept[0].first); assertEquals(kept[0].last, kept[1].first); assertEquals(40_000L, kept[1].last)
    }

    @Test fun aSecondServeStaysWithTheFirst() {
        assertNull(Umpire.cuts(30_000, listOf(exchange(3000, 4500, fault = .95), exchange(14_000, 22_000)), emptyList()))
        assertNull("even if the fault was not clear", Umpire.cuts(30_000, listOf(exchange(3000, 4500, fault = .3), exchange(14_000, 22_000)), emptyList()))
    }
    @Test fun anOrdinaryRallyIsLeftWhole() { assertNull(Umpire.cuts(20_000, listOf(exchange(3000, 15_000)), emptyList())); assertNull(Umpire.cuts(20_000, listOf(exchange(3000, 9000), exchange(13_000, 15_000, served = false)), emptyList())) }

    @Test fun clothesTellWhoIsNear() {
        val red = FloatArray(6) { if (it % 3 == 2) 200f else 90f }; val blue = FloatArray(6) { if (it % 3 == 1) 190f else 110f }
        val p = Umpire.ends(listOf(red, red, red, blue, blue, red, blue))!!; assertTrue(p[1] > .9 && p[5] > .9 && p[3] < .1 && p[6] < .1)
        val same = Umpire.ends(List(8) { red })!!; assertTrue(same.all { it in .6..<.9 }); assertNull(Umpire.ends(listOf(red, blue)))
    }

    @Test fun spinHasADirectionAndALimit() {
        assertEquals(0.0, Ball.spin(.0, 25.0), 1.0); assertTrue(Ball.spin(.3, 22.0) in 800.0..3800.0); assertTrue(Ball.spin(-.3, 22.0) < -800); assertTrue(Ball.spin(5.0, 22.0) <= 3800)
    }
}
