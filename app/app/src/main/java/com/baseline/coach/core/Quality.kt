package com.baseline.coach.core

/**
 * Recording presets. Bitrates are video only; audio adds [AUDIO_BPS]. At 60 frames a second each picture differs less
 * from the one before, so twice the frames need only [SMOOTH] times the data.
 */
enum class Quality(val label: String, val blurb: String, val width: Int, val height: Int, private val bps30: Int, val smoothByDefault: Boolean) {
    SAVER("Space saver", "Smallest files", 1280, 720, 1_200_000, false),
    NORMAL("Normal", "Good for coaching", 1280, 720, 3_500_000, true),
    HD("HD", "Best for sharing", 1920, 1080, 9_000_000, true);

    /** Each quality remembers its own choice of 60 frames a second. */
    val smoothKey get() = "smooth_$name"

    fun videoBps(fps: Int) = if (fps > 30) (bps30 * SMOOTH).toInt() else bps30

    /** Storage used per minute of ball-in-play, in MB. */
    fun mbPerPlayMinute(fps: Int): Double = (videoBps(fps) + AUDIO_BPS) / 8.0 * 60 / 1_000_000

    /** Estimated size of a session, given the share of it with the ball in play. */
    fun estimateMb(sessionMinutes: Double, playShare: Double, fps: Int): Double = mbPerPlayMinute(fps) * sessionMinutes * playShare

    companion object { const val AUDIO_BPS = 64_000; const val SMOOTH = 1.25 }
}
