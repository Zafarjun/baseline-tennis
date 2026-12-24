package com.baseline.coach.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.baseline.coach.core.*
import com.baseline.coach.record.*
import kotlinx.coroutines.*
import java.io.File

@Composable
fun RecordScreen(root: File, quality: Quality, kind: String, onDone: (Session?) -> Unit, onCancel: (String?) -> Unit) {
    val act = LocalContext.current as Activity
    val simulate = remember { act.intent.getBooleanExtra("simulateHits", false) && act.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(RecorderState()) }
    var rec by remember { mutableStateOf<SessionRecorder?>(null) }
    var surface by remember { mutableStateOf<Surface?>(null) }
    var stopping by remember { mutableStateOf(false) }
    val finish = { if (!stopping) { stopping = true; val r = rec; rec = null; scope.launch { onDone(withContext(Dispatchers.Default) { r?.stop() }) } } }
    BackHandler { finish() }
    DisposableEffect(Unit) {
        // Landscape fits the whole width of the court; portrait loses wide balls.
        act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    LaunchedEffect(state.error) { state.error?.let { e -> val r = rec; rec = null; stopping = true; val s = withContext(Dispatchers.Default) { r?.stop() }; if (s != null) onDone(s) else onCancel(e) } }

    // Start only once the screen has really turned, or clips would be saved in portrait.
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    LaunchedEffect(surface, landscape) {
        if (surface == null || !landscape || rec != null || stopping) return@LaunchedEffect
        delay(400)   // rotating can replace the surface; this effect restarts if it does
        val out = surface ?: return@LaunchedEffect
        @Suppress("DEPRECATION") val turn = act.windowManager.defaultDisplay.rotation
        val d = when (turn) { Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0 }
        act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        try { rec = SessionRecorder(act.applicationContext, root, quality, kind, out, d, simulate) { s -> scope.launch { state = s } } }
        catch (e: Throwable) { stopping = true; onCancel(e.message ?: "Recording could not start") }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ c ->
            SurfaceView(c).apply {
                holder.setFixedSize(1280, 720)
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) {}
                    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) { if (w == 1280) surface = h.surface }
                    // Leaving the app ends the session: Android stops camera access in the background.
                    override fun surfaceDestroyed(h: SurfaceHolder) { surface = null; if (rec != null) finish() }
                })
            }
        }, Modifier.align(Alignment.Center).fillMaxHeight().aspectRatio(16f / 9f))

        val chip = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xB3000000)).padding(horizontal = 14.dp, vertical = 8.dp)
        Column(Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(16.dp).then(chip)) {
            Text(if (stopping) "Analysing" else if (state.live) "Saving this point" else "Watching, not saving", color = if (state.live) Color(0xFFD7F04B) else Color.White, fontWeight = FontWeight.Bold)
            Text("${clock(state.playMs)} saved of ${clock(state.elapsedMs)}, ${size(state.bytes)}", color = Color.White, style = MaterialTheme.typography.bodySmall)
        }
        if (!state.playerSeen && !stopping && !state.live) Text("Stand on the baseline to check you're in the picture", Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 80.dp).then(chip), color = Color.White)
        Row(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton({ rec?.setNearSide(!state.nearSide) }, enabled = !stopping) { Text(if (state.nearSide) "I'm at this end" else "I'm at the far end") }
            Button({ finish() }, enabled = !stopping) { Text("Finish") }
        }
    }
}
