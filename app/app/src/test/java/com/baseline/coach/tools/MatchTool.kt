package com.baseline.coach.tools

import com.baseline.coach.core.*
import java.io.File

/** Scores whole saved sessions from stored sightings: MatchTool <sightings folder> <session folder>... Set BLIND=1 to ignore the player's own marks. Nothing is saved. */
object MatchTool {
    @JvmStatic fun main(a: Array<String>) {
        for (d in a.drop(1)) { val s = Session.load(File(d))!!; val blind = System.getenv("BLIND") != null; val marks = s.clips.associate { it.startMs to s.marked(it) }
            val got = s.clips.filter { !it.handled }.toList().parallelStream().map { c -> val f = File(a[0], "${File(d).name}_${c.file.removeSuffix(".mp4")}.txt")
                c to if (f.exists()) RallyTool.read(f).let { it to Umpire.judge(Rally(it), s.doubles) } else null }.toList().filter { it.second != null }.associate { it.first.startMs to it.second!! }
            s.seen = s.clips.flatMap { c -> got[c.startMs]?.let { Umpire.evidence(c, it.second) } ?: emptyList() }
            if (blind) s.results.clear()
            // LOOKS=<folder> holds what the phone saw the near player wear and do, as written by the "judge" measurement.
            System.getenv("LOOKS")?.let { File(it, "looks_${File(d).name}.txt") }?.takeIf { it.exists() }?.let { f ->
                val w = f.readLines().map { it.split(' ') }.groupBy({ it[0].toLong() }, { q -> FloatArray(q.size - 2) { q[it + 2].toFloat() } }).filter { it.value.size >= 6 }.toSortedMap()
                val e = if (s.doubles) People.ends(w.values.toList()) else Umpire.ends(w.values.map { l -> FloatArray(6) { k -> l.map { it[k] }.sorted()[l.size / 2] } })
                val poses = File(f.parentFile, "poses_${File(d).name}.txt").takeIf { it.exists() }?.readLines()?.map { it.split(' ') }?.map { q -> Pose(q[1].toLong(), q.drop(3).map { j -> j.split(',').let { Pt(it[0].toFloat(), it[1].toFloat(), it[2].toFloat()) } }, q[2].toFloat()) } ?: emptyList(); val court = got.values.firstNotNullOfOrNull { g -> g.first.court }
                if (court != null) s.seen = s.seen.map { e -> e.with(poses, court) }
                println("ends " + (e?.let { w.keys.zip(it).joinToString(" ") { (t, p) -> "${t / 1000}:%.1f".format(p) } } ?: "not known")); if (e != null) { val m = w.keys.zip(e).toMap(); s.seen = s.seen.map { q -> q.copy(aNear = m.entries.lastOrNull { q.tMs >= it.key && s.clipFor(q.tMs)?.let { c -> it.key in c.startMs..c.endMs } != false }?.value) } } }
            if (System.getenv("SAME") != null) s.seen = s.seen.map { it.copy(aNear = .85) }
            var ok = 0; var all = 0; var sureOk = 0; var sure = 0; val t0 = System.nanoTime(); val r = s.rulings()
            println("== ${File(d).name}: ${s.clips.size} clips, ${s.seen.size} rallies, scored in ${(System.nanoTime() - t0) / 1000000} ms: ${s.score()}; ${s.unsure().size} to check")
            for (c in s.clips) { val q = r.filter { it.seen.clip == c.startMs }; val mark = marks[c.startMs]; val p = s.ruling(c)
                val cut = got[c.startMs]?.let { Umpire.cuts(it.first.lengthMs, it.second, it.first.hits) }
                println("%s %6.1f %-5s %s%s".format(c.file.take(8), c.startMs / 1000.0, when (mark) { true -> "[A]"; false -> "[B]"; else -> "" }, q.joinToString(" | ") { x -> "%s%s R%.2f %s f%.2f n%.2f -> %s %.2f  %s".format(x.seen.stood?.let { "%.1f%s ".format(it, if (x.seen.arm) "^" else "") } ?: "",if (x.seen.served) x.seen.server else if (x.seen.stood != null) x.seen.server.name.lowercase() else "-", x.seen.right, if (x.aServed) "Asv" else "Bsv", x.seen.fault, x.seen.near, if (x.a == true) "A" else if (x.a == false) "B" else if (x.fault) "fault" else "none", x.sure, x.after) },
                    cut?.joinToString(" ", "   CUT ") { "%.1f-%.1f".format(it.first / 1000.0, it.last / 1000.0) } ?: ""))
                if (mark != null) { all++; if (p?.a == mark) ok++; if (p != null && p.sure > Session.SURE) { sure++; if (p.a == mark) sureOk++ } } }
            if (all > 0) println("agrees with $ok of $all marks; of $sure sure ones, $sureOk")
        }
    }
}
