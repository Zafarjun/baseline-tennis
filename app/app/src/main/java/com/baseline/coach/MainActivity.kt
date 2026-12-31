package com.baseline.coach

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import com.baseline.coach.core.*
import com.baseline.coach.record.ClipAnalyzer
import com.baseline.coach.ui.*
import kotlinx.coroutines.*
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        val root = File(filesDir, "sessions").apply { mkdirs() }
        // Tidy up folders with nothing in them. A folder holding any video is kept, even if its index is damaged.
        root.listFiles()?.filter { d -> Session.load(d)?.clips.isNullOrEmpty() && d.listFiles()?.none { it.name.endsWith(".mp4") } != false }?.forEach { it.deleteRecursively() }
        setContent { BaselineTheme { App(root) } }
    }

    override fun dispatchKeyEvent(e: KeyEvent) = ScoreKeys.listener?.invoke(e) == true || super.dispatchKeyEvent(e)
}

/** Work that outlives a screen: measuring strokes. One job at a time. */
@OptIn(ExperimentalCoroutinesApi::class)
private object Background {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    val progress = mutableStateMapOf<Long, Float>()
}

private sealed interface Screen { data object Home : Screen; data class Record(val q: Quality, val kind: String) : Screen; data class Report(val s: Session) : Screen }

@Composable
private fun App(root: File) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var sessions by remember { mutableStateOf(Session.all(root)) }
    var notice by remember { mutableStateOf<String?>(null) }
    fun home() { sessions = Session.all(root); screen = Screen.Home }
    fun open(s: Session, why: String?) {
        notice = why; screen = Screen.Report(s)
        if (s.createdAt in Background.progress || s.analysed) return
        Background.progress[s.createdAt] = 0f
        Background.scope.launch {
            try {
                ClipAnalyzer().analyse(s) { p -> scopeMain.launch { if (s.createdAt in Background.progress) Background.progress[s.createdAt] = p } }
            } catch (e: Exception) { android.util.Log.e("Baseline", "Could not finish the report", e) }
            finally { scopeMain.launch { Background.progress.remove(s.createdAt) } }
        }
    }
    when (val s = screen) {
        Screen.Home -> HomeScreen(sessions, root, notice, onRecord = { q, k -> notice = null; screen = Screen.Record(q, k) }, onOpen = { open(it, null) })
        is Screen.Record -> RecordScreen(root, s.q, s.kind, onDone = { r, why ->
            if (r == null) { notice = "No play was detected, so nothing was saved."; home() } else open(r, why)
        }, onCancel = { notice = it; home() })
        is Screen.Report -> { BackHandler { notice = null; home() }; ReportScreen(s.s, previous = sessions.firstOrNull { it.createdAt < s.s.createdAt && it.kind != s.s.kind && it.strokes.isNotEmpty() },
            notice = notice, progress = Background.progress[s.s.createdAt], onBack = { notice = null; home() }) }
    }
}
private val scopeMain = CoroutineScope(SupervisorJob() + Dispatchers.Main)
