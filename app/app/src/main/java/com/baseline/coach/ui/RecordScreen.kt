package com.baseline.coach.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.KeyEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.baseline.coach.R
import com.baseline.coach.core.*
import com.baseline.coach.record.*
import kotlinx.coroutines.*
import java.io.File

/** Volume keys, or a Bluetooth camera remote, which sends the same keys. The record screen listens while it is open. */
object ScoreKeys { var listener: ((KeyEvent) -> Boolean)? = null }

/** Finishing a recording must complete even if the player swipes the app away. */
private val finishing = CoroutineScope(SupervisorJob() + Dispatchers.Default)

@Composable
fun RecordScreen(root: File, plan: Plan, onDone: (Session?, String?) -> Unit, onCancel: (String?) -> Unit) {
    val act = LocalContext.current as Activity
    val simulate = remember { act.intent.getBooleanExtra("simulateHits", false) && act.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 }
    val prefs = remember { Prefs(act) }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(RecorderState()) }
    var rec by remember { mutableStateOf<SessionRecorder?>(null) }
    var surface by remember { mutableStateOf<Surface?>(null) }
    var stopping by remember { mutableStateOf(false) }
    val widest = remember { CameraSession.widest(act) }
    var wide by remember { mutableStateOf(prefs.wide) }
    var touched by remember { mutableLongStateOf(System.nanoTime()) }
    var resting by remember { mutableStateOf(false) }
    val match = plan.kind == Session.MATCH; val auto = match && plan.auto
    var naming by remember { mutableStateOf(false) }; var fixing by remember { mutableStateOf(false) }

    fun finish(why: String? = null) {
        if (stopping) return
        stopping = true; val r = rec; rec = null
        val job = finishing.async { r?.stop() }
        scope.launch { val s = job.await(); if (s == null && why != null) onCancel(why) else onDone(s, why) }
    }
    BackHandler { finish() }
    DisposableEffect(Unit) {
        // Landscape fits the whole width of the court; portrait loses wide balls.
        act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    LaunchedEffect(state.stop) { state.stop?.let { finish(it) } }

    // One press: a point for player A. Two quick presses, or volume down: for player B. Hold: undo.
    if (match) DisposableEffect(Unit) {
        var waiting: Job? = null; var held = false
        ScoreKeys.listener = listener@{ e ->
            val r = rec
            if (r == null || e.keyCode != KeyEvent.KEYCODE_VOLUME_UP && e.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return@listener false
            if (e.action == KeyEvent.ACTION_DOWN) { if (e.repeatCount == 0) held = false else if (!held && e.eventTime - e.downTime > 700) { held = true; r.undo() } }
            else if (e.action == KeyEvent.ACTION_UP && !held) {
                if (e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) r.point(false)
                else if (waiting?.isActive == true) { waiting?.cancel(); r.point(false) }
                else waiting = scope.launch { delay(600); r.point(true) }
            }
            true
        }
        onDispose { ScoreKeys.listener = null }
    }

    // Start only once the screen has really turned, or clips would be saved in portrait.
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    LaunchedEffect(surface, landscape) {
        if (surface == null || !landscape || rec != null || stopping) return@LaunchedEffect
        delay(400)   // rotating can replace the surface; this effect restarts if it does
        val out = surface ?: return@LaunchedEffect
        @Suppress("DEPRECATION") val turn = act.windowManager.defaultDisplay.rotation
        val d = when (turn) { Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0 }
        act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        try { rec = SessionRecorder(act.applicationContext, root, plan, out, d, if (wide) widest else 1f, simulate) { s -> scope.launch { state = s } } }
        catch (e: Throwable) { stopping = true; onCancel(e.message ?: "Recording could not start") }
    }

    // The preview and a bright screen use about a third of the power, and nobody looks at them during play.
    LaunchedEffect(rec) { while (rec != null) { delay(1000); if (state.moving) touched = System.nanoTime(); resting = !stopping && !naming && !fixing && System.nanoTime() - touched > REST_AFTER_NS } }
    LaunchedEffect(resting, rec) {
        rec?.camera?.setPreview(!resting)
        act.window.attributes = act.window.attributes.apply { screenBrightness = if (resting) 0.25f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
    }
    DisposableEffect(Unit) { onDispose { act.window.attributes = act.window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } } }
    fun wake() { touched = System.nanoTime(); resting = false }

    Box(Modifier.fillMaxSize().background(Color.Black).clickable(remember { MutableInteractionSource() }, null) { wake() }) {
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

        val panel = Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xB80B1524))
        val setUp = state.clips == 0 && !state.live && state.board.score.isStart
        if (resting) Box(Modifier.fillMaxSize().background(Color.Black)) else if (setUp && !stopping) CourtGuide(Modifier.align(Alignment.Center).fillMaxHeight().aspectRatio(16f / 9f), prefs.mount.up)

        if (resting) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            if (match) ScoreBoard(state.board, Modifier.padding(bottom = 18.dp), scale = 2.7f)
            Text("${if (state.live) "Saving this point" else if (state.judging) "Working out the last point" else "Watching"}. ${state.clips} saved. Tap for the camera.", color = Color(0xFFA9B8CC))
        } else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Row(panel.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(if (state.live) Ball else Color(0xFF8ABAF0)))
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(if (stopping) "Saving your session" else if (state.moving) "Hold the phone still" else if (state.live) "Saving this point" else "Ready, waiting for play", color = Color.White, fontWeight = FontWeight.Bold)
                        Text("${state.clips} points, ${size(state.bytes)}", color = Color(0xFFC6D2E2), style = MaterialTheme.typography.bodySmall)
                        if (state.hot) Text("Phone is hot. Shade it if you can.", color = Color(0xFFFFB74D), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (widest < 1f && !stopping) Row(panel.padding(4.dp)) {
                    for (w in listOf(true, false)) Box(Modifier.size(48.dp).clip(CircleShape).background(if (w == wide) Color.White else Color.Transparent)
                        .selectable(w == wide, role = Role.RadioButton) { wide = w; prefs.wide = w; rec?.zoom(if (w) widest else 1f); wake() }, Alignment.Center) {
                        Text(if (w) "%.1fx".format(widest) else "1x", color = if (w == wide) Color(0xFF0B1524) else Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                Button({ finish() }, Modifier.height(56.dp), enabled = !stopping, shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0B1524))) { Text("Finish", fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.weight(1f))
            if (setUp && !stopping) Text((if (state.playerSeen) "You're in the picture. " else "") + "Fit both sidelines and your baseline in the picture, with some floor below the baseline.",
                panel.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp, vertical = 10.dp), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            if (match && !stopping) Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                Column {
                    ScoreBoard(state.board, Modifier.clickable(onClickLabel = "Change the names") { naming = true; wake() }, scale = 1.5f)
                    Text(if (auto) "Scoring by itself. Tap to change names." else "Tap to change names.", Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xB80B1524)).padding(horizontal = 8.dp, vertical = 2.dp), color = Color(0xFFC6D2E2), style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.weight(1f))
                // When the app keeps score these only correct it, so they stay small.
                for (a in listOf(true, false)) Button({ rec?.point(a); wake() }, Modifier.height(if (auto) 52.dp else 76.dp).widthIn(min = if (auto) 0.dp else 150.dp, max = 220.dp), shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (a) Ball else Color(0xFF1F4A7D), contentColor = if (a) OnBall else Color.White)) { Text("+ ${if (a) state.board.a else state.board.b}", fontSize = if (auto) 15.sp else 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                Row(panel.height(if (auto) 52.dp else 76.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ rec?.undo(); wake() }, enabled = state.marks > 0) { Icon(R.drawable.ic_undo, "Undo the last point you gave", tint = if (state.marks > 0) Color.White else Color(0x66FFFFFF)) }
                    IconButton({ fixing = true; wake() }) { Icon(R.drawable.ic_edit, "Correct the score", tint = Color.White) }
                }
            }
        }
    }
    rec?.let { r ->
        if (naming) PlayersDialog(r.session) { naming = false; wake(); r.rescore() }
        if (fixing) ScoreDialog(r.session, r.nowMs(), state.board.score) { fixing = false; wake(); r.rescore() }
    }
}

private const val REST_AFTER_NS = 20_000_000_000L
