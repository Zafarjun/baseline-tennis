package com.baseline.coach.record

import android.media.*
import com.baseline.coach.core.*
import com.google.android.gms.tasks.Tasks
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/**
 * Watches the saved videos after play: one pass follows the ball and judges the points, another measures the near player's strokes.
 * Doing it here and not while filming means a flat battery or a crash cannot lose the report: it can always be made again from the clips.
 */
class ClipAnalyzer {
    private class Look(val poses: List<Pose>, val handled: Boolean, val worn: List<Pair<Long, FloatArray>>)
    /** Set by tests on a real phone, to keep what was measured. */
    var onPoses: ((Clip, List<Pose>) -> Unit)? = null
    var onSight: ((Clip, Sight) -> Unit)? = null
    var onWorn: ((Clip, List<Pair<Long, FloatArray>>) -> Unit)? = null

    /** Set to give up quietly, storing nothing more. */
    @Volatile var stopped = false

    fun analyse(s: Session, onProgress: (Float) -> Unit) {
        if (s.late > 0) runCatching { retime(s) }.onFailure { android.util.Log.w("Baseline", "The sound could not be moved", it) }
        rejoin(s); onProgress(0.01f)
        // A court found by an older version may be wrong, so it is no place to start from.
        if (s.clips.any { it.judged < Session.JUDGE }) s.court = null
        val clips = synchronized(s) { s.clips.toList() }; val done = java.util.concurrent.atomic.AtomicInteger()
        fun step() = onProgress(.02f + .96f * done.incrementAndGet() / (clips.size * 2))
        // The ball in one thread, the player in another: the phone has room for both.
        val looks = HashMap<Long, Look>()
        val body = Thread {
            runCatching { Watcher().use { d ->
                for (c in clips) { if (s.file(c).exists()) runCatching { look(s, c, d) }.onFailure { android.util.Log.w("Baseline", "The player could not be followed in ${c.file}", it) }.getOrNull()?.let { looks[c.startMs] = it; onPoses?.invoke(c, it.poses); onWorn?.invoke(c, it.worn) }; step() }
            } }
        }.apply { priority = Thread.MIN_PRIORITY + 1; start() }
        for (c in clips) { if (c.judged < Session.JUDGE) judge(s, c); step() }
        body.join()

        val courts = HashMap(seenCourts)
        synchronized(s) { for (c in s.clips.toList()) looks[c.startMs]?.let { l -> s.replace(c, c.copy(handled = l.handled)) } }
        ends(s, clips.mapNotNull { c -> looks[c.startMs]?.worn?.takeIf { it.size >= 6 }?.let { l -> c.startMs to l.map { it.second } } })
        synchronized(s) { s.seen = s.seen.map { e -> val p = looks[e.clip]?.poses; val k: Court? = courts[e.clip] ?: s.court?.let { Court.of(it, 16.0 / 9) }; if (p == null || k == null) e else e.with(p, k) } }
        val tennis = clips.filter { looks[it.startMs]?.handled == false }
        val strokes = StrokeAnalyzer.analyse(tennis.flatMap { looks[it.startMs]!!.poses }, tennis.flatMap { heard[it.startMs] ?: hits(s, it) }) { t -> tennis.lastOrNull { it.startMs <= t }?.let { courts[it.startMs] } }.filter { s.clipFor(it.tMs) != null }
            .map { h -> val w = looks[s.clipFor(h.tMs)!!.startMs]?.worn?.filter { abs(it.first - h.tMs) < 900 }?.map { it.second }; if (w == null || w.size < 4) h else h.copy(look = People.middle(w)) }
        for (c in tennis) split(s, c)
        synchronized(s) { s.strokes = strokes; s.measured = Session.MEASURE; s.save() }
        s.rulings(); onProgress(1f)
    }

    /** How long each step took for the last clip, in milliseconds. */
    var timing = ""; private set
    private val heard = HashMap<Long, List<Hit>>(); private val rallies = HashMap<Long, List<Exchange>>(); private val seenCourts = HashMap<Long, Court>()

    /** Follows the ball through one clip and stores who seems to have won. Quick enough to run between points. */
    fun judge(s: Session, c: Clip) {
        if (!s.file(c).exists()) return
        val h = runCatching { hits(s, c) }.getOrDefault(emptyList()); heard[c.startMs] = h
        val sight = runCatching { watch(s, c, h.map { it.copy(tMs = it.tMs - c.startMs) }) }.onFailure { android.util.Log.w("Baseline", "Could not follow the ball in ${c.file}", it) }.getOrNull()
        if (stopped) return
        val t = System.nanoTime(); val r = sight?.let { Rally(it) }; val l = r?.let { Umpire.judge(it, s.doubles) } ?: emptyList()
        timing += " read ${(System.nanoTime() - t) / 1000000}"; rallies[c.startMs] = l; sight?.court?.let { seenCourts[c.startMs] = it }; if (sight != null) onSight?.invoke(c, sight)
        // A shot that no rally needed was a ball being fetched or tried out.
        s.judged(c, if (s.match) Umpire.evidence(c, l) else emptyList(), l.flatMap { it.shots }.map { Ball.of(it, c.startMs) }, h.count { it.level >= 12f }, sight?.court?.params)
    }

    /** Cuts a clip that holds more than one point. The parts are copies, without loss, and the original goes only when all of them are safe. */
    private fun split(s: Session, old: Clip) {
        val l = rallies[old.startMs] ?: return; val c = synchronized(s) { s.clips.firstOrNull { it.startMs == old.startMs } } ?: return; val h = (heard[c.startMs] ?: emptyList()).map { it.copy(tMs = it.tMs - c.startMs) }
        val cuts = (if (s.match) Umpire.cuts(c.durationMs, l, h) else null) ?: return; val files = ArrayList<File>()
        runCatching {
            val parts = cuts.mapIndexed { i, r ->
                val f = File(s.dir, c.file.removeSuffix(".mp4") + "_${'a' + i}.mp4").also { files.add(it) }
                val (from, to) = Reel.cut(s.file(c), r.first, r.last, f); check(f.length() > 50_000 && to - from > 1500)
                Clip(f.name, c.startMs + from, c.startMs + to, f.length(), h.count { it.tMs in from..to && it.level >= 12f }, apart = true, judged = c.judged)
            }
            s.split(c, parts)
        }.onFailure { files.forEach { it.delete() } }
    }

    /** Works out from the clothes which player is nearest in each clip, if the two look different enough. */
    private fun ends(s: Session, l: List<Pair<Long, List<FloatArray>>>) {
        val p = (if (s.doubles) People.ends(l.map { it.second }) else Umpire.ends(l.map { People.middle(it.second).copyOf(6) })) ?: return; val near = l.mapIndexed { i, x -> x.first to p[i] }.toMap()
        synchronized(s) { s.seen = s.seen.map { x -> near[x.clip]?.let { x.copy(aNear = it) } ?: x }; s.save() }
    }

    /** Recordings made by the first versions have sound that runs behind the picture. Corrects all clips at once, or none if there is no room for the copies. */
    private fun retime(s: Session) {
        val l = synchronized(s) { s.clips.toList() }; if (s.dir.usableSpace < l.sumOf { it.bytes } + 300_000_000L) return
        val made = HashMap<String, File>()
        for (c in l) { val f = File(s.dir, c.file.removeSuffix(".mp4") + "_s.mp4"); made[c.file] = f; if (!runCatching { Reel.retime(s.file(c), s.late, f) }.getOrDefault(false)) { made.values.forEach { it.delete() }; return } }
        s.retimed(made)
    }

    /** Joins points that were cut in two. If a join fails, the parts stay as they are. */
    private fun rejoin(s: Session) = synchronized(s) { s.splitPoints() }.forEach { parts ->
        val whole = File(s.dir, parts.first().file.removeSuffix(".mp4") + "_whole.mp4")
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
                while (idle < 300 && !stopped) {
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
    private fun MediaFormat.yuv() = setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
    private fun MediaFormat.turn() = if (containsKey(MediaFormat.KEY_ROTATION)) getInteger(MediaFormat.KEY_ROTATION) else 0

    private fun hits(s: Session, c: Clip): List<Hit> {
        val out = ArrayList<Hit>(); var d: HitDetector? = null
        decode(s, c, "audio/", {}) { codec, o, info, f ->
            val det = d ?: HitDetector(f.getInteger(MediaFormat.KEY_SAMPLE_RATE)) { out.add(it.copy(tMs = it.tMs + c.startMs - s.late)) }.also { d = it }
            val b = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer(); val ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val pcm = ShortArray(b.remaining() / ch) { b.get(it * ch) }
            det.process(pcm, pcm.size, info.presentationTimeUs)
        }
        return out
    }

    /** Follows the ball through a clip. Returns null for upright video, where the court does not fit. */
    private fun watch(s: Session, c: Clip, hits: List<Hit>): Sight? {
        val t0 = System.nanoTime(); var turn = 0; val stills = ArrayList<ShortArray>(); var w = 0; var h = 0; var n = 0; var next = 0L; val every = c.durationMs * 1000 / STILLS; var first = -1L; var last = 0L
        decode(s, c, "video/", { f -> f.yuv(); turn = f.turn() }) { codec, o, info, _ ->
            if (first < 0) first = info.presentationTimeUs; last = info.presentationTimeUs; n++
            if (info.presentationTimeUs >= next && stills.size < STILLS) codec.getOutputImage(o)?.let { img -> next = info.presentationTimeUs + every; w = img.width; h = img.height; stills.add(ShortArray(w * h).also { img.mix(it) }); img.close() }
        }
        if (turn % 180 != 0 || n < 20 || stills.size < 3) return null
        val scene = Court.scene(stills); stills.clear()
        // A phone filming the other way up: everything is turned by half a turn.
        val over = turn == 180; val upright = if (over) scene.reversedArray() else scene
        val before = synchronized(s) { s.court }?.let { Court.of(it, w.toDouble() / h) }
        val t1 = System.nanoTime(); val court = Court.find(upright, w, h, before, if (s.lens > 0) listOf(s.lens) else LENSES); val t2 = System.nanoTime()
        val rate = (n - 1) * 1e6f / (last - first).coerceAtLeast(1); val skip = if (rate > 45 && h > 720) 2 else 1     // in HD, half of 60 pictures a second is plenty
        val fps = rate / skip; val b = BallTracker(w, h, fps); b.scene(scene); var i = 0
        decode(s, c, "video/", { f -> f.yuv() }) { codec, o, info, _ ->
            if (i++ % skip == 0) codec.getOutputImage(o)?.let { img -> val y = img.planes[0]; val u = img.planes[1]; b.add(info.presentationTimeUs / 1000, y.buffer, y.rowStride, u.buffer, u.rowStride, u.pixelStride); img.close() }
        }
        val t3 = System.nanoTime(); val a = w.toFloat() / h; var f = b.finish(); var bodies: List<Body> = b.bodies.toList()
        if (over) { f = f.map { q -> Flight(q.t, FloatArray(q.size) { a - q.x[it] }, FloatArray(q.size) { 1 - q.y[it] }) }; bodies = bodies.map { Body(it.tMs, a - it.x2, 1 - it.y2, a - it.x1, 1 - it.y1, it.mass) } }
        timing = "still ${(t1 - t0) / 1000000} court ${(t2 - t1) / 1000000} ball ${(t3 - t2) / 1000000} link ${(System.nanoTime() - t3) / 1000000}"
        return Sight(court ?: before, fps, f, bodies, hits, 1.0 / h, c.durationMs)
    }
    private fun Image.mix(out: ShortArray) { val y = planes[0]; val u = planes[1]; BallTracker.mix(y.buffer, y.rowStride, u.buffer, u.rowStride, u.pixelStride, width, height, out) }

    private fun look(s: Session, c: Clip, d: Watcher): Look {
        val poses = ArrayList<Pose>(); var n = 0; var next = 0L; var turn = 0; var moving = 0
        val grids = ArrayDeque<IntArray>(); val worn = ArrayList<Pair<Long, FloatArray>>()
        decode(s, c, "video/", { f -> f.yuv(); turn = f.turn() }) { codec, o, info, _ ->
            if (info.presentationTimeUs >= next) codec.getOutputImage(o)?.let { img ->   // 15 pictures a second is enough to see a swing
                n++; next = info.presentationTimeUs + 60_000
                val g = grid(img); grids.addLast(g)
                if (grids.size > 6) { val old = grids.removeFirst(); if (g.indices.map { abs(g[it] - old[it]) }.sorted()[g.size / 2] > MOVED) moving++ }
                val j = d.look(img, turn)
                d.take(j, runCatching { Tasks.await(j.task) }.getOrNull(), c.startMs + info.presentationTimeUs / 1000)?.let { poses.add(it); if (turn % 180 == 0 && it.length > .09f) worn.add(it.tMs to wearing(img, it, turn == 180)) }
                img.close()
            }
        }
        return Look(poses, moving > n * .15f, worn)
    }

    /** The colours the player wears, and where they stand in the picture. See [People]. */
    private fun wearing(img: Image, p: Pose, over: Boolean): FloatArray {
        val out = FloatArray(People.SIZE); val chest = p.shoulders; val hips = p.hips; val knees = p.mid(13, 14); val ears = p.mid(3, 4)
        fun read(x: Float, y: Float, at: Int, part: Float = 1f) {
            val px = ((if (over) p.aspect - x else x) * img.height).toInt().coerceIn(2, img.width - 3); val py = ((if (over) 1 - y else y) * img.height).toInt().coerceIn(2, img.height - 3)
            for (k in 0..2) { val q = img.planes[k]; val z = if (k == 0) 1 else 2; var sum = 0; for (dy in -2..2 step 2) for (dx in -2..2 step 2) sum += q.buffer.get((py + dy) / z * q.rowStride + (px + dx) / z * q.pixelStride).toInt() and 255; out[at + k] += sum / 9f * part }
        }
        read(chest.x * .5f + hips.x * .5f, chest.y * .5f + hips.y * .5f, 0); read(hips.x * .65f + knees.x * .35f, hips.y * .65f + knees.y * .35f, 3)
        // The head a little above the ears: hair, a cap, or neither. Each lower leg apart, because between them is the court.
        read(ears.x + (ears.x - chest.x) * .3f, ears.y + (ears.y - chest.y) * .3f, 6)
        for (i in 0..1) { val k = p.k[13 + i]; val a = p.k[15 + i]; read(k.x * .5f + a.x * .5f, k.y * .5f + a.y * .5f, 9, .5f) }
        out[12] = chest.y; out[13] = p.length
        return out
    }

    /** Brightness at 18 x 10 points. If most of them change together, the phone itself moved. */
    private fun grid(img: Image): IntArray {
        val p = img.planes[0]; val b = p.buffer
        return IntArray(180) { i -> val x = (i % 18 * 2 + 1) * img.width / 36; val y = (i / 18 * 2 + 1) * img.height / 20; b.get(y * p.rowStride + x * p.pixelStride).toInt() and 255 }
    }

    private companion object { const val MOVED = 6; const val STILLS = 11; 
        /** The normal and the wide lens of most phones, for recordings that do not say which was used. */
        val LENSES = listOf(1.18, .70) }
}
