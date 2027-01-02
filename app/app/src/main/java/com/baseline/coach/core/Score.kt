package com.baseline.coach.core

/** A point the player marked: [me] is true if player A, the one who starts nearest the camera, won it. */
data class PointResult(val tMs: Long, val me: Boolean)

/** Everything a scoreboard shows. [aServes] is null when the app cannot tell who serves. */
data class Board(val a: String, val b: String, val score: Score, val aServes: Boolean? = null)

/** A tennis score, player A first. Advantage scoring, with a tiebreak at 6-6. */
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

    /** The current game as it is called on court, with the players' names: "30-15", "Deuce", "Advantage Sam". */
    fun call(a: String, b: String): String {
        val (x, y) = points
        if (!tiebreak && x >= 3 && y >= 3) return if (x == y) "Deuce" else "Advantage ${if (x > y) a else b}"
        return labels.let { "${it.first}-${it.second}" }
    }
    /** What a scoreboard shows for each player in the current game: 0, 15, 30, 40 or AD. */
    val labels: Pair<String, String> get() {
        val (x, y) = points
        if (tiebreak) return "$x" to "$y"
        if (x >= 3 && y >= 3) return if (x == y) "40" to "40" else if (x > y) "AD" to "40" else "40" to "AD"
        return NAMES[x] to NAMES[y]
    }
    val gameLine get() = (sets + games).joinToString("  ") { "${it.first}-${it.second}" }
    /** For example "6-4  3-2, 30-15". */
    override fun toString() = "$gameLine, ${call("A", "B")}"

    companion object {
        private val NAMES = listOf("0", "15", "30", "40")
        /** Counts marked points, starting again from any score the player entered by hand. */
        fun of(results: List<PointResult>, fixes: List<Fix> = emptyList()): Score {
            val f = fixes.maxByOrNull { it.tMs }; return results.filter { f == null || it.tMs > f.tMs }.sortedBy { it.tMs }.fold(f?.score ?: Score()) { s, r -> s.plus(r.me) }
        }
    }
}
