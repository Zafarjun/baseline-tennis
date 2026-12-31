package com.baseline.coach.record

import android.content.*
import android.hardware.*
import android.os.BatteryManager
import android.os.PowerManager
import android.view.Surface
import com.baseline.coach.core.*
import java.io.File
import kotlin.math.sqrt

/** [stop] is set when the recording has to end by itself, with the reason in words for the player. */
data class RecorderState(val live: Boolean = false, val elapsedMs: Long = 0, val playMs: Long = 0, val bytes: Long = 0, val clips: Int = 0,
                         val playerSeen: Boolean = false, val moving: Boolean = false, val hot: Boolean = false, val score: Score = Score(), val stop: String? = null)

/** Runs one recording: watches continuously, saves only points. */
class SessionRecorder(private val ctx: Context, root: File, quality: Quality, private val kind: String, preview: Surface, displayDegrees: Int, zoom: Float, fps: Int,
                      private val simulateHits: Boolean = false, private val onState: (RecorderState) -> Unit) : PlayDetector.Listener, SensorEventListener {
    private val startMs = System.nanoTime() / 1_000_000
    val session = System.currentTimeMillis().let { Session(File(root, it.toString()).apply { mkdirs() }, quality, it, kind) }
    private val lock = Any()
    private val detector = PlayDetector(this)
    private var state = RecorderState()
    private var lastPush = 0L
    private var lastSeen = 0L
    private var movedMs = -10_000L
    private var pendingOpen = -1L
    private var confirmed = 0L

    private val writer: ClipWriter
    private val video: VideoEncoder
    private val audio: AudioPipe
    val camera: CameraSession
    private val sensors = ctx.getSystemService(SensorManager::class.java)
    private val power = ctx.getSystemService(PowerManager::class.java)
    private val heat = PowerManager.OnThermalStatusChangedListener { t ->
        // Look for the player less often as the phone warms up, before Android slows everything down.
        camera.poseEveryMs = if (t >= PowerManager.THERMAL_STATUS_SEVERE) 300 else if (t >= PowerManager.THERMAL_STATUS_MODERATE) 160 else 80
        camera.setFps(if (t >= PowerManager.THERMAL_STATUS_SEVERE) 30 else fps)
        synchronized(lock) { state = state.copy(hot = t >= PowerManager.THERMAL_STATUS_SEVERE) }
    }
    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            if (level <= LAST_BATTERY && i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0) end("The battery was down to $level%, so the recording was finished and saved.")
        }
    }

    init {
        val opened = ArrayList<() -> Unit>()
        try {
            lateinit var v: VideoEncoder
            val rot = CameraSession.rotationFor(ctx, displayDegrees)
            writer = ClipWriter(session.dir, rot) { c ->
                val clip = Clip(c.file, c.startMs - startMs, c.endMs - startMs, c.bytes)
                synchronized(session) { session.clips.add(clip); session.totalMs = now() - startMs; session.save() }
            }
            v = VideoEncoder(quality, fps, writer); video = v; opened.add { v.stop() }
            val hd = HitDetector(AudioPipe.RATE) { h -> synchronized(lock) { detector.onHit(h) } }
            audio = AudioPipe(writer) { pcm, n, t -> hd.process(pcm, n, t); tick() }
            opened.add { audio.stop() }
            camera = CameraSession(ctx, preview, video.surface, displayDegrees, zoom, fps, ::onPose) { end(it) }
            camera.open()
        } catch (e: Throwable) { opened.reversed().forEach { runCatching { it() } }; session.dir.deleteRecursively(); throw e }
        sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sensors.registerListener(this, it, 100_000) }
        power.addThermalStatusListener(heat)
        ctx.registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    private fun now() = System.nanoTime() / 1_000_000

    // The phone stands still during play, so any real turning means it is being set up or picked up.
    private var turning = 0
    override fun onSensorChanged(e: SensorEvent) {
        val v = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
        turning = if (v > HANDLED) turning + 1 else 0
        if (turning >= 3) synchronized(lock) { movedMs = now(); detector.onMoved(movedMs) }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    /** The score is kept by the player, from the screen, the volume keys or a Bluetooth camera remote. */
    fun point(me: Boolean) { synchronized(session) { session.results.add(PointResult(now() - startMs, me)); session.save() }; push(force = true) }
    fun undo() { synchronized(session) { session.results.removeLastOrNull(); session.save() }; push(force = true) }

    private fun onPose(p: Pose) = synchronized(lock) { if (p.length >= Pose.MIN_LENGTH) lastSeen = p.tMs; detector.onPose(p) }

    private fun tick() {
        synchronized(lock) {
            if (simulateHits) simulate()
            detector.tick(now())
            // The encoder may not have produced a frame yet when the first point starts.
            if (pendingOpen >= 0 && writer.open(pendingOpen * 1000)) pendingOpen = -1
        }
        push()
    }

    private var nextFake = 6000L
    /** Debug builds only: a rally from 6 s to 15 s, for testing where there is no court. */
    private fun simulate() { val t = now() - startMs; if (t >= nextFake && nextFake <= 15_000) { detector.onHit(Hit(startMs + nextFake, 20f)); nextFake += 1500 } }

    override fun onStart(fromMs: Long) { if (!writer.open(fromMs * 1000)) pendingOpen = fromMs }
    override fun onConfirmed(untilMs: Long) { confirmed = untilMs }
    override fun onEnd(untilMs: Long) { pendingOpen = -1; writer.close(untilMs * 1000) }

    private fun push(force: Boolean = false) {
        val t = now()
        if (!force && t - lastPush < 250) return
        lastPush = t
        if (session.dir.usableSpace < LAST_SPACE) end("The phone is almost out of storage, so the recording was finished and saved.")
        val s = synchronized(lock) {
            if (detector.live) writer.commit(confirmed * 1000)
            synchronized(session) {
                state = state.copy(live = detector.live, elapsedMs = t - startMs, playMs = session.playMs, bytes = session.bytes, clips = session.clips.size,
                    playerSeen = t - lastSeen < 1500, moving = t - movedMs < PlayDetector.HANDLED_MS, score = Score.of(session.results))
            }
            state
        }
        onState(s)
    }

    private fun end(why: String) { val s = synchronized(lock) { state = state.copy(stop = state.stop ?: why); state }; onState(s) }

    /** Stops and returns the finished session, or null if no play was found. Strokes are measured afterwards, from the clips. */
    fun stop(): Session? {
        sensors.unregisterListener(this); power.removeThermalStatusListener(heat); runCatching { ctx.unregisterReceiver(battery) }
        camera.close(); audio.stop()
        synchronized(lock) { detector.finish(now()) }
        video.stop()
        synchronized(session) {
            session.totalMs = now() - startMs
            if (session.clips.isEmpty()) { session.dir.deleteRecursively(); return null }
            session.save()
        }
        return session
    }

    companion object {
        const val HANDLED = 0.25f              // radians a second
        private const val LAST_BATTERY = 5     // percent
        private const val LAST_SPACE = 300_000_000L
    }
}
