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
import com.baseline.coach.record.Plan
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

/** Work that outlives a screen: watching the ball and measuring strokes. One job at a time. */
@OptIn(ExperimentalCoroutinesApi::class)
private object Background {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    val progress = mutableStateMapOf<Long, Float>()
}

private sealed interface Screen { data object Home : Screen; data object Matches : Screen; data object Setup : Screen; data class Settings(val from: Screen) : Screen
    data class Record(val plan: Plan) : Screen; data class Report(val s: Session, val from: Screen) : Screen }

@Composable
private fun App(root: File) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var sessions by remember { mutableStateOf(Session.all(root)) }
    var notice by remember { mutableStateOf<String?>(null) }
    fun go(to: Screen) { if (to == Screen.Home || to == Screen.Matches) sessions = Session.all(root); screen = to }
    fun open(s: Session, why: String?, from: Screen) {
        notice = why; screen = Screen.Report(s, from)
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
        Screen.Home -> HomeScreen(sessions, notice, onRecord = { notice = null; go(Screen.Setup) }, onMatches = { notice = null; go(Screen.Matches) }, onSettings = { notice = null; go(Screen.Settings(Screen.Home)) })
        Screen.Matches -> { BackHandler { go(Screen.Home) }; MatchesScreen(sessions, onOpen = { open(it, null, Screen.Matches) }, onRecord = { go(Screen.Setup) }, onBack = { go(Screen.Home) }) }
        is Screen.Settings -> { BackHandler { go(s.from) }; SettingsScreen(root, sessions) { go(s.from) } }
        Screen.Setup -> NewRecordingScreen(onStart = { go(Screen.Record(it)) }, onSettings = { go(Screen.Settings(Screen.Setup)) }, onBack = { go(Screen.Home) })
        is Screen.Record -> RecordScreen(root, s.plan, onDone = { r, why ->
            if (r == null) { notice = "No play was detected, so nothing was saved."; go(Screen.Home) } else open(r, why, Screen.Home)
        }, onCancel = { notice = it; go(Screen.Home) })
        is Screen.Report -> { fun back() { notice = null; go(s.from) }; BackHandler { back() }
            ReportScreen(s.s, previous = sessions.firstOrNull { it.createdAt < s.s.createdAt && it.kind != s.s.kind && it.strokes.isNotEmpty() }, notice = notice, progress = Background.progress[s.s.createdAt], onBack = ::back) }
    }
}
private val scopeMain = CoroutineScope(SupervisorJob() + Dispatchers.Main)
