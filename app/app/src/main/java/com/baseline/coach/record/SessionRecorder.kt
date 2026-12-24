package com.baseline.coach.record

import android.content.Context
import android.view.Surface
import com.baseline.coach.core.*
import java.io.File

data class RecorderState(val live: Boolean = false, val elapsedMs: Long = 0, val playMs: Long = 0, val bytes: Long = 0,
                         val clips: Int = 0, val playerSeen: Boolean = false, val nearSide: Boolean = true, val error: String? = null)

/** Runs one recording: watches continuously, saves only points. */
class SessionRecorder(ctx: Context, root: File, quality: Quality, kind: String, preview: Surface, displayDegrees: Int,
                      private val simulateHits: Boolean = false, private val onState: (RecorderState) -> Unit) : PlayDetector.Listener {
    private val startMs = System.nanoTime() / 1_000_000
    val session = Session(File(root, System.currentTimeMillis().toString()).apply { mkdirs() }, quality, System.currentTimeMillis(), kind)
    private val lock = Any()
    private val poses = ArrayList<Pose>()
    private val hits = ArrayList<Hit>()
    private val detector = PlayDetector(this)
    private var state = RecorderState()
    private var lastPush = 0L
    private var lastSeen = 0L
    private var pendingOpen = -1L
    @Volatile private var nearSide = true

    private val writer: ClipWriter
    private val video: VideoEncoder
    private val audio: AudioPipe
    private val camera: CameraSession

    init {
        val opened = ArrayList<() -> Unit>()
        try {
            lateinit var v: VideoEncoder
            val rot = CameraSession.rotationFor(ctx, displayDegrees)
            writer = ClipWriter(session.dir, rot) { c ->
                synchronized(lock) { session.clips.add(Clip(c.file, c.startMs - startMs, c.endMs - startMs, c.bytes)); session.totalMs = now() - startMs; session.save() }
            }
            v = VideoEncoder(quality, writer); video = v; opened.add { v.stop() }
            val hd = HitDetector(AudioPipe.RATE) { h -> synchronized(lock) { hits.add(h); detector.onHit(h) } }
            audio = AudioPipe(writer) { pcm, n, t -> hd.process(pcm, n, t); tick() }
            opened.add { audio.stop() }
            camera = CameraSession(ctx, preview, video.surface, displayDegrees, ::onPose) { fail(it) }
            camera.open()
        } catch (e: Throwable) { opened.reversed().forEach { runCatching { it() } }; session.dir.deleteRecursively(); throw e }
    }

    private fun now() = System.nanoTime() / 1_000_000

    /** The far player is too small to analyse, so strokes count only while you are at the near end. */
    fun setNearSide(near: Boolean) { nearSide = near; push(force = true) }

    private fun onPose(p: Pose) = synchronized(lock) {
        if (p.length >= Pose.MIN_LENGTH) { lastSeen = p.tMs; if (nearSide) poses.add(p) }
        detector.onPose(p)
    }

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
    private var confirmed = 0L

    private fun push(force: Boolean = false) {
        val t = now()
        if (!force && t - lastPush < 250) return
        lastPush = t
        val s = synchronized(lock) {
            if (detector.live) writer.commit(confirmed * 1000)
            state = state.copy(live = detector.live, elapsedMs = t - startMs, playMs = session.playMs, bytes = session.bytes,
                clips = session.clips.size, playerSeen = t - lastSeen < 1500, nearSide = nearSide)
            state
        }
        onState(s)
    }

    private fun fail(msg: String) { synchronized(lock) { state = state.copy(error = msg) }; onState(state) }

    /** Stops, analyses and returns the finished session, or null if no play was found. */
    fun stop(): Session? {
        camera.close(); audio.stop()
        synchronized(lock) { detector.finish(now()) }
        video.stop()
        synchronized(lock) {
            session.totalMs = now() - startMs
            if (session.clips.isEmpty()) { session.dir.deleteRecursively(); return null }
            session.strokes = StrokeAnalyzer.analyse(poses, hits).map { it.copy(tMs = it.tMs - startMs) }.filter { session.clipFor(it.tMs) != null }
            session.save()
        }
        return session
    }
}
