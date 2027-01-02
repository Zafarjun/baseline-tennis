package com.baseline.coach.core

import kotlin.math.*

/** A spot where the ball may be, in pixels of the analysed picture. */
class Spot(val x: Float, val y: Float, val w: Int, val h: Int, val area: Int)

/** The ball's path between two contacts, one entry per picture in which it was seen. Positions are in picture heights. */
class Flight(val t: LongArray, val x: FloatArray, val y: FloatArray) {
    val size get() = t.size
    val from get() = t.first()
    val to get() = t.last()
}

/** Something large that moves, such as a player: the box around it, in picture heights. */
class Body(val tMs: Long, val x1: Float, val y1: Float, val x2: Float, val y2: Float, val mass: Float)

/**
 * Follows the ball in video from a phone that stands still. Anything small that was not there a moment ago, and is gone a
 * moment later, may be the ball; what tells them apart is that only a ball keeps flying along a smooth curve.
 * Pictures go in with [add] and the result comes out of [finish]. The background is kept, so one tracker serves a whole session.
 */
class BallTracker(val w: Int, val h: Int, val fps: Float) {
    private val step = (fps / 15).roundToInt().coerceAtLeast(1)         // compare with pictures about 1/15 s away
    private val ring = Array(2 * step + 1) { ShortArray(w * h) }
    private val times = LongArray(ring.size)
    private var n = 0
    private val bg = ShortArray(w * h); private var bgReady = false
    private val cw = w / CELL; private val ch = h / CELL
    private val cells = IntArray(cw * ch)
    private val mark = IntArray(w * h); private val stack = IntArray(w * h)
    private val spots = ArrayList<List<Spot>>(); private val spotT = ArrayList<Long>()
    val bodies = ArrayList<Body>()
    private val u = w / 960f

    /** The still scene, brightness minus blue, for finding the court lines. */
    val still: ShortArray get() = bg
    /** Call when the phone has moved, or to start from [scene], a typical picture made from several. */
    fun scene(scene: ShortArray) { scene.copyInto(bg); bgReady = true }

    /** [luma] and [cb] are planes as the decoder gives them. Yellow is bright with little blue, so brightness minus blue shows the ball even against a white roof. */
    fun add(tMs: Long, luma: java.nio.ByteBuffer, lumaStride: Int, cb: java.nio.ByteBuffer, cbStride: Int, cbStep: Int) {
        val s = ring[n % ring.size]
        mix(luma, lumaStride, cb, cbStride, cbStep, w, h, s)
        times[n % ring.size] = tMs
        if (!bgReady) { s.copyInto(bg); bgReady = true }
        n++
        if (n >= ring.size) look(ring[n % ring.size], ring[(n + step) % ring.size], s, times[(n + step) % ring.size])
        // The scene drifts slowly towards what is seen, so changing light is followed and players are not.
        for (i in s.indices) { val d = s[i] - bg[i]; if (d > 0) bg[i]++ else if (d < 0) bg[i]-- }
    }

    private fun look(a: ShortArray, b: ShortArray, c: ShortArray, t: Long) {
        cells.fill(0)
        for (y in 0 until ch * CELL) { var i = y * w; val cy = y / CELL * cw; for (x in 0 until cw * CELL) { if (abs(b[i] - bg[i]) > FOREGROUND) cells[cy + x / CELL]++; i++ } }
        val body = bodies(t)
        val out = ArrayList<Spot>()
        for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x; if (mark[i] != n && lit(a, b, c, i)) grow(a, b, c, i)?.let { s -> if (!body(s)) out.add(s) } }
        spots.add(if (out.size > MANY) emptyList() else out); spotT.add(t)
    }

    private fun lit(a: ShortArray, b: ShortArray, c: ShortArray, i: Int): Boolean { val v = b[i] - LIT; return v > a[i] && v > c[i] && v > bg[i] }

    private fun grow(a: ShortArray, b: ShortArray, c: ShortArray, start: Int): Spot? {
        var top = 0; stack[top++] = start; mark[start] = n
        var area = 0; var sx = 0L; var sy = 0L; var x1 = w; var x2 = 0; var y1 = h; var y2 = 0
        while (top > 0) {
            val i = stack[--top]; val x = i % w; val y = i / w
            area++; sx += x; sy += y; if (x < x1) x1 = x; if (x > x2) x2 = x; if (y < y1) y1 = y; if (y > y2) y2 = y
            if (x == 0 || y == 0 || x == w - 1 || y == h - 1) continue
            for (dy in -1..1) for (dx in -1..1) { val j = i + dy * w + dx; if (mark[j] != n && lit(a, b, c, j)) { mark[j] = n; stack[top++] = j } }
        }
        val bw = x2 - x1 + 1; val bh = y2 - y1 + 1
        if (area < 2 || area > 320 * u * u || bw > 42 * u || bh > 42 * u) return null
        return Spot(sx.toFloat() / area, sy.toFloat() / area, bw, bh, area)
    }

    /** Groups busy cells into moving bodies, and returns a test for spots that are part of one. */
    private fun bodies(t: Long): (Spot) -> Boolean {
        val seen = IntArray(cells.size); val inBody = BooleanArray(cells.size); val st = IntArray(cells.size); val full = CELL * CELL / 3
        for (s in cells.indices) if (seen[s] == 0 && cells[s] >= full) {
            var top = 0; st[top++] = s; seen[s] = 1; var k = 0; var x1 = cw; var x2 = 0; var y1 = ch; var y2 = 0; val members = ArrayList<Int>()
            while (top > 0) {
                val i = st[--top]; members.add(i); k++; val x = i % cw; val y = i / cw
                if (x < x1) x1 = x; if (x > x2) x2 = x; if (y < y1) y1 = y; if (y > y2) y2 = y
                for (dy in -1..1) for (dx in -1..1) { val xx = x + dx; val yy = y + dy; if (xx in 0 until cw && yy in 0 until ch) { val j = yy * cw + xx; if (seen[j] == 0 && cells[j] >= full) { seen[j] = 1; st[top++] = j } } }
            }
            // A ball close to the camera fills a few cells; a player fills more, and is taller than wide.
            if (k >= 5 * u * u) { members.forEach { inBody[it] = true }; val c = CELL.toFloat() / h; bodies.add(Body(t, x1 * c, y1 * c, (x2 + 1) * c, (y2 + 1) * c, k * c * c)) }
        }
        return { s -> val x = (s.x / CELL).toInt().coerceIn(0, cw - 1); val y = (s.y / CELL).toInt().coerceIn(0, ch - 1); inBody[y * cw + x] }
    }

    /** Ends this clip and returns every smooth flight in it, in order. Forgets the clip but not the scene. */
    fun finish(): List<Flight> {
        val out = link().map { f -> Flight(LongArray(f.size) { spotT[f[it].first] }, FloatArray(f.size) { f[it].second.x / h }, FloatArray(f.size) { f[it].second.y / h }) }
        spots.clear(); spotT.clear(); n = 0
        return out.sortedBy { it.from }
    }
    fun forget() { spots.clear(); spotT.clear(); bodies.clear(); n = 0 }

    private class Path(val at: List<Pair<Int, Spot>>, val score: Float)

    private fun link(): List<List<Pair<Int, Spot>>> {
        val k = fps / 30f; val found = ArrayList<Path>(); val shortest = (MIN_SEEN * k).roundToInt().coerceAtLeast(MIN_SEEN)
        for (i in 0 until spots.size - 2) for (a in spots[i]) for (b in spots[i + 1]) {
            val r = hypot(b.x - a.x, b.y - a.y)
            if (r < 1.0f * u / k || r > 78 * u / k) continue
            extend(i, a, b, k)?.let { if (it.at.size >= shortest) found.add(it) }
        }
        found.sortByDescending { it.score }
        val used = HashSet<Spot>(); val out = ArrayList<List<Pair<Int, Spot>>>()
        for (p in found) {
            val left = p.at.filter { it.second !in used }
            if (left.size < shortest || left.size < p.at.size * .7f || left.last().first - left.first().first > left.size * 1.3f + 2) continue
            left.forEach { used.add(it.second) }; out.add(left)
        }
        return out
    }

    private fun extend(i: Int, a: Spot, b: Spot, k: Float): Path? {
        val at = arrayListOf(i to a, i + 1 to b); var j = i + 2; var miss = 0; var err = 0f
        while (j < spots.size && miss <= 2 * k + .5f) {
            val m = min(at.size, (6 * k).roundToInt()); val l = at[at.size - 1]; val q = at[at.size - 2]; val dt = (l.first - q.first).toFloat()
            val px: Float; val py: Float; val v = hypot(l.second.x - q.second.x, l.second.y - q.second.y) / dt
            if (m < 4) { px = l.second.x + (l.second.x - q.second.x) / dt * (j - l.first); py = l.second.y + (l.second.y - q.second.y) / dt * (j - l.first) }
            else { px = ahead(at, m, j) { it.x }; py = ahead(at, m, j) { it.y } }
            val tol = if (m < 4) 2 * u + .22f * v else 1.6f * u + .13f * v * (j - l.first)
            var best: Spot? = null; var bd = tol
            for (s in spots[j]) { val d = hypot(s.x - px, s.y - py); if (d < bd) { bd = d; best = s } }
            if (best != null) { at.add(j to best); err += bd; miss = 0 } else { if (at.size < 4) return null; miss++ }
            j++
        }
        return Path(at, at.size - err / at.size / u)
    }

    /** Where a curve through the last [m] positions will be in picture [j]. */
    private inline fun ahead(at: List<Pair<Int, Spot>>, m: Int, j: Int, v: (Spot) -> Float): Float {
        var s0 = 0.0; var s1 = 0.0; var s2 = 0.0; var s3 = 0.0; var s4 = 0.0; var y0 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (q in at.size - m until at.size) { val t = (at[q].first - j).toDouble(); val y = v(at[q].second).toDouble(); s0++; s1 += t; s2 += t * t; s3 += t * t * t; s4 += t * t * t * t; y0 += y; y1 += y * t; y2 += y * t * t }
        val det = s0 * (s2 * s4 - s3 * s3) - s1 * (s1 * s4 - s3 * s2) + s2 * (s1 * s3 - s2 * s2)
        return ((y0 * (s2 * s4 - s3 * s3) - s1 * (y1 * s4 - s3 * y2) + s2 * (y1 * s3 - s2 * y2)) / det).toFloat()
    }

    companion object {
        private const val CELL = 8; private const val FOREGROUND = 24; private const val LIT = 14; private const val MANY = 160; private const val MIN_SEEN = 6

        fun mix(luma: java.nio.ByteBuffer, ls: Int, cb: java.nio.ByteBuffer, cs: Int, cp: Int, w: Int, h: Int, out: ShortArray) {
            val a = ByteArray(w); val b = ByteArray((w / 2 - 1) * cp + 1)
            for (y in 0 until h) {
                luma.position(y * ls); luma.get(a, 0, w)
                if (y % 2 == 0) { cb.position(y / 2 * cs); cb.get(b, 0, b.size) }
                val o = y * w
                for (x in 0 until w) out[o + x] = ((a[x].toInt() and 255) - (b[(x shr 1) * cp].toInt() and 255) + 128).toShort()
            }
        }
    }
}
