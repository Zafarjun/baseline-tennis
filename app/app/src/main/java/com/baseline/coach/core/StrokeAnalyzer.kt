package com.baseline.coach.core

import org.json.JSONObject
import kotlin.math.*

enum class StrokeType(val label: String) { SERVE("Serve"), FOREHAND("Forehand"), BACKHAND("Backhand"), OVERHEAD("Smash"), FOREHAND_VOLLEY("Forehand volley"), BACKHAND_VOLLEY("Backhand volley");
    val ground get() = this == FOREHAND || this == BACKHAND
}

/**
 * One measured stroke. Lengths are shares of the player's standing shoulder-to-ankle length:
 * [drop] is how far the hips sank before contact, [stance] the widest gap between the feet,
 * [turn] the shoulder turn in degrees, [speed] peak hand speed in body lengths per second, [x] where the
 * player stood across the picture, [reset] whether a wide, low ready stance followed (null if not seen).
 *
 * Found with the court, in metres, or NaN if the feet were out of view: [ahead] is how far the player moved towards the net during the
 * swing, negative for backwards, and [courtX], [courtY] where contact was made. [path] is how far the hitting hand travelled, in body lengths,
 * [finish] how high above the shoulders it ended, and [unwind] how many degrees the shoulders turned back towards the net by the finish.
 * [look] is what the player wore, see [People].
 */
data class Stroke(val tMs: Long, val type: StrokeType, val speed: Float, val drop: Float, val stance: Float, val turn: Float, val move: Float, val measured: Boolean,
                  val x: Float = 0f, val reset: Boolean? = null, val ahead: Float = Float.NaN, val courtX: Float = Float.NaN, val courtY: Float = Float.NaN,
                  val path: Float = Float.NaN, val finish: Float = Float.NaN, val unwind: Float = Float.NaN, val look: FloatArray? = null) {
    fun toJson(): JSONObject = JSONObject().put("t", tMs).put("type", type.name).put("speed", speed.toDouble()).put("drop", drop.toDouble())
        .put("stance", stance.toDouble()).put("turn", turn.toDouble()).put("move", move.toDouble()).put("ok", measured)
        .put("x", x.toDouble()).also { o -> reset?.let { o.put("reset", it) }; for ((k, v) in listOf("ahead" to ahead, "cx" to courtX, "cy" to courtY, "path" to path, "finish" to finish, "unwind" to unwind)) if (!v.isNaN()) o.put(k, v.toDouble()); look?.let { l -> o.put("look", org.json.JSONArray(l.map { (it * 1000).roundToInt() / 1000.0 })) } }
    companion object {
        fun fromJson(o: JSONObject): Stroke { fun f(k: String) = o.optDouble(k, Double.NaN).toFloat()
            return Stroke(o.getLong("t"), StrokeType.valueOf(o.getString("type")), f("speed"), f("drop"), f("stance"), f("turn"), f("move"), o.getBoolean("ok"),
                o.optDouble("x", 0.0).toFloat(), if (o.has("reset")) o.getBoolean("reset") else null, f("ahead"), f("cx"), f("cy"), f("path"), f("finish"), f("unwind"),
                o.optJSONArray("look")?.takeIf { it.length() == People.SIZE }?.let { l -> FloatArray(People.SIZE) { l.getDouble(it).toFloat() } }) }
    }
}

object StrokeAnalyzer {
    /** Standing size for a given foot position: players look smaller further from the camera. */
    class Scale(val a: Float, val b: Float) { fun at(footY: Float) = max(a * footY + b, 0.02f) }

    fun scale(poses: List<Pose>): Scale? {
        val u = poses.filter { it.usable }
        if (u.size < 40) return null
        val pts = u.groupBy { (it.footY / 0.015f).toInt() }.values.filter { it.size >= 12 }
            .map { g -> pct(g.map { it.footY }, 0.5f) to pct(g.map { it.length }, 0.85f) }
        if (pts.size < 2) return Scale(0f, pct(u.map { it.length }, 0.85f))
        val mx = pts.map { it.first }.average(); val my = pts.map { it.second }.average()
        val d = pts.sumOf { (it.first - mx).pow(2) }
        val a = if (d < 1e-6) 0.0 else pts.sumOf { (it.first - mx) * (it.second - my) } / d
        return Scale(a.toFloat(), (my - a * mx).toFloat())
    }

    /** Where the feet are on the court, or null if they cannot be seen. */
    private fun feet(p: Pose, c: Court?): DoubleArray? = if (c == null || !p.feetSeen) null else c.ground((p.k[15].x + p.k[16].x) / 2.0, (p.k[15].y + p.k[16].y) / 2.0, .08)

    fun analyse(poses: List<Pose>, hits: List<Hit>, court: (Long) -> Court? = { null }): List<Stroke> {
        val sc = scale(poses) ?: return emptyList()
        val n = poses.size
        fun s(p: Pose) = sc.at(p.footY)
        fun hipHeight(p: Pose) = (p.footY - p.hips.y) / s(p)
        val near = poses.filter { it.usable }
        val standing = pct(near.map { hipHeight(it) }, 0.85f)
        val fullWidth = pct(near.map { it.shoulderWidth / s(it) }, 0.90f)
        val raw = FloatArray(n)
        for (i in 1 until n) { val dt = (poses[i].tMs - poses[i - 1].tMs) / 1000f; if (dt > 0 && dt < 0.2f && PlayDetector.same(poses[i - 1], poses[i])) raw[i] = PlayDetector.swingSpeed(poses[i - 1], poses[i], dt) }
        val sp = FloatArray(n) { i -> raw[i] * .5f + (raw.getOrElse(i - 1) { 0f } + raw.getOrElse(i + 1) { 0f }) * .25f }

        val out = ArrayList<Stroke>()
        val tosses = ArrayList<Long>()
        var lo = 0
        for (h in hits) {
            if (h.level < 10f) continue
            while (lo < n && poses[lo].tMs < h.tMs - 1200) lo++
            val win = (lo until n).asSequence().takeWhile { poses[it].tMs < h.tMs + 1000 }.toList()
            val c = win.filter { abs(poses[it].tMs - h.tMs) < 300 }.maxByOrNull { sp[it] } ?: continue
            if (sp[c] < PlayDetector.SWING) continue
            val tc = poses[c].tMs
            // Two impacts within one swing: keep whichever has the faster hand.
            val prev = out.lastOrNull()
            if (prev != null && tc - prev.tMs < 700) { if (sp[c] > prev.speed) out.removeAt(out.size - 1) else continue }
            val pre = win.filter { poses[it].tMs in tc - 750..tc + 50 }
            val toss = win.filter { poses[it].tMs in tc - 1000..tc + 50 }
            val at = win.filter { abs(poses[it].tMs - tc) < 140 }
            if (pre.size < 4) continue
            fun rw(i: Int) = poses[i].let { (it.k[10].x - it.shoulders.x) / s(it) to (it.shoulders.y - it.k[10].y) / s(it) }
            fun lwUp(i: Int) = poses[i].let { (it.shoulders.y - it.k[9].y) / s(it) }
            val contactUp = at.maxOf { rw(it).second }
            val back = if (pre.size > 5) pre.dropLast(2) else pre
            val side = back.map { rw(it).first }.maxByOrNull { abs(it) } ?: 0f
            // Tossing arm up while the hitting hand is still low: a serve is starting, not a stroke.
            if (at.maxOf { lwUp(it) } > .2f && contactUp < 0f) { tosses.add(tc); continue }
            val type = when {
                side > 0 && sp[c] > 6f -> StrokeType.SERVE   // forehands do not reach this hand speed
                pre.maxOf { rw(it).second } > .28f && toss.maxOf { lwUp(it) } > .28f && contactUp > .2f -> StrokeType.SERVE
                contactUp > .45f -> StrokeType.OVERHEAD
                side > 0 -> StrokeType.FOREHAND
                else -> StrokeType.BACKHAND
            }
            // Where the feet were before and at contact, averaged over a few pictures because each one trembles.
            val k = court(tc); fun stand(r: LongRange) = win.filter { poses[it].tMs - tc in r }.mapNotNull { feet(poses[it], k) }.let { l -> if (l.size < 2) null else doubleArrayOf(l.map { it[0] }.average(), l.map { it[1] }.average()) }
            val here = stand(-130L..130L); val was = stand(-620L..-380L); val goes = stand(60L..300L)
            val whole = win.filter { poses[it].tMs in tc - 800..tc + 500 }; val post = win.filter { poses[it].tMs in tc..tc + 600 }
            var far = 0f; for (q in 1 until whole.size) { val m = rw(whole[q]); val o = rw(whole[q - 1]); far += hypot(m.first - o.first, m.second - o.second) }
            fun open(i: Int) = poses[i].shoulderWidth / s(poses[i]) / fullWidth
            val closed = pre.minOf { open(it) }.coerceIn(0f, 1f); val after = (post.maxOfOrNull { open(it) } ?: closed).coerceIn(0f, 1f)
            // Struck from inside the court with little backswing: a volley.
            val volley = type.ground && here != null && here[1] > 6.2 && far < 2.6f
            val narrow = pre.minOf { poses[it].shoulderWidth / s(poses[it]) }
            out.add(Stroke(tc, if (!volley) type else if (type == StrokeType.FOREHAND) StrokeType.FOREHAND_VOLLEY else StrokeType.BACKHAND_VOLLEY, sp[c], (1 - pre.minOf { hipHeight(poses[it]) } / standing).coerceIn(0f, 1f), pre.maxOf { poses[it].stance / s(poses[it]) },
                Math.toDegrees(acos((narrow / fullWidth).coerceIn(0f, 1f)).toDouble()).toFloat(),
                pre.map { poses[it].hips.x / s(poses[it]) }.let { it.max() - it.min() }, pre.all { poses[it].usable }, poses[c].hips.x,
                after(poses, c).filter { it.usable }.let { a -> if (a.size < 5) null else a.any { it.stance / s(it) > .38f && hipHeight(it) < standing * .955f } },
                if (was != null && goes != null) (goes[1] - was[1]).toFloat() else Float.NaN, here?.get(0)?.toFloat() ?: Float.NaN, here?.get(1)?.toFloat() ?: Float.NaN,
                far, post.maxOfOrNull { rw(it).second } ?: Float.NaN, Math.toDegrees((acos(closed) - acos(after)).toDouble()).toFloat()))
        }
        // Bouncing the ball and starting the toss look like small swings: nobody rallies just before serving.
        val serves = out.filter { it.type == StrokeType.SERVE }.map { it.tMs } + tosses
        return out.filter { s -> s.type == StrokeType.SERVE || serves.none { it - s.tMs in 1..7999 } }
    }

    private fun after(poses: List<Pose>, c: Int) = poses.subList(c, poses.size).asSequence()
        .dropWhile { it.tMs < poses[c].tMs + 600 }.takeWhile { it.tMs < poses[c].tMs + 2000 }.toList()

    fun pct(v: List<Float>, p: Float): Float = if (v.isEmpty()) 0f else v.sorted()[((v.size - 1) * p).roundToInt()]
}
