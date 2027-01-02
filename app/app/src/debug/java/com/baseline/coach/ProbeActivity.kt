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
 * pause between pictures; "encode" re-encodes a test video with this phone's encoder; "judge" makes the whole report
 * for a session in the files folder and writes down everything that was measured, with "poses" only the player; "aac" measures how late the phone's sound encoder makes a click; "combos" lists which qualities the camera supports, without turning it on;
 * "show" opens the app in "light" or "dark" colours, and sideways with "land", without touching the phone's own settings.
 */
class ProbeActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (intent.getBooleanExtra("combos", false)) { runCatching { combos() }.onFailure { Log.e("Probe", "combos failed", it) }; finish(); return }
        if (intent.getBooleanExtra("aac", false)) { thread { runCatching { aac() }.onFailure { Log.e("Probe", "aac failed", it) }; finish() }; return }
        intent.getStringExtra("judge")?.let { l -> window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); thread { l.split(',').forEach { c -> runCatching { judge(c) }.onFailure { Log.e("Probe", "judge $c failed", it) } }; Log.i("Probe", "judge finished"); runOnUiThread { finish() } }; return }
        intent.getStringExtra("show")?.let { show(it); finish(); return }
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

    private fun show(how: String) {
        if (android.os.Build.VERSION.SDK_INT >= 31) getSystemService(android.app.UiModeManager::class.java).setApplicationNightMode(if ("light" in how) android.app.UiModeManager.MODE_NIGHT_NO else if ("dark" in how) android.app.UiModeManager.MODE_NIGHT_YES else android.app.UiModeManager.MODE_NIGHT_AUTO)
        turned?.let { application.unregisterActivityLifecycleCallbacks(it) }
        turned = object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { if (a is MainActivity) a.requestedOrientation = if ("land" in how) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            override fun onActivityCreated(a: Activity, b: Bundle?) {} ; override fun onActivityStarted(a: Activity) {} ; override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {} ; override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {} ; override fun onActivityDestroyed(a: Activity) {}
        }.also { application.registerActivityLifecycleCallbacks(it) }
        startActivity(android.content.Intent(this, MainActivity::class.java))
    }
    private companion object { var turned: android.app.Application.ActivityLifecycleCallbacks? = null }

    /** Encodes silence with a click every half second, exactly as a recording does, saves it, decodes it and says where each click ended up. */
    private fun aac() {
        val rate = 44_100; val f = File(cacheDir, "aac.mp4"); val enc = android.media.MediaCodec.createEncoderByType("audio/mp4a-latm")
        enc.configure(android.media.MediaFormat.createAudioFormat("audio/mp4a-latm", rate, 1).apply { setInteger("aac-profile", 2); setInteger("bitrate", Quality.AUDIO_BPS); setInteger("max-input-size", 8192) }, null, null, 1); enc.start()
        val mux = android.media.MediaMuxer(f.path, 0); var track = -1; val i = android.media.MediaCodec.BufferInfo(); var n = 0L; var firstOut = -1L; var out = 0; val end = rate * 6L; var fed = false
        while (true) {
            if (!fed) { val b = enc.dequeueInputBuffer(5000); if (b >= 0) { val q = enc.getInputBuffer(b)!!.order(java.nio.ByteOrder.nativeOrder()); val s = ShortArray(1024) { k -> val at = (n + k) % (rate / 2); if (at in 0..40) (20000 * Math.sin(at * .6)).toInt().toShort() else 0 }; q.asShortBuffer().put(s)
                fed = n >= end; enc.queueInputBuffer(b, 0, 2048, n * 1_000_000 / rate, if (fed) 4 else 0); n += 1024 } }
            val o = enc.dequeueOutputBuffer(i, 5000); if (o == -2) { Log.i("Probe", "aac format ${enc.outputFormat}"); track = mux.addTrack(enc.outputFormat); mux.start() }
            if (o >= 0) { if (i.size > 0 && i.flags and 2 == 0) { if (firstOut < 0) firstOut = i.presentationTimeUs; if (out++ >= 50) { i.presentationTimeUs -= 1_000_000; mux.writeSampleData(track, enc.getOutputBuffer(o)!!, i) } }; enc.releaseOutputBuffer(o, false); if (i.flags and 4 != 0) break }
        }
        mux.stop(); mux.release(); Log.i("Probe", "aac ${enc.name} first stamp $firstOut us"); enc.release()
        val x = android.media.MediaExtractor().apply { setDataSource(f.path); selectTrack(0) }; val m = x.getTrackFormat(0); val dec = android.media.MediaCodec.createDecoderByType("audio/mp4a-latm"); dec.configure(m, null, null, 0); dec.start(); fed = false; val late = ArrayList<Double>(); var last = -1.0
        while (true) {
            if (!fed) { val b = dec.dequeueInputBuffer(5000); if (b >= 0) { val k = x.readSampleData(dec.getInputBuffer(b)!!, 0); if (k < 0) { dec.queueInputBuffer(b, 0, 0, 0, 4); fed = true } else { dec.queueInputBuffer(b, 0, k, x.sampleTime, 0); x.advance() } } }
            val o = dec.dequeueOutputBuffer(i, 5000)
            if (o >= 0) { val b = dec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer(); for (k in 0 until i.size / 2) { val t = i.presentationTimeUs / 1e6 + k.toDouble() / rate; if (Math.abs(b.get(k).toInt()) > 6000 && t - last > .2) { last = t; late.add((t + 1.0) * 1000 - Math.round((t + 1.0) * 2) * 500.0) } }; dec.releaseOutputBuffer(o, false); if (i.flags and 4 != 0) break }
        }
        dec.release(); Log.i("Probe", "aac clicks late by ms: " + late.joinToString { "%.1f".format(it) })
    }

    private fun judge(id: String) {
        val dir = File(filesDir, "sessions/$id"); val s = Session.load(dir)!!; val fast = intent.getBooleanExtra("poses", false); for (c in s.clips.toList()) s.replace(c, c.copy(judged = if (fast) Session.JUDGE else 0)); if (!fast) s.court = null; val t0 = System.nanoTime(); val a = ClipAnalyzer(); var n = 0
        val out = File(filesDir, "poses_$id.txt").printWriter()
        a.onPoses = { c, l -> synchronized(out) { l.forEach { p -> out.println("${c.startMs} ${p.tMs} ${p.aspect} " + p.k.joinToString(" ") { "%.4f,%.4f,%.2f".format(java.util.Locale.US, it.x, it.y, it.p) }) } } }
        val sights = File(filesDir, "sights_$id").apply { mkdirs() }
        a.onSight = { c, g -> File(sights, "${id}_${c.file.removeSuffix(".mp4")}.txt").printWriter().use { o -> fun f(v: Number) = "%.5f".format(java.util.Locale.US, v.toDouble())
                o.println("V ${(1 / g.pixel * 16 / 9).toInt()} ${(1 / g.pixel + .5).toInt()} ${g.fps}"); g.court?.let { k -> o.println("C ${k.params.joinToString(" ")} ${k.fit}") }; g.hits.forEach { h -> o.println("H ${h.tMs} ${h.level}") }
                g.flights.forEach { q -> o.println("F " + (0 until q.size).joinToString(" ") { "${q.t[it]},${f(q.x[it])},${f(q.y[it])}" }) }; g.bodies.forEach { b -> o.println("B ${b.tMs} ${f(b.x1)} ${f(b.y1)} ${f(b.x2)} ${f(b.y2)} ${f(b.mass)}") } }
            Log.i("Probe", "${c.file} ${++n}: ${g.flights.size} flights, court ${g.court?.let { "%.2f at %.1f %.1f %.1f".format(it.fit, it.x, it.y, it.z) }}, ${(System.nanoTime() - t0) / 1_000_000_000} s, ${a.timing}") }
        val worn = File(filesDir, "looks_$id.txt").printWriter(); a.onWorn = { c, l -> l.forEach { worn.println("${c.startMs} ${it.first} " + it.second.joinToString(" ") { v -> "%.3f".format(java.util.Locale.US, v) }) } }
        var said = 0L; a.analyse(s) { p -> if (System.nanoTime() - said > 10e9) { said = System.nanoTime(); Log.i("Probe", "%.0f%% after %d s".format(p * 100, (said - t0) / 1_000_000_000)) } }; out.close(); worn.close()
        Log.i("Probe", "judged $id in ${(System.nanoTime() - t0) / 1_000_000_000} s: ${s.clips.size} clips, ${s.seen.size} rallies, ${s.balls.size} shots, ${s.strokes.size} strokes, score ${s.score()}, ${s.unsure().size} to check, ends ${s.seen.count { it.aNear != null }}")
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
