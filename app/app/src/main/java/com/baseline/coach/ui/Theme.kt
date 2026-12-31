package com.baseline.coach.ui

import android.graphics.Typeface
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import com.baseline.coach.core.Session
import java.text.SimpleDateFormat
import java.util.*

/** Ball yellow marks the one thing to do next, and the points you won. */
val Ball = Color(0xFFDDF04A)
val OnBall = Color(0xFF1B2406)

/** Scoreboard figures, from the phone's own condensed font. */
val Numerals = FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD))

private val light = lightColorScheme(primary = Color(0xFF1F5FA8), onPrimary = Color.White, primaryContainer = Color(0xFFD3E3F6), onPrimaryContainer = Color(0xFF0D2F57),
    secondary = Color(0xFF2F7D5B), secondaryContainer = Color(0xFFD3E3F6), onSecondaryContainer = Color(0xFF0D2F57), background = Color(0xFFF1F5F9), onBackground = Color(0xFF12233B),
    surface = Color(0xFFF1F5F9), onSurface = Color(0xFF12233B), surfaceVariant = Color(0xFFE0E8F1), onSurfaceVariant = Color(0xFF4E5E75), surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White, surfaceContainer = Color.White, surfaceContainerHigh = Color.White, outline = Color(0xFF8A99AE), outlineVariant = Color(0xFFC9D4E1), error = Color(0xFFA8321F))
private val dark = darkColorScheme(primary = Color(0xFF8ABAF0), onPrimary = Color(0xFF07203F), primaryContainer = Color(0xFF1F4A7D), onPrimaryContainer = Color(0xFFDCEAFB),
    secondary = Color(0xFF6FBF97), secondaryContainer = Color(0xFF1F4A7D), onSecondaryContainer = Color(0xFFDCEAFB), background = Color(0xFF0B1524), onBackground = Color(0xFFEAF1FA),
    surface = Color(0xFF0B1524), onSurface = Color(0xFFEAF1FA), surfaceVariant = Color(0xFF1C2C43), onSurfaceVariant = Color(0xFFA9B8CC), surfaceContainerLowest = Color(0xFF142136),
    surfaceContainerLow = Color(0xFF142136), surfaceContainer = Color(0xFF192942), surfaceContainerHigh = Color(0xFF192942), outline = Color(0xFF6C7E96), outlineVariant = Color(0xFF2C3E58), error = Color(0xFFFFB09E))

@Composable fun BaselineTheme(content: @Composable () -> Unit) = MaterialTheme(if (isSystemInDarkTheme()) dark else light, content = content)

fun clock(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
fun size(bytes: Long): String { val mb = bytes / 1_000_000.0; return if (mb >= 1000) "%.1f GB".format(mb / 1000) else if (mb >= 10) "%.0f MB".format(mb) else "%.1f MB".format(mb) }

/** "Today, 9:12 p.m." for recent sessions, otherwise the date. */
fun whenText(ms: Long): String {
    val days = fun(t: Long) = Calendar.getInstance().run { timeInMillis = t; get(Calendar.YEAR) * 366 + get(Calendar.DAY_OF_YEAR) }
    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(Date(ms))
    val day = when (days(System.currentTimeMillis()) - days(ms)) { 0 -> "Today"; 1 -> "Yesterday"; else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(ms)) }
    return "$day, $time"
}

/** The player's own name for a session, or its date. */
val Session.title get() = name.ifEmpty { whenText(createdAt) }
