package com.baseline.coach.tools

import com.baseline.coach.core.*
import java.io.File

/** Works on what [TrackTool] saw, so ideas can be tried without decoding video again: RallyTool <folder> <out folder> [name]... */
object RallyTool {
    /** The first recordings have sound this much behind the picture. */
    private val LAG = System.getenv("LAG")?.toLong() ?: 110L
    fun read(f: File): Sight {
        var c: Court? = null; val fl = ArrayList<Flight>(); val b = ArrayList<Body>(); val h = ArrayList<Hit>(); var fps = 30f; var ht = 720; var aspect = 16.0 / 9; var end = 0L
        f.forEachLine { l -> val p = l.split(' ')
            when (p[0]) { "V" -> { fps = p[3].toFloat(); ht = p[2].toInt(); aspect = p[1].toDouble() / ht }; "C" -> c = Court.of(DoubleArray(7) { p[1 + it].toDouble() }, aspect, p[8].toFloat()); "H" -> h.add(Hit(p[1].toLong() - LAG, p[2].toFloat()))
                "F" -> { val q = p.drop(1).map { it.split(',') }; fl.add(Flight(LongArray(q.size) { q[it][0].toLong() }, FloatArray(q.size) { q[it][1].toFloat() }, FloatArray(q.size) { q[it][2].toFloat() })); end = maxOf(end, fl.last().to) }
                "B" -> { b.add(Body(p[1].toLong(), p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p[5].toFloat(), p[6].toFloat())); end = maxOf(end, p[1].toLong()) } } }
        return Sight(c, fps, fl, b, h, 1.0 / ht, end)
    }
    @JvmStatic fun main(a: Array<String>) {
        for (f in File(a[0]).listFiles()!!.filter { it.extension == "txt" && (a.size < 3 || a.drop(2).any { n -> n in it.name }) }.sortedBy { it.name }) {
            val s = read(f); val t = System.nanoTime(); val r = Rally(s); val p = r.path
            File(a[1], f.name).writeText((p.mapIndexed { i, fl -> "P " + (0 until fl.size).joinToString(" ") { "${fl.t[it]},${fl.x[it]},${fl.y[it]}" } + "\nL ${fl.from} ${r.labels.getOrElse(i) { "-" }}" } +
                r.shots.flatMap { h -> listOf("E ${h.tMs} ${h.by}") + h.bounces.map { "E ${it.tMs} b%.1f,%.1f +-%.1f".format(it.x, it.y, it.sdY) } }).joinToString("\n"))
            val x = Umpire.judge(r, false)
            println("${f.nameWithoutExtension.drop(8)} ${s.lengthMs / 1000}s " + x.joinToString(" || ") { e -> "${e.server} ${if (e.served) "serves" else "starts"} ${e.deuce?.let { if (it) "deuce" else "ad" }} %.1f-%.1f %d shots, %s by %s, near %.2f fault %.2f".format(e.fromMs / 1000.0, e.toMs / 1000.0, e.shots.size, e.end, e.last.by, e.near, e.fault) })
            if (System.getenv("SPEED") != null) println("     " + r.shots.joinToString(" ") { h -> val b = Ball.of(h, 0); val a = h.arcs.firstOrNull(); "${if (h.serve) "*" else ""}${h.by.name[0]}%.1f:%dkmh,%s,%drpm(L%.2f+-%.2f vy+-%.1f m%.1f net%.1f)".format(h.tMs / 1000.0, b.kmh, b.spin, b.rpm, a?.lift ?: 0.0, a?.sd?.get(6) ?: 0.0, a?.sd?.get(4) ?: 0.0, a?.miss ?: 0.0, b.net) })
            if (System.getenv("SHOTS") != null) println("     " + r.shots.joinToString(" ") { h -> "${if (h.serve) "*" else ""}${h.by.name[0]}%.1f".format(h.tMs / 1000.0) + (Umpire.landing(h)?.let { "(%s%.1f,%.1f+-%.1f in%.2f)".format(if (h.bounce == null) "~" else "", it.x, it.y, it.sdY, h.inPlay) } ?: "(-)") })
        }
    }
}
