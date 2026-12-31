package com.baseline.coach.record

import android.media.*
import java.io.File
import java.nio.ByteBuffer

/**
 * Joins points into one video without re-encoding, so picture and sound are exactly as recorded and playback
 * does not pause between points as it does when separate files are played one after another.
 */
object Reel {
    /** Returns the places, in milliseconds, where each source starts in [out]. */
    fun join(sources: List<File>, out: File): List<Long> {
        val starts = ArrayList<Long>()
        val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var ok = false
        try {
            var video = -1; var audio = -1; var header: ByteBuffer? = null; var base = 0L
            val buf = ByteBuffer.allocate(4 shl 20); val info = MediaCodec.BufferInfo()
            for (u in sources) {
                val x = MediaExtractor()
                try {
                    x.setDataSource(u.path)
                    val f = (0 until x.trackCount).map { x.getTrackFormat(it) }
                    val v = f.indexOfFirst { it.getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }; val a = f.indexOfFirst { it.getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
                    if (v < 0) continue
                    val h = f[v].getByteBuffer("csd-0")
                    if (video < 0) {
                        if (f[v].containsKey(MediaFormat.KEY_ROTATION)) mux.setOrientationHint(f[v].getInteger(MediaFormat.KEY_ROTATION))
                        video = mux.addTrack(f[v]); if (a >= 0) audio = mux.addTrack(f[a]); header = h; mux.start()
                    } else if (h != header) continue   // recorded with other settings: it cannot share one track
                    x.selectTrack(v); if (a >= 0 && audio >= 0) x.selectTrack(a)
                    starts.add(base / 1000)
                    var end = base; var last = base; var gap = 33_333L
                    while (true) {
                        val n = x.readSampleData(buf, 0); if (n < 0) break
                        val isVideo = x.sampleTrackIndex == v
                        val t = base + x.sampleTime
                        info.set(0, n, t, if (x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        mux.writeSampleData(if (isVideo) video else audio, buf, info)
                        if (isVideo) { if (t > last) gap = minOf(t - last, 66_666); last = t }
                        end = maxOf(end, t + if (isVideo) gap else 23_220)
                        x.advance()
                    }
                    base = end
                } finally { x.release() }
            }
            check(video >= 0) { "No video to join" }
            mux.stop(); ok = true
        } finally { runCatching { mux.release() }; if (!ok) out.delete() }
        return starts
    }
}
