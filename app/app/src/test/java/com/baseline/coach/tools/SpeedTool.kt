package com.baseline.coach.tools

import com.baseline.coach.core.*
import java.io.File
import kotlin.math.*

/** Compares two ways to measure a shot's speed, from the curve of the flight and from the time it took to land: SpeedTool <sightings folder> [name]... */
object SpeedTool {
    @JvmStatic fun main(a: Array<String>) {
        val l = File(a[0]).listFiles()!!.filter { f -> a.size < 2 || a.drop(1).any { it in f.name } }.sortedBy { it.name }.parallelStream().map { f -> f.nameWithoutExtension to Rally(RallyTool.read(f)).also { Umpire.judge(it, false) }.shots }.toList()
        for (serve in listOf(true, false)) for (by in Side.entries) { val out = ArrayList<Triple<Int, Int, String>>()
            for ((n, s) in l) for (h in s.filter { it.serve == serve && it.by == by }) { val b = Ball.of(h, 0); val c = Ball.timed(h); if (b.kmh > 0 || c != null) out.add(Triple(b.kmh, c ?: 0, n + "@%.1f".format(h.tMs / 1000.0) + " struck ${h.struckMs?.minus(h.tMs)} seen ${(h.arcs[0].from * 1000).toLong() - h.tMs} lands ${h.bounce?.let { "%.1f,%.1f after %.2f".format(it.x, it.y, (it.tMs - h.tMs) / 1000.0) }}" + " sd %.2f miss %.1f".format(h.arcs[0].let { it.sd[4] / abs(it.p[4]) }, h.arcs[0].miss))) }
            println("${by.name} ${if (serve) "serves" else "rally"}: ${out.size}; " + out.sortedBy { it.second }.joinToString(" ") { "${it.first}/${it.second}" })
            out.filter { it.first > 0 && it.second > 0 && abs(ln(it.first.toDouble() / it.second)) > (System.getenv("APART")?.toDouble() ?: .35) }.forEach { println("     far apart: ${it.first}/${it.second} ${it.third}") }
        }
            // LAG: how much later than the turn of its path the ball is heard, to check that sound and picture agree.
        for (by in Side.entries) { val d = l.flatMap { (n, _) -> emptyList<Long>() } + File(a[0]).listFiles()!!.toList().parallelStream().map { f -> val r = Rally(RallyTool.read(f)); r.shots.filter { it.by == by && !it.serve && it.arcs.isNotEmpty() && abs(it.arcs[0].from * 1000 - it.tMs) < 40 }.mapNotNull { h -> r.s.hits.filter { abs(it.tMs - h.tMs - 60) < 190 && it.level > 12 }.maxByOrNull { it.level }?.let { it.tMs - h.tMs } } }.toList().flatten()
            val v = d.sorted(); if (v.isNotEmpty()) println("LAG ${by.name}: n ${v.size}, " + listOf(10, 25, 50, 75, 90).joinToString(" ") { "${v[(v.size - 1) * it / 100]}" }) }
    }
}
