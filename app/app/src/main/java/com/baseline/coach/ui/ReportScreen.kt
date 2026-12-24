package com.baseline.coach.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.baseline.coach.core.*
import java.io.File

@Composable
fun ReportScreen(s: Session, previous: Session?, onBack: () -> Unit, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val clips = remember(version) { s.clips.toList() }
    val report = remember(version) { Coach.report(s, previous) }
    val player = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { player.release() } }
    var title by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val list = rememberLazyListState()

    fun play(clipList: List<Clip>, atMs: Long, name: String, slow: Boolean) {
        player.setMediaItems(clipList.map { MediaItem.fromUri(Uri.fromFile(File(s.dir, it.file))) }, 0, atMs.coerceAtLeast(0))
        player.setPlaybackSpeed(if (slow) 0.5f else 1f); player.prepare(); player.play(); title = name
    }
    fun moment(t: Long) { s.clipFor(t)?.let { play(listOf(it), t - it.startMs - 1500, "Half speed, ${clock(t)}", true) } }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        TextButton(onBack, Modifier.padding(start = 8.dp)) { Text("Back") }
        title?.let { t ->
            AndroidView({ PlayerView(it).apply { this.player = player } }, Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black))
            Text(t, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(state = list, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("${s.kind} report", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                val full = s.quality.mbPerPlayMinute() * s.totalMs / 60_000 * 1e6
                Body("${clock(s.playMs)} of play kept from ${clock(s.totalMs)}. It uses ${size(s.bytes)}; recording everything would take about ${size(full.toLong())}.")
                Body("${s.strokes.size} strokes: " + StrokeType.entries.mapNotNull { t -> s.strokes.count { it.type == t }.takeIf { it > 0 }?.let { "$it ${t.label.lowercase()}${if (it == 1) "" else "s"}" } }.joinToString(", ").ifEmpty { "none measured at your end" })
            }
            item { Head("Work on") }
            if (report.findings.isEmpty()) item { Body(if (s.strokes.size < 12) "Too few strokes were seen at your end for reliable advice. Film a longer session from behind your baseline." else "Nothing stood out this time.") }
            items(report.findings) { f ->
                Card {
                    Text(f.title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Body(f.detail); Body("Drill: ${f.drill}")
                    val m = f.moments.filter { s.clipFor(it) != null }
                    if (m.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) { m.sorted().forEach { t -> TextButton({ moment(t) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(clock(t)) } } }
                }
            }
            if (report.strengths.isNotEmpty()) { item { Head("Keep doing") }; items(report.strengths) { Body(it) } }
            if (report.comparison.isNotEmpty()) item {
                Head("${s.kind} against your last ${previous!!.kind.lowercase()}")
                Card {
                    @Composable fun line(a: String, b: String, c: String, w: FontWeight) = Row { Text(a, Modifier.weight(2f), fontWeight = w, color = MaterialTheme.colorScheme.onSurface); Text(b, Modifier.weight(1f), fontWeight = w, color = MaterialTheme.colorScheme.onSurface); Text(c, Modifier.weight(1f), fontWeight = w, color = MaterialTheme.colorScheme.onSurface) }
                    line("", s.kind, previous.kind, FontWeight.SemiBold)
                    report.comparison.forEach { line(it.label, it.now, it.other, FontWeight.Normal) }
                }
            }
            item {
                Head("Highlights")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ play(report.highlights, 0, "Highlights", false) }, enabled = clips.isNotEmpty()) { Text("Play highlights") }
                    OutlinedButton({ play(clips, 0, "All points", false) }, enabled = clips.isNotEmpty()) { Text("Play all points") }
                }
            }
            item { Head("Points") }
            items(clips, key = { it.file }) { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ play(listOf(c), 0, "Point at ${clock(c.startMs)}", false) }, Modifier.weight(1f)) { Text("${clock(c.startMs)}, ${c.durationMs / 1000} s, ${size(c.bytes)}", Modifier.fillMaxWidth()) }
                    TextButton({ player.stop(); s.deleteClip(c); version++ }) { Text("Delete") }
                }
            }
            item {
                val rest = clips - report.highlights.toSet()
                if (rest.isNotEmpty()) OutlinedButton({ confirm = "Delete ${rest.size} points and free ${size(rest.sumOf { it.bytes })}? The report and highlights stay." to { player.stop(); rest.forEach { s.deleteClip(it) }; version++ } }, Modifier.fillMaxWidth()) { Text("Keep only highlights") }
                TextButton({ confirm = "Delete this session and its videos? This can't be undone." to { player.stop(); s.dir.deleteRecursively(); onDeleted() } }, Modifier.fillMaxWidth()) { Text("Delete session", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    confirm?.let { (msg, act) -> AlertDialog({ confirm = null }, { TextButton({ confirm = null; act() }) { Text("Delete") } }, dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } }, text = { Text(msg) }) }
}

@Composable private fun Head(t: String) = Text(t, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
@Composable private fun Body(t: String) = Text(t, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
@Composable private fun Card(c: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = c)
