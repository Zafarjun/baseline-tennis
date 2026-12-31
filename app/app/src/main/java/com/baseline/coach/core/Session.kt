package com.baseline.coach.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One saved point. [file] is a name inside the session folder. [handled] means the phone was being moved, so it is
 * setting up or packing away and not tennis.
 */
data class Clip(val file: String, val startMs: Long, val endMs: Long, val bytes: Long, val hits: Int = 0, val handled: Boolean = false) {
    val durationMs get() = endMs - startMs
}

/** One recording. Times are milliseconds since the session began. */
class Session(val dir: File, val quality: Quality, val createdAt: Long, val kind: String, var totalMs: Long = 0,
              val clips: MutableList<Clip> = mutableListOf(), var strokes: List<Stroke> = emptyList(),
              val results: MutableList<PointResult> = mutableListOf(), var measured: Int = 0, var name: String = "") {
    /** False until strokes have been measured by this version of the app, so older sessions are measured again. */
    val analysed get() = measured >= MEASURE
    val playMs get() = clips.sumOf { it.durationMs }
    val bytes get() = clips.sumOf { it.bytes }

    fun file(c: Clip) = File(dir, c.file)
    @Synchronized fun rename(n: String) { name = n.trim(); save() }

    /** True if every word is in the session's name, its kind, or its date written out, such as "30 december". */
    fun matches(search: String): Boolean {
        val d = java.util.Date(createdAt)
        val text = listOf(name, kind, "EEEE d MMMM yyyy", "EEE MMM d yyyy", "yyyy-MM-dd").mapIndexed { i, t -> if (i < 2) t else java.text.SimpleDateFormat(t, java.util.Locale.getDefault()).format(d) }.joinToString(" ").lowercase()
        return search.lowercase().split(' ', ',').filter { it.isNotBlank() }.all { it in text }
    }

    @Synchronized fun save() {
        val o = JSONObject().put("quality", quality.name).put("createdAt", createdAt).put("kind", kind).put("totalMs", totalMs).put("measured", measured).put("name", name)
            .put("clips", JSONArray(clips.map { JSONObject().put("file", it.file).put("start", it.startMs).put("end", it.endMs).put("bytes", it.bytes).put("hits", it.hits).put("handled", it.handled) }))
            .put("strokes", JSONArray(strokes.map { it.toJson() }))
            .put("results", JSONArray(results.map { JSONObject().put("t", it.tMs).put("me", it.me) }))
        // Write then swap, keeping the old copy until the new one is in place: the phone can die at any moment.
        val tmp = File(dir, TMP); val f = File(dir, FILE)
        java.io.FileOutputStream(tmp).use { it.write(o.toString().toByteArray()); it.fd.sync() }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    @Synchronized fun replace(old: Clip, new: Clip) { val i = clips.indexOfFirst { it.startMs == old.startMs }; if (i >= 0) { clips[i] = new; save() } }
    @Synchronized fun delete(c: Clip) { file(c).delete(); clips.removeAll { it.startMs == c.startMs }; save() }
    /** Clips that belong together because the recording stopped briefly in the middle of a point. */
    fun splitPoints(): List<List<Clip>> = clips.sortedBy { it.startMs }.fold(mutableListOf<MutableList<Clip>>()) { l, c ->
        val p = l.lastOrNull()?.last()
        if (p != null && !p.handled && !c.handled && c.startMs - p.endMs < SPLIT_MS) l.last().add(c) else l.add(mutableListOf(c)); l
    }.filter { it.size > 1 }

    /** Puts one video in place of several. The old files go only after the index points at the new one. */
    @Synchronized fun merge(parts: List<Clip>, whole: File) {
        val at = clips.indexOfFirst { it.startMs == parts.first().startMs }; clips.removeAll { c -> parts.any { it.startMs == c.startMs } }
        clips.add(at, Clip(whole.name, parts.first().startMs, parts.last().endMs, whole.length(), parts.sumOf { it.hits })); save()
        parts.forEach { file(it).delete() }
    }
    fun clipFor(tMs: Long) = clips.firstOrNull { tMs in it.startMs..it.endMs }

    /** A point belongs to a clip from its first frame until the next clip starts, because the score is tapped afterwards. */
    private fun window(c: Clip) = c.startMs until (clips.map { it.startMs }.filter { it > c.startMs }.minOrNull() ?: Long.MAX_VALUE)
    fun winner(c: Clip): Boolean? = window(c).let { w -> results.lastOrNull { it.tMs in w }?.me }
    @Synchronized fun setWinner(c: Clip, me: Boolean?) {
        val w = window(c); results.removeAll { it.tMs in w }
        if (me != null) results.add(PointResult(c.endMs, me))
        results.sortBy { it.tMs }; save()
    }
    fun scoreBefore(c: Clip) = Score.of(results.filter { it.tMs < c.startMs })

    companion object {
        const val FILE = "session.json"
        /** Raise this when stroke measurement changes. */
        const val MEASURE = 2
        /** Two clips closer than this are one point that was cut in two: a new point cannot start so soon. */
        const val SPLIT_MS = 2500L
        private const val TMP = "session.tmp"

        fun load(dir: File): Session? = read(dir, FILE) ?: read(dir, TMP) ?: recover(dir)

        private fun read(dir: File, name: String): Session? = runCatching {
            val o = JSONObject(File(dir, name).readText())
            val c = o.getJSONArray("clips"); val s = o.getJSONArray("strokes"); val r = o.optJSONArray("results") ?: JSONArray()
            val strokes = (0 until s.length()).map { Stroke.fromJson(s.getJSONObject(it)) }
            Session(dir, Quality.valueOf(o.getString("quality")), o.getLong("createdAt"), o.getString("kind"), o.getLong("totalMs"),
                (0 until c.length()).map { i -> c.getJSONObject(i).let { Clip(it.getString("file"), it.getLong("start"), it.getLong("end"), it.getLong("bytes"), it.optInt("hits"), it.optBoolean("handled")) } }
                    .filter { File(dir, it.file).exists() }.toMutableList(), strokes,
                (0 until r.length()).map { i -> r.getJSONObject(i).let { PointResult(it.getLong("t"), it.getBoolean("me")) } }.toMutableList(),
                o.optInt("measured"), o.optString("name"))
        }.getOrNull()

        /** Finished videos with no readable index are still the player's videos: list them rather than lose them. */
        private fun recover(dir: File): Session? {
            val f = dir.listFiles { x -> x.name.endsWith(".mp4") && x.length() > 0 }?.sortedBy { it.name }.orEmpty()
            if (f.isEmpty()) return null
            val at = dir.name.toLongOrNull() ?: f.first().lastModified()
            var t = 0L
            // The true times are gone: estimate each length from its size.
            val clips = f.map { x -> val ms = x.length() * 8 / 3500 + 1; Clip(x.name, t, t + ms, x.length()).also { t += ms + 1000 } }
            return Session(dir, Quality.NORMAL, at, "Match", t, clips.toMutableList())
        }

        fun all(root: File) = root.listFiles()?.filter { it.isDirectory }?.mapNotNull { load(it) }?.filter { it.clips.isNotEmpty() }?.sortedByDescending { it.createdAt } ?: emptyList()
    }
}
