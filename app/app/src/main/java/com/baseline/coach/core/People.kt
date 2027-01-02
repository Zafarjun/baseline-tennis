package com.baseline.coach.core

import kotlin.math.*

/** Someone who played at the near end, known only by their clothes. [look] is described at [People.gap]. */
class Person(val look: FloatArray, val strokes: List<Stroke>)

/** Tells the players near the camera apart by their clothes. In doubles up to four people take turns there, and advice meant for one is no use to another. */
object People {
    /** Numbers in a look: shirt, shorts, head and lower legs, each as brightness and two colours, then where the shoulders were and how tall the player seemed, in picture heights. */
    const val SIZE = 14; private const val CLOTHES = 12
    private val PART = floatArrayOf(1f, 1f, .6f, .8f)
    private const val SAME = 42f
    const val MOST = 4

    /** How different two looks are. Brightness changes with the light, so colour counts for more. */
    fun gap(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in 0 until CLOTHES) s += ((a[i] - b[i]) * (if (i % 3 == 0) .6f else 1.4f) * PART[i / 3]).pow(2); return sqrt(s) }

    fun middle(l: List<FloatArray>) = FloatArray(SIZE) { k -> l.map { it[k] }.sorted()[l.size / 2] }

    /** Groups looks into at most [MOST] people. Returns a typical look for each, most seen first. */
    fun sort(l: List<FloatArray>, most: Int = MOST): List<FloatArray> {
        var c = ArrayList<FloatArray>(); if (l.size < 3) return c
        for (x in l) if (c.none { gap(it, x) < SAME }) c.add(x)
        repeat(6) {
            val g = l.groupBy { x -> c.indices.minByOrNull { gap(c[it], x) }!! }.values.sortedByDescending { it.size }; val next = ArrayList<FloatArray>()
            for (m in g) { val k = middle(m); if (next.none { gap(it, k) < SAME }) next.add(k) }; c = next
        }
        // A player half hidden or blurred makes a look of its own. People who really play are seen often.
        val n = IntArray(c.size); l.forEach { x -> n[c.indices.minByOrNull { gap(c[it], x) }!!]++ }
        return c.filterIndexed { i, _ -> n[i] >= max(3, l.size * 4 / 100) }.take(most)
    }
    fun nearest(c: List<FloatArray>, x: FloatArray): Int? = c.indices.minByOrNull { gap(c[it], x) }?.takeIf { gap(c[it], x) < SAME * 1.6f }

    fun of(strokes: List<Stroke>): List<Person> { val l = strokes.filter { it.look != null }; val c = sort(l.map { it.look!! }); val g = l.groupBy { nearest(c, it.look!!) }
        return c.mapIndexedNotNull { i, x -> g[i]?.let { Person(x, it) } } }

    /**
     * For doubles: how likely it is, clip by clip, that the pair at the near end is the one that stood there first. Null if that cannot be told.
     * [l] holds every look seen near the camera in each clip. Partners take turns there from point to point, but the pairs change ends only
     * after a game or more, so the right way to split everyone into two pairs is the one with the fewest changes. One player can show up
     * as two looks, from the front and from behind, so either side may hold more than two.
     */
    fun ends(l: List<List<FloatArray>>): List<Double>? {
        if (l.size < 6) return null
        // The middle of a second or two is steadier than any single picture.
        val steady = l.map { m -> m.chunked(16).filter { it.size >= 4 }.map { middle(it) } }
        val c = sort(steady.flatten(), 6); if (c.size < 2) return null
        val n = steady.map { m -> DoubleArray(c.size).also { g -> m.forEach { x -> nearest(c, x)?.let { g[it]++ } } } }; val all = DoubleArray(c.size) { i -> n.sumOf { it[i] } }; val sum = all.sum()
        var best = 1e9; var mask = 0
        // Look 0 is in the first group. Every way to place the others is tried.
        for (b in 1 until (1 shl (c.size - 1))) { fun other(i: Int) = i > 0 && b shr (i - 1) and 1 == 1
            if (all.indices.sumOf { if (other(it)) all[it] else 0.0 } < sum * .12) continue
            val others = c.indices.count { other(it) }; if (c.size > 3 && (others < 2 || c.size - others < 2)) continue
            var cost = 0.0; var last = -1.0
            for (g in n) { val w = g.sum(); if (w < 1) continue; val p = g.indices.sumOf { if (other(it)) 0.0 else g[it] } / w; if (last >= 0) cost += abs(p - last); cost += min(p, 1 - p); last = p }
            if (cost < best) { best = cost; mask = b } }
        // Two pairs that kept swapping from one point to the next are not two pairs: everyone seen was on the same side.
        val seen = n.count { it.sum() >= 1 }; if (best > seen * .2) return if (c.size == 2) List(l.size) { .85 } else null
        val p = n.map { g -> val w = g.sum(); (g.indices.sumOf { if (it > 0 && mask shr (it - 1) and 1 == 1) 0.0 else g[it] } + .15) / (w + .3) }
        val first = p.filterIndexed { i, _ -> n[i].sum() >= 1 }.take(3).average() > .5
        return p.map { (if (first) it else 1 - it).coerceIn(.06, .94) }
    }

    /** The strokes of the player the report is about, once they have said which one they are. */
    fun chosen(s: Session): Set<Long>? { val me = s.me ?: return null; val p = of(s.strokes); return p.minByOrNull { gap(it.look, me) }?.strokes?.map { it.tMs }?.toSet() }
}
