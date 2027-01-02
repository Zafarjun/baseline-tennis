package com.baseline.coach.tools

import com.baseline.coach.core.*
import java.io.*
import java.nio.ByteBuffer

/** Runs the phone's ball tracker on saved sessions, on a computer, and writes what it saw as text. */
object TrackTool {
    private val LENSES = System.getenv("LENS")?.split(',')?.map { it.toDouble() } ?: listOf(1.18, .70)
    class Video(val w: Int, val h: Int, val fps: Float, val seconds: Float)
    fun probe(ff: String, f: String): Video {
        val t = ProcessBuilder(ff, "-i", f).redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        val s = Regex("""Video: .*? (\d{3,4})x(\d{3,4}).*? ([\d.]+) fps""").find(t)!!.groupValues
        return Video(s[1].toInt(), s[2].toInt(), s[3].toFloat(), Regex("""Duration: (\d+):(\d+):([\d.]+)""").find(t)!!.groupValues.let { it[1].toInt() * 3600 + it[2].toInt() * 60 + it[3].toFloat() })
    }
    fun frames(ff: String, f: String, v: Video, filter: String = "null", each: (Int, ByteBuffer, ByteBuffer) -> Unit) {
        val p = ProcessBuilder(ff, "-v", "error", "-threads", "2", "-i", f, "-an", "-vf", filter, "-f", "rawvideo", "-pix_fmt", "yuv420p", "-").redirectError(File(if (File.separatorChar == '\\') "NUL" else "/dev/null")).start()
        val s = DataInputStream(BufferedInputStream(p.inputStream, 1 shl 20)); val y = ByteArray(v.w * v.h); val c = ByteArray(v.w * v.h / 4); var i = 0
        while (true) { try { s.readFully(y); s.readFully(c); val cb = ByteBuffer.wrap(c.copyOf()); s.readFully(c); each(i++, ByteBuffer.wrap(y), cb) } catch (e: EOFException) { break } }
    }
    /** The scene without players: the middle value of each pixel over the clip. */
    fun scene(ff: String, f: String, v: Video): ShortArray {
        val keep = ArrayList<ShortArray>(); frames(ff, f, v, "fps=${11 / v.seconds}") { _, y, c -> keep.add(ShortArray(v.w * v.h).also { BallTracker.mix(y, v.w, c, v.w / 2, 1, v.w, v.h, it) }) }
        return Court.scene(keep)
    }
    fun hits(ff: String, f: String): List<Hit> {
        val p = ProcessBuilder(ff, "-v", "error", "-i", f, "-vn", "-f", "s16le", "-ar", "48000", "-ac", "1", "-").redirectError(File(if (File.separatorChar == '\\') "NUL" else "/dev/null")).start()
        val b = p.inputStream.readBytes(); val out = ArrayList<Hit>(); val d = HitDetector(48000) { out.add(it) }; val s = ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val pcm = ShortArray(s.remaining()) { s.get(it) }; var i = 0; while (i < pcm.size) { val n = minOf(1024, pcm.size - i); d.process(pcm.copyOfRange(i, i + n), n, i * 1_000_000L / 48000); i += n }
        return out
    }

    /** TrackTool <ffmpeg> <out folder> <session folder>... */
    @JvmStatic fun main(a: Array<String>) {
        for (dir in a.drop(2)) { var last: Court? = null
            for (f in File(dir).listFiles()!!.filter { it.extension == "mp4" }.sortedBy { it.name }.map { it.path }) {
                val v = probe(a[0], f); val t0 = System.nanoTime(); val bg = scene(a[0], f, v); val t1 = System.nanoTime()
                val court = Court.find(bg, v.w, v.h, last, LENSES); if (court != null) last = court; val t2 = System.nanoTime()
                val tr = BallTracker(v.w, v.h, v.fps); tr.scene(bg); frames(a[0], f, v) { i, y, c -> tr.add((i * 1000 / v.fps).toLong(), y, v.w, c, v.w / 2, 1) }
                val t3 = System.nanoTime(); val l = tr.finish(); val name = File(f).let { it.parentFile.name + "_" + it.nameWithoutExtension }
                File(a[1], "$name.txt").printWriter().use { o -> o.println("V ${v.w} ${v.h} ${v.fps}"); (court ?: last)?.let { o.println("C ${it.params.joinToString(" ")} ${court?.fit ?: 0f}") }
                    hits(a[0], f).forEach { h -> o.println("H ${h.tMs} ${h.level}") }
                    l.forEach { fl -> o.println("F " + (0 until fl.size).joinToString(" ") { "${fl.t[it]},%.5f,%.5f".format(fl.x[it], fl.y[it]) }) }
                    tr.bodies.forEach { o.println("B ${it.tMs} %.3f %.3f %.3f %.3f %.4f".format(it.x1, it.y1, it.x2, it.y2, it.mass)) } }
                println("$name ${l.size} flights, court ${court?.let { "%.2f at %.1f %.1f %.2f".format(it.fit, it.x, it.y, it.z) }}, ms: scene ${(t1 - t0) / 1000000} court ${(t2 - t1) / 1000000} ball ${(t3 - t2) / 1000000}")
            } }
    }
}
