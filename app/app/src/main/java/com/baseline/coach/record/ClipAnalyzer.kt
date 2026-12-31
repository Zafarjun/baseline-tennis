package com.baseline.coach.record

import android.media.*
import com.baseline.coach.core.*
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import kotlin.math.abs

/**
 * Measures strokes from the saved videos after play. Doing it here and not while filming means a flat battery or a
 * crash cannot lose the report: it can always be made again from the clips.
 */
class ClipAnalyzer {
    private class Seen(val poses: List<Pose>, val handled: Boolean)

    fun analyse(s: Session, onProgress: (Float) -> Unit) {
        rejoin(s); onProgress(0.01f)
        val clips = synchronized(s) { s.clips.toList() }
        val poses = ArrayList<Pose>(); val hits = ArrayList<Hit>()
        PoseDetection.getClient(PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.STREAM_MODE).build()).use { d ->
            clips.forEachIndexed { i, c ->
                onProgress(i.toFloat() / clips.size)
                if (!s.file(c).exists()) return@forEachIndexed   // deleted meanwhile
                val h = runCatching { hits(s, c) }.getOrDefault(emptyList())
                val v = runCatching { look(s, c, d) }.getOrNull() ?: return@forEachIndexed
                if (!v.handled) { hits.addAll(h); poses.addAll(v.poses) }
                synchronized(s) { s.clips.firstOrNull { it.startMs == c.startMs }?.let { s.replace(it, it.copy(hits = h.count { x -> x.level >= 12f }, handled = v.handled)) } }
            }
        }
        val strokes = StrokeAnalyzer.analyse(poses, hits).filter { s.clipFor(it.tMs) != null }
        synchronized(s) { s.strokes = strokes; s.measured = Session.MEASURE; s.save() }
        onProgress(1f)
    }

    /** Joins points that were cut in two. If a join fails, the parts stay as they are. */
    private fun rejoin(s: Session) = synchronized(s) { s.splitPoints() }.forEach { parts ->
        val whole = java.io.File(s.dir, parts.first().file.removeSuffix(".mp4") + "_whole.mp4")
        runCatching {
            check(Reel.join(parts.map { s.file(it) }, whole).size == parts.size && whole.length() > parts.sumOf { it.bytes } * 9 / 10)
            s.merge(parts, whole)
        }.onFailure { whole.delete() }
    }

    private inline fun decode(s: Session, c: Clip, kind: String, setUp: (MediaFormat) -> Unit, onOutput: (MediaCodec, Int, MediaCodec.BufferInfo, MediaFormat) -> Unit) {
        val x = MediaExtractor()
        try {
            x.setDataSource(s.file(c).path)
            val i = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith(kind) } ?: return
            x.selectTrack(i); val f = x.getTrackFormat(i); setUp(f)
            val codec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(f, null, null, 0); codec.start()
                val info = MediaCodec.BufferInfo(); var fed = false; var idle = 0
                while (idle < 300) {
                    if (!fed) {
                        val b = codec.dequeueInputBuffer(0)
                        if (b >= 0) {
                            val n = x.readSampleData(codec.getInputBuffer(b)!!, 0)
                            if (n < 0) { codec.queueInputBuffer(b, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { codec.queueInputBuffer(b, 0, n, x.sampleTime, 0); x.advance() }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    if (o < 0) { idle++; continue }
                    idle = 0
                    if (info.size > 0) onOutput(codec, o, info, codec.outputFormat)
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            } finally { runCatching { codec.stop() }; codec.release() }
        } finally { x.release() }
    }

    private fun hits(s: Session, c: Clip): List<Hit> {
        val out = ArrayList<Hit>(); var d: HitDetector? = null
        decode(s, c, "audio/", {}) { codec, o, info, f ->
            val det = d ?: HitDetector(f.getInteger(MediaFormat.KEY_SAMPLE_RATE)) { out.add(it.copy(tMs = it.tMs + c.startMs)) }.also { d = it }
            val b = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer(); val ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val pcm = ShortArray(b.remaining() / ch) { b.get(it * ch) }
            det.process(pcm, pcm.size, info.presentationTimeUs)
        }
        return out
    }

    private fun look(s: Session, c: Clip, d: PoseDetector): Seen {
        val poses = ArrayList<Pose>(); var n = 0; var next = 0L; var turn = 0; var moving = 0
        val grids = ArrayDeque<IntArray>()
        decode(s, c, "video/", { f ->
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            turn = if (f.containsKey(MediaFormat.KEY_ROTATION)) f.getInteger(MediaFormat.KEY_ROTATION) else 0
        }) { codec, o, info, _ ->
            if (info.presentationTimeUs >= next) codec.getOutputImage(o)?.let { img ->   // 15 pictures a second is enough to see a swing
                n++; next = info.presentationTimeUs + 60_000
                val g = grid(img); grids.addLast(g)
                if (grids.size > 6) { val old = grids.removeFirst(); if (g.indices.map { abs(g[it] - old[it]) }.sorted()[g.size / 2] > MOVED) moving++ }
                val up = turn % 180 == 0; val w = if (up) img.width else img.height; val h = if (up) img.height else img.width
                val p = Tasks.await(d.process(InputImage.fromMediaImage(img, turn)))
                CameraSession.convert(p, c.startMs + info.presentationTimeUs / 1000, w, h)?.takeIf { it.length >= Pose.MIN_LENGTH }?.let { poses.add(it) }
                img.close()
            }
        }
        return Seen(poses, moving > n * .15f)
    }

    /** Brightness at 18 x 10 points. If most of them change together, the phone itself moved. */
    private fun grid(img: Image): IntArray {
        val p = img.planes[0]; val b = p.buffer
        return IntArray(180) { i -> val x = (i % 18 * 2 + 1) * img.width / 36; val y = (i / 18 * 2 + 1) * img.height / 20; b.get(y * p.rowStride + x * p.pixelStride).toInt() and 255 }
    }

    private companion object { const val MOVED = 6 }
}
