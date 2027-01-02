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
                         val playerSeen: Boolean = false, val moving: Boolean = false, val hot: Boolean = false, val board: Board = Board(Session.PLAYER_A, Session.PLAYER_B, Score()),
                         val marks: Int = 0, val judging: Boolean = false, val stop: String? = null)

/** What the player chose before recording. */
data class Plan(val quality: Quality, val fps: Int, val kind: String, val doubles: Boolean, val a: String, val b: String, val auto: Boolean)

/** Runs one recording: watches continuously, saves only points. */
class SessionRecorder(private val ctx: Context, root: File, private val plan: Plan, preview: Surface, displayDegrees: Int, zoom: Float,
                      private val simulateHits: Boolean = false, private val onState: (RecorderState) -> Unit) : PlayDetector.Listener, SensorEventListener {
    private val startMs = System.nanoTime() / 1_000_000
    val session = System.currentTimeMillis().let { Session(File(root, it.toString()).apply { mkdirs() }, plan.quality, it, plan.kind, doubles = plan.doubles).apply { auto = plan.auto; lens = CameraSession.lens(ctx, zoom); players(plan.a, plan.b) } }
    private val lock = Any()
    private val detector = PlayDetector(this)
    private var state = RecorderState()
    private var lastPush = 0L
    private var lastSeen = 0L
    private var movedMs = -10_000L
    private var pendingOpen = -1L
    private var confirmed = 0L

    /** Judges points between points, on one unhurried thread. It may fall behind in a long rally and catch up later; what is left is judged after the match. */
    private val umpire = java.util.concurrent.ThreadPoolExecutor(1, 1, 0, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue()) { Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); it.run() }, "umpire") }
    private val watcher = ClipAnalyzer()
    @Volatile private var board = session.board()

    private val writer: ClipWriter
    private val video: VideoEncoder
    private val audio: AudioPipe
    val camera: CameraSession
    private val sensors = ctx.getSystemService(SensorManager::class.java)
    private val power = ctx.getSystemService(PowerManager::class.java)
    private val heat = PowerManager.OnThermalStatusChangedListener { t ->
        // Look for the player less often as the phone warms up, before Android slows everything down.
        camera.poseEveryMs = if (t >= PowerManager.THERMAL_STATUS_SEVERE) 300 else if (t >= PowerManager.THERMAL_STATUS_MODERATE) 160 else 80
        camera.setFps(if (t >= PowerManager.THERMAL_STATUS_SEVERE) 30 else plan.fps)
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
                if (session.keepsScore) umpire { if (!state.hot) watcher.judge(session, clip) }
            }
            v = VideoEncoder(plan.quality, plan.fps, writer); video = v; opened.add { v.stop() }
            val hd = HitDetector(AudioPipe.RATE) { h -> synchronized(lock) { detector.onHit(h) } }
            audio = AudioPipe(writer) { pcm, n, t -> hd.process(pcm, n, t); tick() }
            opened.add { audio.stop() }
            camera = CameraSession(ctx, preview, video.surface, displayDegrees, zoom, plan.fps, ::onPose) { end(it) }
            camera.open()
        } catch (e: Throwable) { opened.reversed().forEach { runCatching { it() } }; session.dir.deleteRecursively(); throw e }
        sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sensors.registerListener(this, it, 100_000) }
        power.addThermalStatusListener(heat)
        ctx.registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    private fun now() = System.nanoTime() / 1_000_000
    fun nowMs() = now() - startMs

    // The phone stands still during play, so any real turning means it is being set up or picked up.
    private var turning = 0
    override fun onSensorChanged(e: SensorEvent) {
        val v = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
        turning = if (v > HANDLED) turning + 1 else 0
        if (turning >= 3) synchronized(lock) { movedMs = now(); detector.onMoved(movedMs) }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    /** Does [work] on the umpire's thread, then works out the score again. */
    private fun umpire(work: () -> Unit) {
        runCatching { umpire.execute {
            synchronized(lock) { state = state.copy(judging = true) }
            runCatching { work(); board = session.board() }.onFailure { android.util.Log.w("Baseline", "The live score skipped a point", it) }
            synchronized(lock) { state = state.copy(judging = umpire.queue.isNotEmpty()) }; push(force = true)
        } }
    }

    /** Changes the lens. Where the camera seemed to stand no longer holds. */
    fun zoom(z: Float) { synchronized(session) { session.lens = CameraSession.lens(ctx, z); session.court = null }; camera.setZoom(z) }

    /** The player can always overrule the score, from the screen, the volume keys or a Bluetooth camera remote. */
    fun point(a: Boolean) { synchronized(session) { session.results.add(PointResult(now() - startMs, a)); session.save() }; rescore() }
    fun undo() { synchronized(session) { session.results.removeLastOrNull(); session.save() }; rescore() }
    fun rescore() = if (session.keepsScore) umpire {} else { board = session.board(); push(force = true) }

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
                    playerSeen = t - lastSeen < 1500, moving = t - movedMs < PlayDetector.HANDLED_MS, board = board, marks = session.results.size)
            }
            state
        }
        onState(s)
    }

    private fun end(why: String) { val s = synchronized(lock) { state = state.copy(stop = state.stop ?: why); state }; onState(s) }

    /** Stops and returns the finished session, or null if no play was found. Strokes are measured afterwards, from the clips. */
    fun stop(): Session? {
        sensors.unregisterListener(this); power.removeThermalStatusListener(heat); runCatching { ctx.unregisterReceiver(battery) }
        // Whatever the umpire has not seen yet is judged with the report.
        watcher.stopped = true; umpire.shutdownNow(); umpire.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS)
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
