package com.baseline.coach.core

import kotlin.math.*

/**
 * What was seen of one serve and rally, ready for scoring. Times are from the start of the session. [near] is the chance that the player
 * nearest the camera won it, [fault] that it was only a fault, [aNear] that player A was the near one (null if the players look alike).
 * [right] is how likely the serve came from the deuce side. [hand] is the winner the player marked: true for player A.
 * [stood] is how far right of the centre, in metres, the near player stood when it began, or null if they were not standing where a point starts.
 * [arm] is true if they had a hand above their head for a while, as in a serve.
 */
class Seen(val clip: Long, val tMs: Long, val endMs: Long, val served: Boolean, val server: Side, val right: Double, val fault: Double, val near: Double, val aNear: Double? = null, val hand: Boolean? = null, val stood: Double? = null, val arm: Boolean = false) {
    fun copy(clip: Long = this.clip, aNear: Double? = this.aNear, hand: Boolean? = this.hand, stood: Double? = this.stood, arm: Boolean = this.arm) = Seen(clip, tMs, endMs, served, server, right, fault, near, aNear, hand, stood, arm)

    /** How sure it is who served. */
    val known: Double get() = if (served) if (stood != null) .97 else .94 else if (stood != null) .92 else .5
    /** The chance that this was not part of any point, such as a ball knocked back to the server. */
    val idle: Double get() = if (served) .04 else if (stood == null) .6 else if (server == Side.NEAR) .85 else READY

    /**
     * Corrects what the ball seemed to show by what the near player did. Whoever serves lifts a hand above the head, and whoever waits for a serve
     * stands still, well to the side it will come to. A ball bounced or knocked away can look like a serve, and a serve from far away is easily missed.
     */
    fun checked(): Seen {
        val x = stood ?: return this
        val by = if (arm || abs(x) < SERVING) Side.NEAR else Side.FAR
        val right = 1 / (1 + exp(-(odds(right) * (if (served && server == by) 1.0 else .4) + (x / .4).coerceIn(-2.5, 2.5))))
        fun seen(served: Boolean, fault: Double, near: Double) = Seen(clip, tMs, endMs, served, by, right, fault, near, aNear, hand, x, arm)
        return if (arm) seen(true, if (served && server == by) fault else .05, near)
            else if (by == Side.NEAR) seen(false, 0.0, .5)   // at the server's place, but not serving yet
            else if (served && server != by) seen(false, 0.0, .5 + (near - .5) * .6)
            else seen(served, fault, near)
    }
    private fun odds(p: Double): Double { val q = p.coerceIn(.05, .95); return ln(q / (1 - q)) }
    /** Adds what the near player did around the start, for [stood] and [arm]. */
    fun with(poses: List<Pose>, court: Court): Seen {
        fun place(p: Pose) = court.ground(p.mid(15, 16).x.toDouble(), p.footY.toDouble())
        // A hand up for three pictures or more, by someone at the baseline. A single high ball does not last that long.
        val up = poses.count { p -> p.tMs in tMs - 1200..tMs + 700 && (p.k[0].y - minOf(p.k[9].y, p.k[10].y)) / p.length > .15f && place(p)?.let { it[1] in -4.0..1.5 } == true } >= 3
        var l = poses.filter { it.tMs in tMs - 1600..tMs + 150 && it.feetSeen }; if (l.size < 4) l = poses.filter { it.tMs in tMs - 1600..tMs + 500 && it.feetSeen }
        val g = l.mapNotNull { place(it) }; if (g.size < 3) return copy(stood = null, arm = false)
        val xs = g.map { it[0] }.sorted(); val x = xs[xs.size / 2]; val y = g.map { it[1] }.sorted()[g.size / 2]; val still = xs[xs.size * 9 / 10] - xs[xs.size / 10] < 1.6
        return copy(stood = x.takeIf { up || still && abs(x) < 6.5 && y > -4 && y < if (abs(x) < SERVING) 1.5 else 4.5 }, arm = up)
    }
    fun toJson(): org.json.JSONObject = org.json.JSONObject().put("clip", clip).put("t", tMs).put("end", endMs).put("served", served).put("far", server == Side.FAR).put("right", right).put("fault", fault).put("near", near).also { o -> aNear?.let { o.put("aNear", it) }; stood?.let { o.put("stood", it) }; if (arm) o.put("arm", true) }
    companion object {
        /** Servers stand closer to the centre than this, in metres, and receivers further away. */
        private const val SERVING = 1.75
        private const val READY = .2
        fun fromJson(o: org.json.JSONObject) = Seen(o.getLong("clip"), o.getLong("t"), o.getLong("end"), o.getBoolean("served"), if (o.getBoolean("far")) Side.FAR else Side.NEAR, o.getDouble("right"), o.getDouble("fault"), o.getDouble("near"), if (o.has("aNear")) o.getDouble("aNear") else null, null, if (o.has("stood")) o.getDouble("stood") else null, o.optBoolean("arm"))
    }
}

/** What one rally meant for the score. [a] is who won the point, or null for a fault or a rally that did not count. [sure] runs from 0 to 1. */
class Ruling(val seen: Seen, val a: Boolean?, val fault: Boolean, val sure: Double, val aServed: Boolean, val aNear: Boolean, val before: Score, val after: Score, val aServesNext: Boolean)

/** The score the player said was right at a moment. */
data class Fix(val tMs: Long, val score: Score)

/**
 * Finds the story of the match that best explains everything seen. One rally is often unclear, but tennis has rules: one player serves a
 * whole game, serves alternate between the right and the left, and a fault is followed by another serve from the same side. All the
 * ways the match could have gone are followed at once, and the likeliest wins.
 */
object Scorer {
    private data class State(val score: Score, val aServes: Boolean, val aNear: Boolean, val second: Boolean, val warm: Boolean = false)
    private class Way(val a: Boolean?, val to: State, val p: Double, val fault: Boolean = false)
    private class Link(val from: Int, val to: Int, val p: Double, val a: Boolean?, val fault: Boolean, val before: State)
    private const val WIDTH = 220; private const val EARLY_MS = 20_000L
    /** How often a point is missed in a long gap, for each way it could have gone, and how often a match starts again after a few points. */
    private const val MISSED = .04; private const val AGAIN = .01

    fun rule(all: List<Seen>, fixes: List<Fix> = emptyList()): List<Ruling> {
        val l = all.map { it.checked() }
        if (l.isEmpty()) return emptyList()
        var states = listOf(true, false).flatMap { a -> listOf(State(Score(), a, true, false), State(Score(), a, true, false, true)) }; var p = DoubleArray(4) { ln(.25) }
        // The first point may have been played before the recording began, or before the phone was set up.
        if (l[0].tMs > EARLY_MS) { val more = listOf(true, false).flatMap { a -> listOf(true, false).map { State(Score().plus(it), a, true, false) } }; states = states + more; p += DoubleArray(4) { ln(.02) } }
        val layers = ArrayList<List<State>>(); val links = ArrayList<List<Link>>(); val todo = fixes.sortedBy { it.tMs }.toMutableList()
        // A score entered before the first rally is where the match starts.
        todo.lastOrNull { it.tMs < l[0].tMs }?.let { f -> states = listOf(true, false).map { State(f.score, it, true, false) }; p = DoubleArray(2) { ln(.5) }; todo.removeAll { it.tMs < l[0].tMs } }
        layers.add(states); var last: Seen? = null
        val firstMark = l.firstOrNull { it.hand != null }?.tMs ?: Long.MAX_VALUE
        for ((n, e) in l.withIndex()) {
            val to = LinkedHashMap<State, Int>(); val sum = ArrayList<Double>(); val out = ArrayList<Link>()
            for (i in states.indices) for ((s, c) in before(states[i], e, last, e.tMs > firstMark)) {
                val w = p[i] + c; if (w < -1e8) continue
                for (x in after(s, e)) { if (x.p <= 1e-9) continue
                    val k = to.getOrPut(x.to) { sum.add(-1e18); sum.size - 1 }; out.add(Link(i, k, c + ln(x.p), x.a, x.fault, s)); sum[k] = plus(sum[k], w + ln(x.p)) }
            }
            // The player's own word about the score is final.
            val until = l.getOrNull(n + 1)?.tMs ?: Long.MAX_VALUE; val fix = todo.lastOrNull { it.tMs < until }; todo.removeAll { it.tMs < until }
            var keep = to.entries.sortedByDescending { sum[it.value] }.take(WIDTH); val top = sum.max()
            var extra: List<State> = emptyList()
            if (fix != null) { val same = keep.filter { it.key.score == fix.score }; if (same.isNotEmpty()) keep = same else { extra = keep.take(6).map { it.key.copy(score = fix.score, second = false, warm = false) }.distinct(); } }
            val kept: List<State>; val np: DoubleArray; val map = HashMap<Int, Int>()
            if (extra.isNotEmpty()) { kept = extra; np = DoubleArray(extra.size) { ln(1.0 / extra.size) }; for (en in to.entries) map[en.value] = extra.indexOfFirst { it.aServes == en.key.aServes && it.aNear == en.key.aNear }.coerceAtLeast(0) }
            else { kept = keep.map { it.key }; np = DoubleArray(keep.size) { sum[keep[it].value] - top }; keep.forEachIndexed { k, en -> map[en.value] = k } }
            links.add(out.mapNotNull { k -> map[k.to]?.let { Link(k.from, it, k.p, k.a, k.fault, k.before) } }); states = kept; p = np; layers.add(kept); last = e
        }
        return read(l, layers, links)
    }

    /** Forward and backward over every story, then the single best one, with how much of the total agrees with each step. */
    private fun read(l: List<Seen>, layers: List<List<State>>, links: List<List<Link>>): List<Ruling> {
        val n = l.size; val f = Array(n + 1) { DoubleArray(layers[it].size) { -1e18 } }; val b = Array(n + 1) { DoubleArray(layers[it].size) { -1e18 } }
        val v = Array(n + 1) { DoubleArray(layers[it].size) { -1e18 } }; val back = Array(n) { arrayOfNulls<Link>(layers[it + 1].size) }
        f[0].fill(0.0); v[0].fill(0.0); b[n].fill(0.0)
        for (i in 0 until n) for (k in links[i]) { f[i + 1][k.to] = plus(f[i + 1][k.to], f[i][k.from] + k.p); val w = v[i][k.from] + k.p; if (w > v[i + 1][k.to]) { v[i + 1][k.to] = w; back[i][k.to] = k } }
        for (i in n - 1 downTo 0) for (k in links[i]) b[i][k.from] = plus(b[i][k.from], b[i + 1][k.to] + k.p)
        var at = v[n].indices.maxByOrNull { v[n][it] }!!; val out = ArrayList<Ruling>()
        for (i in n - 1 downTo 0) { val k = back[i][at] ?: break; var all = -1e18; var same = -1e18
            for (q in links[i]) { val w = f[i][q.from] + q.p + b[i + 1][q.to]; all = plus(all, w); if (q.a == k.a) same = plus(same, w) }
            out.add(Ruling(l[i], k.a, k.fault, exp(same - all).coerceIn(0.0, 1.0), k.before.aServes, k.before.aNear, k.before.score, layers[i + 1][at].score, layers[i + 1][at].aServes)); at = k.from }
        out.reverse()
        // Anything before the last fresh start was not part of the match.
        val start = (1 until out.size).lastOrNull { i -> out[i].before.isStart && !out[i - 1].after.isStart } ?: return out
        return out.mapIndexed { i, r -> if (i >= start) r else Ruling(r.seen, null, r.fault, r.sure, r.aServed, r.aNear, Score(), Score(), r.aServesNext) }
    }

    private fun plus(a: Double, b: Double): Double { val m = max(a, b); return if (m < -1e17) m else m + ln(exp(a - m) + exp(b - m)) }

    private fun State.next(a: Boolean): State { val s = score.plus(a); return if (s.games == score.games && s.sets == score.sets) copy(score = s, second = false, aServes = if (score.tiebreak && (s.points.first + s.points.second) % 2 == 1) !aServes else aServes) else copy(score = s, second = false, aServes = !aServes) }

    /** What may have happened since the last rally that was not filmed: the players changed ends, a point was missed, someone else took over serving. */
    private fun before(s: State, e: Seen, last: Seen?, marked: Boolean): List<Pair<State, Double>> {
        if (s.warm) return listOf(s to ln(.7) + ln(if (e.served) .05 else if (e.idle < .3) .12 else .7), s.copy(warm = false) to ln(.3) + fits(s, e, 60.0, null))
        val gap = (e.tMs - (last?.endMs ?: 0)) / 1000.0; val out = ArrayList<Pair<State, Double>>()
        val s1 = if (s.second && gap > 45) s.copy(second = false) else s
        val started = s.score.points == 0 to 0 && !s.second; val odd = (s.score.games.first + s.score.games.second) % 2 == 1
        val swap = if (last == null) 0.0 else if (started && odd) .25 else if (started) .03 else .002
        for (ends in listOf(false, true)) { val q = if (ends) swap else 1 - swap; if (q <= 0) continue
            val t = if (ends) s1.copy(aNear = !s1.aNear) else s1
            val seen = e.aNear?.let { ln((if (t.aNear) it else 1 - it).coerceIn(.01, .99)) } ?: 0.0
            out.add(t to ln(q) + seen)
            if (started && last != null) out.add(t.copy(aServes = !t.aServes) to ln(q * .2) + seen)
            // A point that the recording missed.
            if (last != null && gap > 12) for (a in listOf(true, false)) out.add(t.next(a) to ln(q * MISSED * (if (gap > 20) 1.0 else .4)) + seen)
        }
        // What looked like the first points may have been a knock-about before the real start.
        // Not once the player has given a point: then they know it has started.
        if (!marked && last != null && gap > 50 && s.score.sets.isEmpty() && s.score.games == 0 to 0 && !(s.score.isStart && !s.second)) for (a in listOf(true, false)) out.add(State(Score(), a, s.aNear, false) to ln(AGAIN))
        return out.map { (t, c) -> t to c + fits(t, e, gap, last) }
    }

    /** How well the server, the side and the pause agree with the state of the match. */
    private fun fits(s: State, e: Seen, gap: Double, last: Seen?): Double {
        if (!e.served && e.stood == null) return ln(.15)
        val side = if (s.aServes == s.aNear) Side.NEAR else Side.FAR; val even = (s.score.points.first + s.score.points.second) % 2 == 0; val known = e.known
        var c = ln(if (e.served) .85 else .4) + ln(if (side == e.server) known else 1 - known) + ln((if (even) e.right else 1 - e.right).coerceIn(.05, .95))
        if (last != null) c += if (s.second) ln(if (gap < 25) .9 else .3) else if (gap < 6) ln(.12) else 0.0
        return c
    }

    /** The ways a rally can have gone: a fault, a point to either side, or nothing that counts. */
    private fun after(s: State, e: Seen): List<Way> {
        e.hand?.let { return listOf(Way(it, s.copy(warm = false).next(it), 1.0)) }
        if (s.warm) return listOf(Way(null, s, 1.0))
        val out = ArrayList<Way>(); val f = if (e.served) e.fault.coerceIn(.02, .97) else 0.0
        // Chance that the near player won, if it was not a fault.
        val near = ((e.near - if (e.server == Side.FAR) e.fault else 0.0) / (1 - e.fault).coerceAtLeast(.02)).coerceIn(.04, .96)
        val skip = e.idle
        out.add(Way(null, s, skip))
        out.add(if (s.second) Way(!s.aServes, s.next(!s.aServes), (1 - skip) * f, true) else Way(null, s.copy(second = true), (1 - skip) * f, true))
        val a = if (s.aNear) near else 1 - near
        out.add(Way(true, s.next(true), (1 - skip) * (1 - f) * a)); out.add(Way(false, s.next(false), (1 - skip) * (1 - f) * (1 - a)))
        return out
    }
}
