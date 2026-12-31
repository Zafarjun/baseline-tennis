package com.baseline.coach

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.SurfaceView
import android.view.WindowManager
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.baseline.coach.core.*
import com.baseline.coach.record.*
import java.io.File
import kotlin.concurrent.thread

/**
 * Measurements over USB, in debug builds only. "play" plays a session's highlights as separate files or as one joined file and logs every
 * pause between pictures; "encode" re-encodes a test video with this phone's encoder; "combos"
 * lists which qualities the camera supports, without turning it on.
 */
class ProbeActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (intent.getBooleanExtra("combos", false)) { runCatching { combos() }.onFailure { Log.e("Probe", "combos failed", it) }; finish(); return }
        intent.getStringExtra("encode")?.let { list -> thread { list.split(',').forEach { c -> runCatching { encode(c) }.onFailure { Log.e("Probe", "encode $c failed", it) } }; Log.i("Probe", "encode finished"); finish() }; return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val view = SurfaceView(this); setContentView(view)
        val s = Session.load(File(filesDir, "sessions/" + intent.getStringExtra("play")))!!
        val clips = Coach.report(s, null).highlights.sortedBy { it.durationMs }.take(3)
        thread {
            val u = clips.map { Uri.fromFile(s.file(it)) }
            val one = intent.getBooleanExtra("joined", false)
            val t0 = System.nanoTime()
            val list = if (one) listOf(Uri.fromFile(File(cacheDir, "probe.mp4").also { Log.i("Probe", "starts " + Reel.join(clips.map { c -> s.file(c) }, it) + " joined in ${(System.nanoTime() - t0) / 1_000_000} ms") })) else u
            runOnUiThread {
                val p = ExoPlayer.Builder(this).build(); var last = 0L; var n = 0; var late = 0; var worst = 0L
                p.setVideoSurfaceView(view); p.volume = 0f
                p.setVideoFrameMetadataListener { _, release, _, _ -> val g = (release - last) / 1_000_000; if (last > 0) { n++; if (g > 50) { late++; Log.i("Probe", "pause of $g ms after picture $n") }; worst = maxOf(worst, g) }; last = release }
                p.addListener(object : Player.Listener { override fun onPlaybackStateChanged(st: Int) { if (st == Player.STATE_ENDED) { Log.i("Probe", "done joined=$one pictures $n pauses $late worst $worst ms"); p.release(); finish() } } })
                p.setMediaItems(list.map { MediaItem.fromUri(it) }); p.prepare(); p.play()
            }
        }
    }

    /** "source:bitrate:keyframe seconds": re-encodes files/enc/source.mp4 with this phone's encoder, to compare size and quality. */
    private fun encode(c: String) {
        val (src, rate, gop) = c.split(':'); val dir = File(filesDir, "enc")
        val x = android.media.MediaExtractor().apply { setDataSource(File(dir, "$src.mp4").path); selectTrack(0) }; val f = x.getTrackFormat(0)
        val fps = src.substringAfter('_').toInt()
        val enc = android.media.MediaCodec.createEncoderByType("video/hevc")
        enc.configure(android.media.MediaFormat.createVideoFormat("video/hevc", f.getInteger("width"), f.getInteger("height")).apply {
            setInteger("color-format", android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger("bitrate", rate.toInt()); setInteger("frame-rate", fps); setInteger("i-frame-interval", gop.toInt())
        }, null, null, android.media.MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = enc.createInputSurface(); enc.start()
        val dec = android.media.MediaCodec.createDecoderByType(f.getString("mime")!!); dec.configure(f, surface, null, 0); dec.start()
        val out = File(dir, "out_${src}_${rate}_$gop.mp4"); val mux = android.media.MediaMuxer(out.path, 0); var track = -1; var bytes = 0L; var n = 0
        val i = android.media.MediaCodec.BufferInfo(); var fed = false; var ended = false
        while (true) {
            if (!fed) { val b = dec.dequeueInputBuffer(0); if (b >= 0) { val k = x.readSampleData(dec.getInputBuffer(b)!!, 0); if (k < 0) { dec.queueInputBuffer(b, 0, 0, 0, 4); fed = true } else { dec.queueInputBuffer(b, 0, k, x.sampleTime, 0); x.advance() } } }
            if (!ended) { val o = dec.dequeueOutputBuffer(i, 2000); if (o >= 0) { val end = i.flags and 4 != 0; if (i.size > 0) { dec.releaseOutputBuffer(o, i.presentationTimeUs * 1000); Thread.sleep(1000L / fps) } else dec.releaseOutputBuffer(o, false); if (end) { enc.signalEndOfInputStream(); ended = true } } }
            val e = enc.dequeueOutputBuffer(i, 2000)
            if (e == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(enc.outputFormat); mux.start() }
            if (e >= 0) { if (i.size > 0 && i.flags and 2 == 0) { mux.writeSampleData(track, enc.getOutputBuffer(e)!!, i); bytes += i.size; n++ }; enc.releaseOutputBuffer(e, false); if (i.flags and 4 != 0) break }
        }
        mux.stop(); mux.release(); enc.release(); dec.release(); x.release(); surface.release()
        Log.i("Probe", "encoded ${out.name} $n pictures, ${bytes * 8 * fps / n / 1000} kbit/s")
    }

    /** Asks Android whether preview, recording and player tracking can run together. The camera is not opened. */
    private fun combos() {
        val m = getSystemService(android.hardware.camera2.CameraManager::class.java); val id = m.cameraIdList.first()
        if (android.os.Build.VERSION.SDK_INT < 35 || !m.isCameraDeviceSetupSupported(id)) { Log.i("Probe", "combos: this phone cannot say"); return }
        val setup = m.getCameraDeviceSetup(id)
        for (q in Quality.entries) for (fps in listOf(30, 60)) {
            val r = setup.createCaptureRequest(android.hardware.camera2.CameraDevice.TEMPLATE_RECORD).apply { set(android.hardware.camera2.CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, android.util.Range(fps, fps)) }
            val pose = if (fps > 30) android.util.Size(1280, 720) else android.util.Size(640, 480)
            val outs = listOf(android.hardware.camera2.params.OutputConfiguration(android.util.Size(1280, 720), android.view.SurfaceHolder::class.java),
                android.hardware.camera2.params.OutputConfiguration(android.util.Size(q.width, q.height), android.media.MediaCodec::class.java), android.hardware.camera2.params.OutputConfiguration(android.graphics.ImageFormat.YUV_420_888, pose))
            val c = android.hardware.camera2.params.SessionConfiguration(android.hardware.camera2.params.SessionConfiguration.SESSION_REGULAR, outs).apply { sessionParameters = r.build() }
            Log.i("Probe", "${q.name} at $fps: " + runCatching { if (setup.isSessionConfigurationSupported(c)) "supported" else "not supported" }.getOrElse { it.toString() })
        }
        Log.i("Probe", "widest ${CameraSession.widest(this)}, smooth " + Quality.entries.map { CameraSession.smooth(this, it) })
    }
}
