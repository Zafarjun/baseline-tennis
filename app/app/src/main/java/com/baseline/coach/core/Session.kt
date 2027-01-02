package com.baseline.coach.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One saved point. [file] is a name inside the session folder. [handled] means the phone was being moved, so it is
 * setting up or packing away and not tennis. [apart] means it was cut from a longer video on purpose, and must not be joined again.
 * [judged] says which version of the ball tracker has watched it.
 */
data class Clip(val file: String, val startMs: Long, val endMs: Long, val bytes: Long, val hits: Int = 0, val handled: Boolean = false, val apart: Boolean = false, val judged: Int = 0) {
    val durationMs get() = endMs - startMs
}

/**
 * One recording. Times are milliseconds since the session began. Player A starts at the end nearest the camera. The score comes from
 * three places, each overruling the one before: what was [seen], the points the player marked ([results], [skips]), and scores entered by hand ([fixes]).
 */
class Session(val dir: File, val quality: Quality, val createdAt: Long, val kind: String, var totalMs: Long = 0,
              val clips: MutableList<Clip> = mutableListOf(), var strokes: List<Stroke> = emptyList(),
              val results: MutableList<PointResult> = mutableListOf(), var measured: Int = 0, var name: String = "", val doubles: Boolean = false) {
    var a = PLAYER_A; private set
    var b = PLAYER_B; private set
    /** Whether the app keeps the score itself. Off for practice, and if the player prefers to tap every point. */
    var auto = true
    var seen: List<Seen> = emptyList()
    var balls: List<Ball> = emptyList()
    val fixes = mutableListOf<Fix>()
    /** Clips that the player said hold no point. */
    val skips = mutableSetOf<Long>()
    /** How many milliseconds the sound runs behind the picture in the saved clips. New recordings have none; the first versions of the app did. */
    var late = 0L
    /** Where the camera was last found to stand, to find the court faster next time. */
    var court: DoubleArray? = null
    /** The focal length of the lens it was filmed with, in picture heights, or 0 if not known. */
    var lens = 0.0
    /** In doubles, what the player the report is about wore, once they have said which one they are. */
    var me: FloatArray? = null; private set
    @Volatile private var story: List<Ruling>? = null

    /** False until strokes have been measured by this version of the app, so older sessions are measured again. */
    val analysed get() = measured >= MEASURE
    val match get() = kind == MATCH
    val playMs get() = clips.sumOf { it.durationMs }
    val bytes get() = clips.sumOf { it.bytes }

    fun file(c: Clip) = File(dir, c.file)
    @Synchronized fun rename(n: String) { name = n.trim(); save() }
    @Synchronized fun players(first: String, second: String) { a = first.trim().ifEmpty { PLAYER_A }; b = second.trim().ifEmpty { PLAYER_B }; save() }

    @Synchronized fun pick(p: Person?) { me = p?.look; save() }

    /** True if every word is in the session's name, its players, its kind, or its date written out, such as "30 december". */
    fun matches(search: String): Boolean {
        val d = java.util.Date(createdAt)
        val dates = listOf("EEEE d MMMM yyyy", "EEE MMM d yyyy", "yyyy-MM-dd").map { java.text.SimpleDateFormat(it, java.util.Locale.getDefault()).format(d) }
        val text = (listOf(name, a, b, kind, if (doubles) "doubles" else "singles") + dates).joinToString(" ").lowercase()
        return search.lowercase().split(' ', ',').filter { it.isNotBlank() }.all { it in text }
    }

    @Synchronized fun save() {
        story = null
        val o = JSONObject().put("quality", quality.name).put("createdAt", createdAt).put("kind", kind).put("totalMs", totalMs).put("measured", measured).put("name", name)
            .put("doubles", doubles).put("a", a).put("b", b).put("auto", auto).put("late", late).put("lens", lens)
            .put("clips", JSONArray(clips.map { JSONObject().put("file", it.file).put("start", it.startMs).put("end", it.endMs).put("bytes", it.bytes).put("hits", it.hits).put("handled", it.handled).put("apart", it.apart).put("judged", it.judged) }))
            .put("strokes", JSONArray(strokes.map { it.toJson() }))
            .put("results", JSONArray(results.map { JSONObject().put("t", it.tMs).put("me", it.me) }))
            .put("skips", JSONArray(skips.toList())).put("seen", JSONArray(seen.map { it.toJson() })).put("balls", JSONArray(balls.map { it.toJson() }))
            .put("fixes", JSONArray(fixes.map { f -> JSONObject().put("t", f.tMs).put("sets", JSONArray(f.score.sets.flatMap { listOf(it.first, it.second) })).put("now", JSONArray(listOf(f.score.games.first, f.score.games.second, f.score.points.first, f.score.points.second))) }))
        court?.let { o.put("court", JSONArray(it.toList())) }; me?.let { l -> o.put("me", JSONArray(l.map { it.toDouble() })) }
        // Write then swap, keeping the old copy until the new one is in place: the phone can die at any moment.
        val tmp = File(dir, TMP); val f = File(dir, FILE)
        java.io.FileOutputStream(tmp).use { it.write(o.toString().toByteArray()); it.fd.sync() }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** Puts a corrected copy in place of every clip. The old files go only after the index points at the new ones. */
    @Synchronized fun retimed(files: Map<String, File>) {
        val old = clips.filter { it.file in files }; for (c in old) { val f = files[c.file]!!; clips[clips.indexOf(c)] = c.copy(file = f.name, bytes = f.length()) }
        late = 0; save(); old.forEach { file(it).delete() }
    }
    @Synchronized fun replace(old: Clip, new: Clip) { val i = clips.indexOfFirst { it.startMs == old.startMs }; if (i >= 0) { clips[i] = new; save() } }
    @Synchronized fun delete(c: Clip) { file(c).delete(); clips.removeAll { it.startMs == c.startMs }; seen = seen.filter { it.clip != c.startMs }; save() }
    /** Clips that belong together because the recording stopped briefly in the middle of a point. */
    fun splitPoints(): List<List<Clip>> = clips.sortedBy { it.startMs }.fold(mutableListOf<MutableList<Clip>>()) { l, c ->
        val p = l.lastOrNull()?.last()
        if (p != null && !p.handled && !c.handled && !c.apart && c.startMs - p.endMs < SPLIT_MS) l.last().add(c) else l.add(mutableListOf(c)); l
    }.filter { it.size > 1 }

    /** Puts one video in place of several. The old files go only after the index points at the new one. */
    @Synchronized fun merge(parts: List<Clip>, whole: File) {
        val at = clips.indexOfFirst { it.startMs == parts.first().startMs }; clips.removeAll { c -> parts.any { it.startMs == c.startMs } }
        clips.add(at, Clip(whole.name, parts.first().startMs, parts.last().endMs, whole.length(), parts.sumOf { it.hits }, apart = parts.first().apart))
        seen = seen.filter { s -> parts.none { it.startMs == s.clip } }; save()
        parts.forEach { file(it).delete() }
    }
    /** Puts several videos in place of one that held more than one point. */
    @Synchronized fun split(whole: Clip, parts: List<Clip>) {
        val at = clips.indexOfFirst { it.startMs == whole.startMs }; if (at < 0) return
        clips.removeAt(at); clips.addAll(at, parts)
        seen = seen.map { s -> if (s.clip != whole.startMs) s else s.copy(clip = (parts.lastOrNull { it.startMs <= s.tMs } ?: parts.first()).startMs) }; save()
        if (parts.none { it.file == whole.file }) file(whole).delete()
    }
    /** Stores what the ball tracker saw in a clip, in place of anything it saw there before. */
    @Synchronized fun judged(c: Clip, rallies: List<Seen>, shots: List<Ball>, hits: Int, where: DoubleArray?) {
        val now = clips.firstOrNull { it.startMs == c.startMs } ?: return
        seen = (seen.filter { it.clip != c.startMs } + rallies).sortedBy { it.tMs }
        balls = (balls.filter { it.tMs !in c.startMs..c.endMs } + shots).sortedBy { it.tMs }
        if (where != null) court = where
        replace(now, now.copy(hits = hits, judged = JUDGE))
    }
    fun clipFor(tMs: Long) = clips.firstOrNull { tMs in it.startMs..it.endMs }

    /** A point belongs to a clip from its first frame until the next clip starts, because the score is tapped afterwards. */
    private fun window(c: Clip) = c.startMs until (clips.map { it.startMs }.filter { it > c.startMs }.minOrNull() ?: Long.MAX_VALUE)
    /** Who the player said won this clip's point. */
    fun marked(c: Clip): Boolean? = window(c).let { w -> results.lastOrNull { it.tMs in w }?.me }
    @Synchronized fun setWinner(c: Clip, me: Boolean?, counts: Boolean = true) {
        val w = window(c); results.removeAll { it.tMs in w }; skips.remove(c.startMs)
        if (!counts) skips.add(c.startMs) else if (me != null) results.add(PointResult(c.endMs, me))
        results.sortBy { it.tMs }; save()
    }
    @Synchronized fun fix(f: Fix) { fixes.removeAll { it.tMs >= f.tMs }; fixes.add(f); save() }

    /** The story of the match so far, one entry for each serve and rally. May take a moment: not for the main thread. */
    fun rulings(): List<Ruling> = story ?: synchronized(this) { Scorer.rule(evidence(), fixes) }.also { story = it }

    private fun evidence(): List<Seen> {
        val l = clips.filter { !it.handled }.sortedBy { it.startMs }; val out = ArrayList<Seen>(); val first = l.firstOrNull()?.startMs ?: Long.MAX_VALUE
        fun marked(r: PointResult, c: Clip?, s: Seen?) = s?.copy(hand = r.me) ?: Seen(c?.startMs ?: -1, r.tMs, r.tMs, false, Side.NEAR, .5, 0.0, .5, null, r.me)
        results.filter { it.tMs < first }.forEach { out.add(marked(it, null, null)) }
        for (c in l) { if (c.startMs in skips) continue
            val w = window(c); val taps = results.filter { it.tMs in w }; val s = seen.filter { it.clip == c.startMs }
            // Marked points count exactly as marked, whatever was seen.
            if (taps.isEmpty()) out.addAll(s) else taps.forEachIndexed { i, r -> out.add(marked(r, c, if (i == taps.size - 1) s.lastOrNull { it.served } else null)) }
        }
        return out
    }
    val keepsScore get() = auto && match
    /** The ruling that decides a clip: its point if it has one, otherwise its last serve. */
    fun ruling(c: Clip): Ruling? = if (!keepsScore) null else rulings().filter { it.seen.clip == c.startMs }.let { l -> l.lastOrNull { it.a != null } ?: l.lastOrNull() }
    fun winner(c: Clip): Boolean? = marked(c) ?: ruling(c)?.a
    fun score(): Score = if (!keepsScore) Score.of(results, fixes) else rulings().let { l -> val f = fixes.maxByOrNull { it.tMs }; if (f != null && (l.isEmpty() || l.last().seen.tMs < f.tMs)) f.score else l.lastOrNull()?.after ?: Score() }
    fun scoreBefore(c: Clip): Score = if (!keepsScore) Score.of(results.filter { it.tMs < c.startMs }, fixes.filter { it.tMs < c.startMs }) else rulings().let { l -> l.firstOrNull { it.seen.clip == c.startMs }?.before ?: l.lastOrNull { it.seen.tMs < c.startMs }?.after ?: Score() }
    fun scoreAfter(c: Clip): Score = if (!keepsScore) Score.of(results.filter { it.tMs <= window(c).last }, fixes.filter { it.tMs <= window(c).last }) else rulings().lastOrNull { it.seen.clip == c.startMs }?.after ?: scoreBefore(c)
    fun board(): Board = Board(a, b, score(), if (keepsScore) rulings().lastOrNull()?.aServesNext else null)
    fun boardBefore(c: Clip): Board = Board(a, b, scoreBefore(c), if (!keepsScore) null else rulings().firstOrNull { it.seen.clip == c.startMs }?.aServed)
    /** Points the app is not sure about, least sure first: a quick look at these puts the whole score right. */
    fun unsure(): List<Clip> = if (!keepsScore) emptyList() else clips.filter { !it.handled && it.startMs !in skips && marked(it) == null }.mapNotNull { c -> ruling(c)?.takeIf { it.sure < SURE }?.let { c to it.sure } }.sortedBy { it.second }.map { it.first }

    companion object {
        const val FILE = "session.json"; const val MATCH = "Match"; const val PRACTICE = "Practice"; const val PLAYER_A = "Player A"; const val PLAYER_B = "Player B"
        /** Raise this when stroke measurement changes. */
        const val MEASURE = 4
        /** Raise this when ball tracking or judging changes. */
        const val JUDGE = 2
        const val SURE = .7
        /** When the app began to take the time of a sound from the microphone itself. */
        private const val CLOCK = 1798718400000L
        /** Two clips closer than this are one point that was cut in two: a new point cannot start so soon. */
        const val SPLIT_MS = 2500L
        private const val TMP = "session.tmp"

        fun load(dir: File): Session? = read(dir, FILE) ?: read(dir, TMP) ?: recover(dir)

        private fun <T> JSONArray?.list(f: (JSONObject) -> T): List<T> = if (this == null) emptyList() else (0 until length()).map { f(getJSONObject(it)) }
        private fun JSONArray.pairs(from: Int, to: Int) = (from until to step 2).map { getInt(it) to getInt(it + 1) }

        private fun read(dir: File, name: String): Session? = runCatching {
            val o = JSONObject(File(dir, name).readText())
            Session(dir, Quality.valueOf(o.getString("quality")), o.getLong("createdAt"), o.getString("kind"), o.getLong("totalMs"),
                o.getJSONArray("clips").list { Clip(it.getString("file"), it.getLong("start"), it.getLong("end"), it.getLong("bytes"), it.optInt("hits"), it.optBoolean("handled"), it.optBoolean("apart"), it.optInt("judged")) }
                    .filter { File(dir, it.file).exists() }.toMutableList(), o.getJSONArray("strokes").list { Stroke.fromJson(it) },
                o.optJSONArray("results").list { PointResult(it.getLong("t"), it.getBoolean("me")) }.toMutableList(),
                o.optInt("measured"), o.optString("name"), o.optBoolean("doubles")).apply {
                a = o.optString("a", PLAYER_A); b = o.optString("b", PLAYER_B); auto = o.optBoolean("auto", true); late = o.optLong("late", if (createdAt < CLOCK) 110 else 46)
                seen = o.optJSONArray("seen").list { Seen.fromJson(it) }; balls = o.optJSONArray("balls").list { Ball.fromJson(it) }
                o.optJSONArray("skips")?.let { s -> for (i in 0 until s.length()) skips.add(s.getLong(i)) }
                fixes.addAll(o.optJSONArray("fixes").list { f -> val s = f.getJSONArray("sets"); val n = f.getJSONArray("now").pairs(0, 4); Fix(f.getLong("t"), Score(s.pairs(0, s.length()), n[0], n[1])) })
                court = o.optJSONArray("court")?.let { c -> DoubleArray(c.length()) { c.getDouble(it) } }; lens = o.optDouble("lens", 0.0)
                me = o.optJSONArray("me")?.takeIf { it.length() == People.SIZE }?.let { l -> FloatArray(People.SIZE) { l.getDouble(it).toFloat() } }
            }
        }.getOrNull()

        /** Finished videos with no readable index are still the player's videos: list them rather than lose them. */
        private fun recover(dir: File): Session? {
            val f = dir.listFiles { x -> x.name.endsWith(".mp4") && x.length() > 0 }?.sortedBy { it.name }.orEmpty()
            if (f.isEmpty()) return null
            val at = dir.name.toLongOrNull() ?: f.first().lastModified()
            var t = 0L
            // The true times are gone: estimate each length from its size.
            val clips = f.map { x -> val ms = x.length() * 8 / 3500 + 1; Clip(x.name, t, t + ms, x.length()).also { t += ms + 1000 } }
            return Session(dir, Quality.NORMAL, at, MATCH, t, clips.toMutableList())
        }

        fun all(root: File) = root.listFiles()?.filter { it.isDirectory }?.mapNotNull { load(it) }?.filter { it.clips.isNotEmpty() }?.sortedByDescending { it.createdAt } ?: emptyList()
    }
}
