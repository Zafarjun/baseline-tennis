package com.baseline.coach.tools

import com.baseline.coach.core.*
import java.io.File

/** Prints the report and the score of analysed sessions: ReportTool <session folder>... Nothing is saved. */
object ReportTool {
    @JvmStatic fun main(a: Array<String>) {
        for (d in a) { val s = Session.load(File(d)) ?: continue
            println("== ${File(d).name} ${s.kind}: ${s.clips.size} clips, ${s.strokes.size} strokes, ${s.results.size} marks, score ${s.score()}, ${s.unsure().size} to check")
            val r = Coach.report(s, null)
            r.findings.forEachIndexed { i, f -> println("${i + 1}. [" + "%.2f".format(f.weight) + "] ${f.title}: ${f.detail} (${f.moments.joinToString { "%d:%02d".format(it / 60000, it / 1000 % 60) }})") }; r.strengths.forEach { println("  + $it") }
            ShotLog.kinds(ShotLog.of(s)).forEach { k -> println("  ${k.type.label}: ${k.count}, ${k.kmh} km/h, best ${k.best}, ${k.rpm} rpm, ${k.spins}, in ${k.good}/${k.called}") }
            if (System.getenv("STORY") != null) for (x in s.rulings()) println("  %6.1f %s R%.2f f%.2f n%.2f %s -> %s %.2f  %s, %s".format(x.seen.tMs / 1000.0, if (x.seen.served) x.seen.server.name + " serves" else "-", x.seen.right, x.seen.fault, x.seen.near, x.seen.hand?.let { if (it) "[A]" else "[B]" } ?: "", if (x.fault) "fault" else x.a?.let { if (it) "A" else "B" } ?: "none", x.sure, x.after.gameLine, x.after.call("A", "B")))
        }
    }
}
