package com.baseline.coach

import com.baseline.coach.core.*
import org.junit.Assert.*
import org.junit.Test

class ScoreTest {
    private fun play(s: String) = s.filter { it != ' ' }.fold(Score()) { a, c -> a.plus(c == 'm') }
    private fun games(s: String) = s.map { if (it == 'm') "mmmm" else "tttt" }.joinToString("")

    @Test fun callsPointsAsOnCourt() {
        assertEquals("0-0, 0-0", play("").toString())
        assertEquals("30-15", play("mtm").call); assertEquals("40-0", play("mmm").call)
        assertEquals("Deuce", play("mmmttt").call); assertEquals("Ad me", play("mmmttt m").call); assertEquals("Ad them", play("mmmttt t").call)
        assertEquals("Deuce", play("mmmttt mt").call); assertEquals("1-0, 0-0", play("mmmttt mm").toString())
    }

    @Test fun winsSetsByTwoGamesOrATiebreak() {
        assertEquals("6-4  0-0", play(games("mmmmmttttm")).gameLine)
        assertEquals("6-5", play(games("mmmmmtttttm")).gameLine); assertEquals("7-5  0-0", play(games("mmmmmtttttmm")).gameLine)
        val six = play(games("mmmmmtttttmt")); assertTrue(six.tiebreak)
        assertEquals("6-1", "mmmmmmt".fold(six) { s, c -> s.plus(c == 'm') }.call)
        assertEquals("7-6  0-0", "mmmmmmtm".fold(six) { s, c -> s.plus(c == 'm') }.gameLine)
        assertEquals("6-6", "mmmmmmtttttt".fold(six) { s, c -> s.plus(c == 'm') }.gameLine.takeLast(3))
    }
}
