package com.baseline.coach.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Clip(val file: String, val startMs: Long, val endMs: Long, val bytes: Long) { val durationMs get() = endMs - startMs }

/** One recording. Times are milliseconds since the session began. */
class Session(val dir: File, val quality: Quality, val createdAt: Long, val kind: String, var totalMs: Long = 0,
              val clips: MutableList<Clip> = mutableListOf(), var strokes: List<Stroke> = emptyList()) {
    val playMs get() = clips.sumOf { it.durationMs }
    val bytes get() = clips.sumOf { it.bytes }

    fun save() {
        val o = JSONObject().put("quality", quality.name).put("createdAt", createdAt).put("kind", kind).put("totalMs", totalMs)
            .put("clips", JSONArray(clips.map { JSONObject().put("file", it.file).put("start", it.startMs).put("end", it.endMs).put("bytes", it.bytes) }))
            .put("strokes", JSONArray(strokes.map { it.toJson() }))
        // Write then rename, so a crash cannot leave a half-written session.
        val tmp = File(dir, "session.tmp"); tmp.writeText(o.toString()); File(dir, FILE).delete(); tmp.renameTo(File(dir, FILE))
    }

    fun deleteClip(c: Clip) { File(dir, c.file).delete(); clips.remove(c); save() }
    fun clipFor(tMs: Long) = clips.firstOrNull { tMs in it.startMs..it.endMs }

    companion object {
        const val FILE = "session.json"
        fun load(dir: File): Session? = runCatching {
            val o = JSONObject(File(dir, FILE).readText())
            val c = o.getJSONArray("clips"); val s = o.getJSONArray("strokes")
            Session(dir, Quality.valueOf(o.getString("quality")), o.getLong("createdAt"), o.getString("kind"), o.getLong("totalMs"),
                (0 until c.length()).map { i -> c.getJSONObject(i).let { Clip(it.getString("file"), it.getLong("start"), it.getLong("end"), it.getLong("bytes")) } }
                    .filter { File(dir, it.file).exists() }.toMutableList(),
                (0 until s.length()).map { Stroke.fromJson(s.getJSONObject(it)) })
        }.getOrNull()
        fun all(root: File) = root.listFiles()?.mapNotNull { load(it) }?.sortedByDescending { it.createdAt } ?: emptyList()
    }
}
