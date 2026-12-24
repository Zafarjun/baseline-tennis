package com.baseline.coach

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import com.baseline.coach.core.*
import com.baseline.coach.ui.*
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        val root = File(filesDir, "sessions").apply { mkdirs() }
        // A recording cut off by a crash leaves a folder with no saved session.
        root.listFiles()?.filter { Session.load(it) == null }?.forEach { it.deleteRecursively() }
        setContent { BaselineTheme { App(root) } }
    }
}

private sealed interface Screen { data object Home : Screen; data class Record(val q: Quality, val kind: String) : Screen; data class Report(val s: Session, val fresh: Boolean) : Screen }

@Composable
private fun App(root: File) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var sessions by remember { mutableStateOf(Session.all(root)) }
    var notice by remember { mutableStateOf<String?>(null) }
    fun home() { sessions = Session.all(root); screen = Screen.Home }
    when (val s = screen) {
        Screen.Home -> HomeScreen(sessions, root, notice, onRecord = { q, k -> notice = null; screen = Screen.Record(q, k) }, onOpen = { screen = Screen.Report(it, false) })
        is Screen.Record -> RecordScreen(root, s.q, s.kind, onDone = { r ->
            if (r == null) { notice = "No play was detected, so nothing was saved."; home() } else screen = Screen.Report(r, true)
        }, onCancel = { notice = it; home() })
        is Screen.Report -> { BackHandler { home() }; ReportScreen(s.s, previous = sessions.firstOrNull { it.createdAt < s.s.createdAt && it.kind != s.s.kind && it.strokes.isNotEmpty() }, onBack = ::home, onDeleted = ::home) }
    }
}
