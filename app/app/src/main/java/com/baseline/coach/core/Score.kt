package com.baseline.coach.core

/** Who won a point, and when. */
data class PointResult(val tMs: Long, val me: Boolean)

/** A tennis score, always from the filming player's side. Advantage scoring, with a tiebreak at 6-6. */
data class Score(val sets: List<Pair<Int, Int>> = emptyList(), val games: Pair<Int, Int> = 0 to 0, val points: Pair<Int, Int> = 0 to 0) {
    val isStart get() = this == Score()
    val tiebreak get() = games == 6 to 6

    fun plus(me: Boolean): Score {
        val p = if (me) points.first + 1 to points.second else points.first to points.second + 1
        val (a, b) = p
        val need = if (tiebreak) 7 else 4
        if (maxOf(a, b) < need || kotlin.math.abs(a - b) < 2) return copy(points = p)
        val g = if (me) games.first + 1 to games.second else games.first to games.second + 1
        val top = maxOf(g.first, g.second); val gap = kotlin.math.abs(g.first - g.second)
        return if (top == 7 || top == 6 && gap >= 2) Score(sets + g) else Score(sets, g)
    }

    /** The current game as it is called on court: "30-15", "Deuce", "Ad me". */
    val call: String get() {
        val (a, b) = points
        if (tiebreak) return "$a-$b"
        if (a >= 3 && b >= 3) return if (a == b) "Deuce" else if (a > b) "Ad me" else "Ad them"
        return "${NAMES[a]}-${NAMES[b]}"
    }
    val gameLine get() = (sets + games).joinToString("  ") { "${it.first}-${it.second}" }
    /** For example "6-4  3-2, 30-15". */
    override fun toString() = "$gameLine, $call"

    companion object {
        private val NAMES = listOf("0", "15", "30", "40")
        fun of(results: List<PointResult>) = results.sortedBy { it.tMs }.fold(Score()) { s, r -> s.plus(r.me) }
    }
}
