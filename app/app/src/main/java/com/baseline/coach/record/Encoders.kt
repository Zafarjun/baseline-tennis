package com.baseline.coach.record

import android.annotation.SuppressLint
import android.media.*
import android.os.SystemClock
import android.view.Surface
import com.baseline.coach.core.Quality
import kotlin.concurrent.thread
import kotlin.math.abs

/** Hardware video encoder fed by the camera. Prefers HEVC, which is about 40% smaller than H.264. */
class VideoEncoder(q: Quality, fps: Int, private val out: ClipWriter) {
    val codec: MediaCodec
    val surface: Surface
    val mime: String
    @Volatile private var running = true
    private var offsetUs: Long? = null
    private val worker: Thread

    init {
        var made: Pair<MediaCodec, String>? = null
        for (type in listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)) {
            val f = MediaFormat.createVideoFormat(type, q.width, q.height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                // H.264 needs more bits for the same picture.
                setInteger(MediaFormat.KEY_BIT_RATE, q.videoBps(fps).let { if (type == MediaFormat.MIMETYPE_VIDEO_HEVC) it else it * 8 / 5 })
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            var c: MediaCodec? = null
            made = runCatching {
                c = MediaCodec.createEncoderByType(type)
                c!!.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); c!! to type
            }.onFailure { c?.release() }.getOrNull()
            if (made != null) break
        }
        val (c, t) = made ?: error("This phone has no usable video encoder for ${q.label}")
        codec = c; mime = t
        surface = codec.createInputSurface()
        codec.start()
        worker = thread(name = "video-encoder") { drain() }
    }

    private fun drain() {
        val info = MediaCodec.BufferInfo()
        while (running) {
            val i = try { codec.dequeueOutputBuffer(info, 20_000) } catch (e: IllegalStateException) { break }
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { out.format(true, codec.outputFormat); continue }
            if (i < 0) continue
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val b = codec.getOutputBuffer(i)!!; b.position(info.offset); b.limit(info.offset + info.size)
                val d = ByteArray(info.size); b.get(d)
                out.add(Sample(info.presentationTimeUs + clockOffset(info.presentationTimeUs), true, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0, d))
            }
            codec.releaseOutputBuffer(i, false)
        }
    }

    /** Cameras stamp frames with either of two system clocks; shift both onto nanoTime. */
    private fun clockOffset(pts: Long): Long = offsetUs ?: run {
        val mono = System.nanoTime() / 1000; val boot = SystemClock.elapsedRealtimeNanos() / 1000
        (if (abs(pts - boot) < abs(pts - mono)) mono - boot else 0L).also { offsetUs = it }
    }

    fun stop() { running = false; worker.join(500); runCatching { codec.stop() }; codec.release(); surface.release() }
}

/** Microphone capture: feeds the hit detector and the AAC track. */
class AudioPipe(private val out: ClipWriter, private val onPcm: (ShortArray, Int, Long) -> Unit) {
    @Volatile private var running = true
    private val rec: AudioRecord
    private val codec: MediaCodec
    private val worker: Thread

    init {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        @SuppressLint("MissingPermission")
        rec = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "The microphone is not available" }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, Quality.AUDIO_BPS)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start(); rec.startRecording()
        worker = thread(name = "audio") { loop() }
    }

    private fun loop() {
        val pcm = ShortArray(1024); val info = MediaCodec.BufferInfo()
        var frames = 0L
        var start = 0L
        var read = 0L
        while (running) {
            val n = rec.read(pcm, 0, pcm.size)
            if (n <= 0) continue
            // The microphone's own clock says when these samples were captured. Follow it smoothly so sound stays with the picture
            // for hours, and jump only if the microphone stalled.
            val heard = capturedAt(read) ?: (System.nanoTime() / 1000 - n * 1_000_000L / RATE)
            read += n
            var t = start + frames * 1_000_000 / RATE
            if (frames == 0L || abs(heard - t) > 120_000) { start = heard; frames = 0; t = start } else start += (heard - t) / 64
            frames += n
            onPcm(pcm, n, t)
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
                val b = codec.getInputBuffer(i)!!; b.clear(); b.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer().put(pcm, 0, n)
                codec.queueInputBuffer(i, 0, n * 2, t, 0)
            }
            while (true) {
                val o = codec.dequeueOutputBuffer(info, 0)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { out.format(false, codec.outputFormat); continue }
                if (o < 0) break
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val b = codec.getOutputBuffer(o)!!; b.position(info.offset); b.limit(info.offset + info.size)
                    val d = ByteArray(info.size); b.get(d); out.add(Sample(info.presentationTimeUs - DELAY_US, false, true, d))
                }
                codec.releaseOutputBuffer(o, false)
            }
        }
    }

    private val stamp = AudioTimestamp()
    /** When sample number [frame] reached the microphone, in System.nanoTime() microseconds. */
    private fun capturedAt(frame: Long): Long? =
        if (rec.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && stamp.nanoTime > 0) stamp.nanoTime / 1000 + (frame - stamp.framePosition) * 1_000_000 / RATE else null

    fun stop() { running = false; worker.join(500); runCatching { rec.stop() }; rec.release(); runCatching { codec.stop() }; codec.release() }

    companion object {
        const val RATE = 44_100
        /** AAC comes out of its encoder two frames after it went in, but is stamped as if it did not, so uncorrected sound runs 46 ms behind the picture. Measured with ProbeActivity. */
        const val DELAY_US = 2048 * 1_000_000L / RATE
    }
}
