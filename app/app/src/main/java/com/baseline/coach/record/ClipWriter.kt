package com.baseline.coach.record

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

data class SavedClip(val file: String, val startMs: Long, val endMs: Long, val bytes: Long)

/** Writes only confirmed play to disk. All times are System.nanoTime() in microseconds. */
class ClipWriter(private val dir: File, private val rotation: Int, private val onSaved: (SavedClip) -> Unit) {
    private val ring = SampleRing(HOLD_US)
    private var videoFormat: MediaFormat? = null
    private var audioFormat: MediaFormat? = null
    private var muxer: MediaMuxer? = null
    private var file: File? = null
    private var vTrack = -1
    private var aTrack = -1
    private var t0 = 0L
    private var lastUs = 0L
    private var lastV = -1L
    private var lastA = -1L
    private var count = 0

    val writing get() = muxer != null
    @get:Synchronized val memoryBytes get() = ring.bytes

    @Synchronized fun format(video: Boolean, f: MediaFormat) { if (video) videoFormat = f else audioFormat = f }

    @Synchronized fun add(s: Sample) { ring.add(s); if (muxer == null) ring.trim() }

    /** Opens a clip starting at the keyframe at or before [fromUs]. False if nothing is encoded yet. */
    @Synchronized fun open(fromUs: Long): Boolean {
        if (muxer != null) return true
        val vf = videoFormat ?: return false
        t0 = ring.seekKeyframe(fromUs) ?: return false
        val f = File(dir, "clip_%03d.mp4".format(++count))
        val m = MediaMuxer(f.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        m.setOrientationHint(rotation)
        vTrack = m.addTrack(vf)
        aTrack = audioFormat?.let { m.addTrack(it) } ?: -1
        m.start()
        muxer = m; file = f; lastUs = t0; lastV = -1; lastA = -1
        return true
    }

    /** Commits samples up to [untilUs], the end of play confirmed so far. */
    @Synchronized fun commit(untilUs: Long) {
        val m = muxer ?: return
        for (s in ring.takeUntil(untilUs)) {
            val track = if (s.video) vTrack else aTrack
            if (track < 0) continue
            val pts = s.ptsUs - t0
            if (s.video) { if (pts <= lastV) continue; lastV = pts } else { if (pts <= lastA) continue; lastA = pts }
            val info = MediaCodec.BufferInfo().apply { set(0, s.data.size, pts, if (s.key && s.video) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0) }
            m.writeSampleData(track, ByteBuffer.wrap(s.data), info)
            if (s.ptsUs > lastUs) lastUs = s.ptsUs
        }
    }

    @Synchronized fun close(untilUs: Long) {
        val m = muxer ?: return
        commit(untilUs)
        val f = file!!
        val ok = lastV >= 0 && runCatching { m.stop() }.isSuccess
        runCatching { m.release() }
        muxer = null; file = null
        if (ok) onSaved(SavedClip(f.name, t0 / 1000, lastUs / 1000, f.length())) else f.delete()
    }

    companion object { const val HOLD_US = 12_000_000L }
}
