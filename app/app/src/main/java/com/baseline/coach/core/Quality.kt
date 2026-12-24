package com.baseline.coach.core

/** Recording presets. Bitrates are video only; audio adds [AUDIO_BPS]. */
enum class Quality(val label: String, val blurb: String, val width: Int, val height: Int, val videoBps: Int) {
    SAVER("Space saver", "540p, smallest files", 960, 540, 1_200_000),
    NORMAL("Normal", "720p, good for coaching", 1280, 720, 3_500_000),
    HD("HD", "1080p, best for sharing", 1920, 1080, 9_000_000);

    val fps get() = 30

    /** Storage used per minute of ball-in-play, in MB. */
    fun mbPerPlayMinute(): Double = (videoBps + AUDIO_BPS) / 8.0 * 60 / 1_000_000

    /** Estimated size of a session, given the share of it with the ball in play. */
    fun estimateMb(sessionMinutes: Double, playShare: Double): Double =
        mbPerPlayMinute() * sessionMinutes * playShare

    companion object { const val AUDIO_BPS = 64_000 }
}
