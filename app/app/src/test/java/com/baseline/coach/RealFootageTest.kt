package com.baseline.coach

import com.baseline.coach.core.*
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPInputStream

/** Replays hits and poses extracted from real court videos through the detector the phone runs. */
class RealFootageTest {
    class Footage(val hits: List<Hit>, val poses: List<Pose>)

    fun load(id: String): Footage {
        val hits = ArrayList<Hit>(); val poses = ArrayList<Pose>()
        GZIPInputStream(javaClass.getResourceAsStream("/$id.txt.gz")!!).bufferedReader().forEachLine { l ->
            val p = l.split(' ')
            if (p[0] == "H") hits.add(Hit(p[1].toLong(), p[2].toFloat()))
            else poses.add(Pose(p[1].toLong(), (0 until 17).map { i -> Pt(p[2 + i * 3].toFloat(), p[3 + i * 3].toFloat(), p[4 + i * 3].toFloat()) }, 0.5625f))
        }
        return Footage(hits, poses)
    }

    fun play(f: Footage, tune: PlayDetector.Tuning = PlayDetector.Tuning()): List<LongRange> {
        val out = ArrayList<LongRange>(); var from = 0L
        val d = PlayDetector(object : PlayDetector.Listener {
            override fun onStart(fromMs: Long) { from = fromMs }
            override fun onConfirmed(untilMs: Long) {}
            override fun onEnd(untilMs: Long) { out.add(from..untilMs) }
        }, tune)
        var h = 0; var p = 0; val end = maxOf(f.hits.last().tMs, f.poses.last().tMs)
        for (now in 0..end step 25) {
            while (p < f.poses.size && f.poses[p].tMs <= now) d.onPose(f.poses[p++])
            while (h < f.hits.size && f.hits[h].tMs <= now) d.onHit(f.hits[h++])
            d.tick(now)
        }
        d.finish(end)
        return out
    }

    /** Ball in play, judged by eye, inside windows that were viewed frame by frame. */
    private val labels = mapOf(
        "110452" to listOf((480..527) to listOf(507..526), (1100..1147) to listOf(1102..1111, 1117..1122), (1380..1427) to listOf(1394..1401, 1418..1426), (330..354) to listOf(330..354)),
        "115239" to listOf((300..360) to listOf(307..326, 345..354), (1200..1260) to listOf(1200..1204, 1210..1212, 1217..1231, 1245..1253), (1800..1820) to listOf(1800..1820)))

    /** Play kept and dead time skipped in the labelled windows, points cut in two, and the share of all three sessions saved. */
    class Result(val kept: Double, val skipped: Double, val split: Int, val saved: Double) { override fun toString() = "play kept %.0f%%, dead time skipped %.0f%%, points split %d, saved %.0f%% of the recording".format(kept * 100, skipped * 100, split, saved * 100) }
    fun score(tune: PlayDetector.Tuning): Result {
        var hit = 0; var missed = 0; var extra = 0; var dead = 0; var split = 0; var saved = 0L; var total = 0L
        for (id in listOf("113637", "110452", "115239")) {
            val f = load(id); val r = play(f, tune); saved += r.sumOf { it.last - it.first }; total += maxOf(f.hits.last().tMs, f.poses.last().tMs)
            for ((w, live) in labels[id] ?: emptyList()) {
                for (s in w) { val truth = live.any { s in it }; val got = r.any { s * 1000L + 500 in it }; if (truth && got) hit++ else if (truth) missed++ else if (got) extra++ else dead++ }
                split += live.sumOf { p -> (r.count { it.first < p.last * 1000L && it.last > p.first * 1000L + 1000 } - 1).coerceAtLeast(0) }
            }
        }
        return Result(hit.toDouble() / (hit + missed), dead.toDouble() / (dead + extra), split, saved.toDouble() / total)
    }

    @Test fun savesPlayAndSkipsDeadTime() {
        var hit = 0; var missed = 0; var extra = 0; var dead = 0
        for (id in listOf("113637", "110452", "115239").filter { javaClass.getResource("/$it.txt.gz") != null }) {
            val f = load(id); val r = play(f)
            val total = maxOf(f.hits.last().tMs, f.poses.last().tMs)
            println("$id: ${r.size} clips, ${r.sumOf { it.last - it.first } / 1000}s kept of ${total / 1000}s")
            java.io.File("build/segments_$id.txt").writeText(r.joinToString("\n") { "${it.first} ${it.last}" })
            for ((w, live) in labels[id] ?: emptyList()) for (s in w) {
                val truth = live.any { s in it }; val got = r.any { s * 1000L + 500 in it }
                if (truth && got) hit++ else if (truth) missed++ else if (got) extra++ else dead++
            }
        }
        println("labelled seconds: play kept $hit, play missed $missed, dead time kept $extra, dead time skipped $dead")
        assertTrue("must keep at least 90% of play", hit >= 0.9 * (hit + missed))
        assertTrue("must skip at least half of dead time", dead >= 0.5 * (dead + extra))
        val r = score(PlayDetector.Tuning()); println(r); assertTrue("must not cut a point in two", r.split == 0)
    }

    /** Prints how patience changes what is kept. */
    @Test fun tuning() { for ((n, t) in listOf("old" to PlayDetector.Tuning(tailMs = 2500, goneMs = 0), "tail 3.0" to PlayDetector.Tuning(tailMs = 3000), "now" to PlayDetector.Tuning(), "tail 4.0" to PlayDetector.Tuning(tailMs = 4000), "gone 7" to PlayDetector.Tuning(goneMs = 7000))) println("$n: ${score(t)}") }

    @Test fun strokes() {
        for (id in listOf("113637", "110452", "115239").filter { javaClass.getResource("/$it.txt.gz") != null }) {
            val f = load(id); val s = StrokeAnalyzer.analyse(f.poses, f.hits)
            println("$id: ${s.size} strokes " + s.groupingBy { it.type }.eachCount())
            assertTrue(s.isNotEmpty())
        }
    }

    private fun session(id: String, kind: String, nearMs: List<LongRange>): Session {
        val f = load(id); val mine = { t: Long -> nearMs.any { t in it } }
        val clips = play(f).filter { mine(it.first) }.mapIndexed { i, r -> Clip("$i", r.first, r.last, 1) }.toMutableList()
        return Session(java.io.File("build"), Quality.NORMAL, 0, kind, f.poses.last().tMs, clips, StrokeAnalyzer.analyse(f.poses.filter { mine(it.tMs) }, f.hits).filter { s -> clips.any { s.tMs in it.startMs..it.endMs } })
    }

    /** The near-end times stand in for the "I'm at this end" button. */
    @Test fun reportMatchesWhatTheVideoShows() {
        val practice = session("110452", "Practice", listOf(0L..1_560_000L))
        val match = session("115239", "Match", listOf(0L..110_000L, 530_000L..960_000L, 1_320_000L..2_810_000L))
        for ((s, o) in listOf(practice to match, match to practice)) {
            val r = Coach.report(s, o)
            println("${s.kind} report: ${s.strokes.size} strokes")
            if (s.kind == "Match") println("  FH " + s.strokes.filter { it.measured && it.type == StrokeType.FOREHAND }.joinToString(" ") { "%d:%04.1f(d%.2f s%.1f)".format(it.tMs / 60000, it.tMs % 60000 / 1000f, it.drop, it.speed) })
            r.findings.forEach { println("  ${it.title}: ${it.detail}") }; r.strengths.forEach { println("  + $it") }; r.comparison.forEach { println("  = ${it.label}: ${it.now} / ${it.other}") }
        }
        for (x in listOf(practice, match)) Session(java.io.File("build/${x.kind}").apply { mkdirs() }, Quality.NORMAL, if (x.kind == "Match") 1798131159000L else 1798128292000L, x.kind, x.totalMs,
            x.clips.map { Clip("clip_${it.file}.mp4", it.startMs, it.endMs, it.durationMs * 445) }.toMutableList(), x.strokes).save()
        val titles = Coach.report(match, practice).findings.map { it.title }
        assertTrue(titles.toString(), titles.any { "backhand" in it } && titles.any { "first serves" in it })
        val copy = Stroke.fromJson(match.strokes[0].toJson()); assertTrue(copy == match.strokes[0])
    }
}
