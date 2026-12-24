package com.baseline.coach.record

/** One encoded audio or video sample held in memory. */
class Sample(val ptsUs: Long, val video: Boolean, val key: Boolean, val data: ByteArray)

/**
 * Encoded samples that have not been committed to storage. Samples older than [holdUs] are dropped,
 * so footage between points is discarded without ever being written to disk.
 */
class SampleRing(private val holdUs: Long) {
    private val q = ArrayDeque<Sample>()
    var bytes = 0L; private set
    private var newestUs = 0L

    fun add(s: Sample) { q.addLast(s); bytes += s.data.size; if (s.ptsUs > newestUs) newestUs = s.ptsUs }

    fun trim() { while (q.isNotEmpty() && q.first().ptsUs < newestUs - holdUs) drop() }

    /** Discards everything before the last video keyframe at or before [fromUs]; returns its time. */
    fun seekKeyframe(fromUs: Long): Long? {
        val k = q.lastOrNull { it.video && it.key && it.ptsUs <= fromUs } ?: q.firstOrNull { it.video && it.key } ?: return null
        // Audio and video are queued from different threads, so filter by time and not by position.
        val keep = q.filter { it.ptsUs >= k.ptsUs }
        q.clear(); bytes = 0; keep.forEach { q.addLast(it); bytes += it.data.size }
        return k.ptsUs
    }

    /** Removes and returns queued samples up to [untilUs], in arrival order per track. */
    fun takeUntil(untilUs: Long): List<Sample> {
        val out = ArrayList<Sample>()
        val it = q.iterator()
        while (it.hasNext()) { val s = it.next(); if (s.ptsUs <= untilUs) { out.add(s); it.remove(); bytes -= s.data.size } }
        return out
    }

    private fun drop() { bytes -= q.removeFirst().data.size }
}
