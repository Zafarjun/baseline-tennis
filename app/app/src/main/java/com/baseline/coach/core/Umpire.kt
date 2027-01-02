package com.baseline.coach.core

import kotlin.math.*

/** How a point, or a serve, ended. */
enum class End(val label: String) { WINNER("Winner"), ACE("Ace"), NET("Into the net"), LONG("Long"), WIDE("Wide"), FAULT("Fault"), UNKNOWN("Not sure") }

/**
 * One serve and the rally after it. [near] is how likely it is that the player nearest the camera won it, from 0 to 1.
 * [right] is how likely it was served from the right of the centre mark, the deuce side. Times are milliseconds from the start of the clip.
 */
class Exchange(val shots: List<Shot>, val served: Boolean, val right: Double, val fault: Double, val near: Double, val end: End, val last: Shot, val fromMs: Long, val toMs: Long) {
    val server get() = shots.first().by
    val deuce: Boolean? get() = if (abs(right - .5) < .15) null else right > .5
}

/** Calls balls in or out and decides who won each exchange. */
object Umpire {
    /** Two exchanges are at least this far apart: nobody serves again sooner. */
    const val PAUSE_MS = 2600L
    /** How far to believe a landing that was only worked out, and the chance that a last shot was good if nobody saw it land. */
    private const val GUESS = .6; private const val LAST = .3
    private const val LINE = .05   // the ball may touch the line

    fun judge(r: Rally, doubles: Boolean): List<Exchange> {
        val groups = ArrayList<MutableList<Shot>>()
        for (h in r.shots) { val p = groups.lastOrNull()?.last()
            // A serve starts a new exchange, and so does anything after a long silence.
            if (p == null || h.serve && h.tMs - groups.last().first().tMs > PAUSE_MS && (h.tMs - p.endMs > 700 || h.by == groups.last().first().by && h.tMs - p.tMs > PAUSE_MS) || h.tMs - p.endMs > 3200) groups.add(mutableListOf(h)) else groups.last().add(h) }
        return groups.mapNotNull { decide(it, doubles, r.s) }
    }

    /** What a clip says about the score. */
    fun evidence(c: Clip, l: List<Exchange>) = l.map { e -> Seen(c.startMs, c.startMs + e.fromMs, c.startMs + e.toMs, e.served, e.server, e.right, e.fault.coerceIn(0.0, 1.0), e.near.coerceIn(0.0, 1.0)) }

    /**
     * Where to cut a video that holds more than one point, as stretches to keep, or null to leave it whole. A new point starts with a serve,
     * unless the serve before came from the same side and hardly anything followed it. Time spent fetching balls or changing sides is left out, but only when nothing was hit in it.
     */
    fun cuts(lengthMs: Long, l: List<Exchange>, hits: List<Hit>): List<LongRange>? {
        val out = ArrayList<LongRange>(); var from = 0L
        for ((a, b) in l.zipWithNext()) {
            val gap = b.fromMs - a.toMs; if (!b.served || gap < 3500) continue
            // The side changes with every point, so two serves from the same side are a first and a second serve.
            val again = (a.fault > .5 || a.served && a.shots.size <= 2) && a.server == b.server && abs(a.right - b.right) < .5 && gap < 25_000; if (again) continue
            val end = a.toMs + KEEP_MS; val start = b.fromMs - KEEP_MS
            if (start - end > 2000 && hits.count { it.level >= 12f && it.tMs in end..start } < 3) { out.add(from..end); from = start }
            else { val mid = max((a.toMs + b.fromMs) / 2, start); out.add(from..mid); from = mid }
        }
        if (out.isEmpty()) return null
        out.add(from..lengthMs); return out
    }
    const val KEEP_MS = 3000L
    private const val SAME = 24f

    /**
     * From the clothes of the near player in each clip, how likely it is the same person as in the first. If every clip shows the same clothes,
     * nobody changed ends, or both players are dressed alike: likely enough to lean on, not to be certain of. Null if the clothes say nothing.
     */
    fun ends(l: List<FloatArray>): List<Double>? {
        if (l.size < 6) return null
        fun gap(a: FloatArray, b: FloatArray) = sqrt(a.indices.sumOf { ((a[it] - b[it]) * (if (it % 3 == 0) .6f else 1.4f)).toDouble().pow(2) })
        var a = l[0]; var b = l.maxByOrNull { gap(it, a) }!!; var g = BooleanArray(l.size)
        repeat(8) { g = BooleanArray(l.size) { gap(l[it], a) <= gap(l[it], b) }
            fun mid(x: Boolean): FloatArray? = l.filterIndexed { i, _ -> g[i] == x }.takeIf { it.isNotEmpty() }?.let { m -> FloatArray(6) { k -> m.map { it[k] }.sorted()[m.size / 2] } }
            a = mid(true) ?: a; b = mid(false) ?: b }
        val spread = l.indices.map { gap(l[it], if (g[it]) a else b) }.sorted()[l.size / 2].coerceAtLeast(3.0); val apart = gap(a, b)
        if (g.count { it } < 2 || g.count { !it } < 2 || apart < 30 || apart < 3.5 * spread) {
            val m = FloatArray(6) { k -> l.map { it[k] }.sorted()[l.size / 2] }; return if (l.count { gap(it, m) < SAME } >= l.size * .8) List(l.size) { .85 } else null }
        return l.map { 1 / (1 + exp((gap(it, a) - gap(it, b)) / (apart * .15))) }
    }

    private fun below(v: Double, limit: Double, sd: Double) = 1 / (1 + exp(-1.7 * (limit - v) / sd.coerceAtLeast(.04)))
    private fun within(v: Double, lo: Double, hi: Double, sd: Double) = (below(v, hi, sd) - below(v, lo, sd)).coerceIn(0.0, 1.0)

    /** Where a shot came down: seen, or worked out from its flight. */
    fun landing(h: Shot): Bounce? {
        h.bounce?.let { return it }
        val a = h.arcs.lastOrNull() ?: return null
        var t = a.tm; val lo = a.at(a.from)[2]; if (lo < 0) return null
        while (t < a.to + 2.5) { val q = a.at(t)
            if (q[2] <= Arc.RADIUS) { val late = a.unsure(2, t) / abs(q[5]).coerceAtLeast(1.0); return Bounce((t * 1000).toLong(), q[0], q[1], hypot(a.unsure(0, t), late * q[3]) + .1, hypot(a.unsure(1, t), late * q[4]) + .3) }
            t += .01 }
        return null
    }

    /** The chance that a shot was good, and what was wrong with it if not. */
    fun call(h: Shot, serve: Boolean, doubles: Boolean, deuce: Boolean?): Pair<Double, End> {
        val b = landing(h) ?: return .6 to End.UNKNOWN
        // Measure from the hitter's side, so the same numbers serve both ends.
        val y = if (h.by == Side.NEAR) b.y else Court.LENGTH - b.y; val x = if (h.by == Side.NEAR) b.x else -b.x
        val half = (if (doubles && !serve) Court.DOUBLES else Court.SINGLES) + LINE; val deep = (if (serve) Court.LENGTH - Court.SERVICE else Court.LENGTH) + LINE
        val over = 1 - below(y, Court.NET - .1, b.sdY.coerceIn(.2, .6)); val short = below(y, deep, b.sdY)
        // From the right-hand side a serve must land in the left box, and the other way round.
        val across = if (serve && deuce != null) within(x, if (deuce) -half else -.05, if (deuce) .05 else half, max(b.sdX, .12)) else within(x, -half, half, max(b.sdX, .06))
        val end = listOf(over to End.NET, short to End.LONG, across to End.WIDE).minByOrNull { it.first }!!.second
        return over * short * across to end
    }

    /** How likely it is that a serve came from the right of the centre mark, as the server sees it. Uses where the server stood and where the ball went. */
    private fun side(h: Shot, s: Sight): Double {
        val c = s.court ?: return .5; var votes = 0.0; val near = h.by == Side.NEAR; val a = h.arcs.firstOrNull()
        val ball = a?.at(a.from)?.let { c.see(it[0], it[1], it[2]) }
        if (near) s.hitter(Side.NEAR, h.tMs, 250, (ball?.get(1) ?: (c.aspect / 2)).toFloat(), (ball?.get(2) ?: .6).toFloat())?.let { b -> val x = (b.x1 + b.x2) / 2.0; val d = c.ray(x, .5); votes += ((c.x + d[0] * (-.3 - c.y) / d[1]) / .5).coerceIn(-3.0, 3.0) }
        if (a != null) { val q = a.at(a.from); val away = q[4] / abs(q[4]).coerceAtLeast(.1); votes += (if (near) q[0] else -q[0]).div(.6).coerceIn(-1.5, 1.5); votes -= (q[3] / abs(q[4]).coerceAtLeast(1.0) * away / .08).coerceIn(-1.5, 1.5) * (if (near) 1 else -1) * away }
        landing(h)?.let { b -> votes -= ((if (near) b.x else -b.x) / 1.2).coerceIn(-1.5, 1.5) * .8 }
        return 1 / (1 + exp(-1.1 * votes))
    }

    /** True if the other player was next to the ball after it landed. */
    private fun reached(h: Shot, s: Sight): Boolean {
        val b = h.bounce ?: return false; val a = h.arcs.lastOrNull() ?: return false; val c = s.court ?: return false
        return s.bodies.any { q -> val t = q.tMs / 1000.0; s.side(q) == h.by.other && q.tMs in b.tMs + 80..b.tMs + 900 && t <= a.to + .1 && a.at(t).let { c.see(it[0], it[1], it[2]) }?.let { p ->
            val tall = (q.y2 - q.y1).coerceAtLeast((.05 * c.f).toFloat()); hypot(max(0.0, max(q.x1 - p[1], p[1] - q.x2)), max(0.0, max(q.y1 - p[2], p[2] - q.y2))) < tall * .35 } == true }
    }

    private fun decide(l: List<Shot>, doubles: Boolean, s: Sight): Exchange? {
        val n = l.size; val first = l[0]; if (n == 1 && !first.serve && first.arcs.size < 2) return null
        val right = side(first, s); val deuce = if (abs(right - .5) < .15) null else right > .5
        // A landing that was not seen is only a guess. For the last shot it counts against it: a good ball is usually seen to land, and one that hits the net is not.
        val c = l.mapIndexed { i, h -> call(h, i == 0 && h.serve, doubles, deuce).let { (p, e) -> if (h.bounce != null) p to e else (GUESS * p + (1 - GUESS) * if (i == n - 1) LAST else .8).let { q -> q to if (i == n - 1 && q < .5 && p > .5) End.NET else e } } }
        // Players often hit a ball that was already out, but rarely play on for long after it.
        fun playedOn(k: Int) = when (k) { 0 -> 1.0; 1 -> .45; 2 -> .10; 3 -> .03; else -> .005 }
        // A player standing by the ball who does not play it has usually seen it go out, or missed it: not clear either way.
        val by = reached(l[n - 1], s)
        // If the recording stops right after the last shot, what came next is not known.
        val cut = s.lengthMs - max(l[n - 1].bounce?.tMs ?: 0, l[n - 1].tMs + 500) < 1100
        var reach = 1.0; var near = 0.0; var all = 0.0; var best = 0.0; var end = End.WINNER; var last = l[n - 1]; var fault = 0.0
        for (i in 0 until n) { val good = c[i].first.coerceIn(.02, .98); val w = reach * (1 - good) * playedOn(n - 1 - i); all += w
            if (i == 0 && l[0].serve) fault = w
            if (l[i].by == Side.FAR) near += w; if (w > best) { best = w; end = c[i].second; last = l[i] }; reach *= good }
        all += reach; if (cut) near += reach / 2 else { val k = if (by) .6 else 1.0; near += reach * if (l[n - 1].by == Side.NEAR) k else 1 - k }
        if (reach > best) { end = if (cut) End.UNKNOWN else if (n == 1 && l[0].serve) End.ACE else End.WINNER; last = l[n - 1] } else if (last === l[0] && l[0].serve) end = End.FAULT
        for (i in 0 until n) l[i].inPlay = c[i].first
        return Exchange(l, first.serve, right, fault / all, near / all, end, last, first.tMs, l[n - 1].endMs)
    }
}
