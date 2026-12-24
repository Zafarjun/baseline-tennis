package com.baseline.coach.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val light = lightColorScheme(primary = Color(0xFF23406E), onPrimary = Color.White, secondary = Color(0xFF3F6B2E), background = Color(0xFFF6F7F4),
    surface = Color(0xFFF6F7F4), surfaceVariant = Color(0xFFE6E9E2), onSurfaceVariant = Color(0xFF454B42), primaryContainer = Color(0xFFD9E3F5), onPrimaryContainer = Color(0xFF122647), secondaryContainer = Color(0xFFDDE8D3), onSecondaryContainer = Color(0xFF1B2E12))
private val dark = darkColorScheme(primary = Color(0xFFA9C4F2), onPrimary = Color(0xFF10264A), secondary = Color(0xFFA8D08D), background = Color(0xFF11140F),
    surface = Color(0xFF11140F), surfaceVariant = Color(0xFF262B24), onSurfaceVariant = Color(0xFFC3C9BD), primaryContainer = Color(0xFF29436F), onPrimaryContainer = Color(0xFFDCE6FA), secondaryContainer = Color(0xFF34482A), onSecondaryContainer = Color(0xFFD5E8C8))

@Composable fun BaselineTheme(content: @Composable () -> Unit) = MaterialTheme(if (isSystemInDarkTheme()) dark else light, content = content)

fun clock(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
fun size(bytes: Long): String { val mb = bytes / 1_000_000.0; return if (mb >= 1000) "%.1f GB".format(mb / 1000) else if (mb >= 10) "%.0f MB".format(mb) else "%.1f MB".format(mb) }
