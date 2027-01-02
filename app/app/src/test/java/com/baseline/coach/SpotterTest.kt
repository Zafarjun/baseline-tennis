package com.baseline.coach

import com.baseline.coach.core.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class SpotterTest {
    /** A person standing with their feet at ([x], [foot]), [tall] from shoulder to ankle. */
    private fun person(x: Float, foot: Float, tall: Float) = Pose(0, List(17) { i -> val y = when (i) { in 0..4 -> -.15f; 5, 6 -> 0f; in 7..10 -> .3f; 11, 12 -> .42f; 13, 14 -> .7f; else -> 1f }; Pt(x + (if (i % 2 == 0) .1f else -.1f) * tall, foot - tall + y * tall, .9f) }, 16f / 9)
    private fun inside(w: Window, p: Pose) = w.side == 0f || p.k.all { it.x in w.x..w.x + w.side && it.y in w.y..w.y + w.side }
    /** Finds the most prominent person in the window, if they are not too small in it, as the real pose finder does. */
    private fun find(w: Window, l: List<Pose>) = l.filter { inside(w, it) && it.length / (if (w.side == 0f) 1.78f else w.side) > .15f }.maxByOrNull { it.length }

    @Test fun findsAndFollowsAPlayerTooSmallForTheWholePicture() {
        val s = Spotter(16f / 9); var found = 0
        for (i in 0 until 120) { val p = person(.3f + i * .01f, .62f, .16f); assertNull("too small in the whole picture", find(Window.WHOLE, listOf(p))); val l = s.next(); if (s.take(l, find(l.window, listOf(p))) != null) found++ }
        assertTrue("found in $found of 120", found > 105)
    }

    /** A partner at the net is seen first, but the one at the baseline is nearer. */
    @Test fun prefersThePlayerAtTheBaseline() {
        val net = person(.6f, .47f, .11f); val back = person(1.4f, .66f, .17f); val s = Spotter(16f / 9); var seen: Pose? = null
        repeat(6) { val l = s.next(); s.take(l, find(l.window, listOf(net)))?.let { seen = it } }; assertSame(net, seen)
        var n = 0; repeat(60) { val l = s.next(); if (s.take(l, find(l.window, listOf(net, back))) === back) n++ }; assertTrue("$n of 60", n > 20)
        repeat(30) { val l = s.next(); val p = s.take(l, find(l.window, listOf(net, back))); assertTrue(p == null || p === back) }
    }

    @Test fun startsOverWhenThePlayerLeaves() {
        val s = Spotter(16f / 9); val a = person(.4f, .65f, .18f); val b = person(1.5f, .65f, .18f); repeat(12) { val l = s.next(); s.take(l, find(l.window, listOf(a))) }
        var wait = 0; while (wait < 30) { val l = s.next(); if (s.take(l, find(l.window, listOf(b))) != null) break; wait++ }; assertTrue("took $wait pictures", wait <= 8)
    }

    /** However the phone is held, the part that is cut out shows the same piece of the upright picture. */
    @Test fun cutsTheSamePieceWhicheverWayUp() {
        val w = 64; val h = 48; val row = 70
        for (turn in listOf(0, 90, 180, 270)) {
            val uw = if (turn % 180 == 0) w else h; val uh = if (turn % 180 == 0) h else w
            // Where a pixel of the camera picture belongs in the upright one.
            fun up(x: Int, y: Int, w: Int, h: Int) = when (turn) { 90 -> h - 1 - y to x; 180 -> w - 1 - x to h - 1 - y; 270 -> y to w - 1 - x; else -> x to y }
            val ys = ByteBuffer.allocate(row * h); for (y in 0 until h) for (x in 0 until w) up(x, y, w, h).let { (a, b) -> ys.put(y * row + x, (a + b * 3).toByte()) }
            val us = ByteBuffer.allocate(row * h / 2); val vs = ByteBuffer.allocate(row * h / 2); for (y in 0 until h / 2) for (x in 0 until w / 2) up(x, y, w / 2, h / 2).let { (a, b) -> us.put(y * row + x * 2, (a + b * 2).toByte()); vs.put(y * row + x * 2, (100 - a - b).toByte()) }
            val px = 12; val py = 6; val n = 20; assertTrue(px + n <= uw && py + n <= uh); val c = Spotter.cut(ys, row, us, vs, row, 2, w, h, turn, px, py, n)
            for (y in 0 until n) for (x in 0 until n) { val (a, b) = up(x, y, n, n); assertEquals("turn $turn at $x,$y", (px + a + (py + b) * 3).toByte(), c[y * n + x]) }
            for (y in 0 until n / 2) for (x in 0 until n / 2) { val (a, b) = up(x, y, n / 2, n / 2); val i = n * n + (y * (n / 2) + x) * 2; assertEquals((100 - (px / 2 + a) - (py / 2 + b)).toByte(), c[i]); assertEquals((px / 2 + a + (py / 2 + b) * 2).toByte(), c[i + 1]) }
        }
    }
}
