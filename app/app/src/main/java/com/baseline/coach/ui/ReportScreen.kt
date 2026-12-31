package com.baseline.coach.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.baseline.coach.R
import com.baseline.coach.core.*
import com.baseline.coach.record.Gallery
import com.baseline.coach.record.Reel
import kotlinx.coroutines.*
import java.io.File

@Composable
fun ReportScreen(s: Session, previous: Session?, notice: String?, progress: Float?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val busy = progress != null
    val all = remember(version, busy, (progress ?: 1f) > 0f) { synchronized(s) { s.clips.toList() } }
    val clips = all.filter { !it.handled }
    val report = remember(version, busy) { Coach.report(s, previous) }
    val highlights = report.highlights.filter { h -> clips.any { it.startMs == h.startMs } }
    val match = s.kind == "Match"
    val player = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { player.release(); File(ctx.cacheDir, "share/reel.mp4").delete() } }
    var title by remember { mutableStateOf<String?>(null) }
    var score by remember { mutableStateOf<String?>(null) }
    var joining by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    var renaming by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<Clip?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    /** What is playing: each point's start time in the current video, and the score before it. */
    var marks by remember { mutableStateOf<List<Pair<Long, String>>>(emptyList()) }
    fun before(c: Clip) = if (match && s.results.isNotEmpty()) s.scoreBefore(c).toString() else ""

    LaunchedEffect(marks) { while (marks.isNotEmpty()) { val t = player.currentPosition; score = marks.lastOrNull { it.first <= t }?.second?.ifEmpty { null }; delay(300) } }
    fun start(u: Uri, atMs: Long, name: String, slow: Boolean, m: List<Pair<Long, String>>) {
        player.setMediaItem(MediaItem.fromUri(u), atMs.coerceAtLeast(0)); player.setPlaybackSpeed(if (slow) 0.5f else 1f); player.prepare(); player.play(); title = name; marks = m; playing = null
    }
    fun play(c: Clip, atMs: Long, name: String, slow: Boolean) { start(Uri.fromFile(s.file(c)), atMs, name, slow, listOf(0L to before(c))); playing = c }
    fun moment(t: Long) { s.clipFor(t)?.let { play(it, t - it.startMs - 1500, "Half speed, ${clock(t)}", true) } }
    /** Joins points into one file, which plays without a pause between them. */
    fun joined(list: List<Clip>, name: String, then: suspend (File, List<Long>) -> Unit) {
        if (joining || list.isEmpty()) return
        joining = true
        scope.launch {
            val f = File(ctx.cacheDir, "share/$name.mp4")
            runCatching { withContext(Dispatchers.IO) { f.parentFile!!.mkdirs(); f.delete(); Reel.join(list.map { s.file(it) }, f) } }
                .onSuccess { then(f, it) }.onFailure { snack.showSnackbar("The points could not be joined: ${it.message}") }
            joining = false
        }
    }
    fun playJoined(list: List<Clip>, name: String) = joined(list, "reel") { f, at -> start(Uri.fromFile(f), 0, name, false, at.zip(list) { t, c -> t to before(c) }) }
    fun label(what: String) = "Baseline ${s.name.ifEmpty { java.text.SimpleDateFormat("d MMM yyyy HH.mm", java.util.Locale.getDefault()).format(s.createdAt) }.replace(Regex("[\\\\/:*?\"<>|]"), ".")} $what"
    fun save(f: File, what: String, temporary: Boolean = false) { scope.launch {
        val ok = withContext(Dispatchers.IO) { Gallery.save(ctx, f, label(what)).also { if (temporary) f.delete() } }
        snack.showSnackbar(if (ok) "${what.replaceFirstChar { it.uppercase() }} saved to your gallery" else "Could not save. Is the phone out of space?")
    } }
    val colors = MaterialTheme.colorScheme
    var tab by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    val act = ctx as? Activity
    fun fullScreen(on: Boolean) { full = on; act?.requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    BackHandler(full) { fullScreen(false) }
    DisposableEffect(Unit) { onDispose { act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }

    @Composable fun video(m: Modifier) = Box(m.background(Color.Black)) {
        if (title != null) {
            AndroidView({ PlayerView(it).apply { this.player = player; setShowPreviousButton(false); setShowNextButton(false); setFullscreenButtonClickListener { on -> fullScreen(on) } } }, Modifier.matchParentSize(), onRelease = { it.player = null })
            score?.let { Text(it, Modifier.padding(12.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xB80B1524)).padding(horizontal = 10.dp, vertical = 4.dp), color = Color.White, fontFamily = Numerals, fontSize = 18.sp) }
        } else {
            // Before anything plays: a still from the best point, with one obvious thing to press.
            Still(s, highlights.maxByOrNull { it.hits }, Modifier.matchParentSize())
            if (highlights.isNotEmpty()) Button({ playJoined(highlights, "Highlights") }, Modifier.align(Alignment.Center).height(56.dp), enabled = !joining, shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = Ball, contentColor = OnBall)) {
                Icon(R.drawable.ic_play, null); Text("Play highlights", Modifier.padding(start = 8.dp), fontWeight = FontWeight.Bold)
            }
        }
        if (joining) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
    }

    if (full) { video(Modifier.fillMaxSize()); return }

    @Composable fun top() = Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(R.drawable.ic_back, "Back", tint = colors.onBackground) }
        Column(Modifier.weight(1f)) {
            Text(remember(version) { s.title }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (s.name.isEmpty()) s.kind else "${s.kind}, ${whenText(s.createdAt)}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        val rest = clips - highlights.toSet(); val moved = all.filter { it.handled }
        IconButton({ renaming = true }) { Icon(R.drawable.ic_edit, "Rename this session", tint = colors.onBackground) }
        if (!busy) Box {
            IconButton({ menu = true }) { Icon(R.drawable.ic_more, "More options", tint = colors.onBackground) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Play all points") }, { menu = false; playJoined(clips, "All points") }, enabled = !joining && clips.isNotEmpty())
                if (moved.isNotEmpty()) DropdownMenuItem({ Text("Delete clips of the phone being moved") }, { menu = false; confirm = "Delete ${moved.size} clip${if (moved.size == 1) "" else "s"} recorded while the phone was being moved? They are not part of the report." to { player.stop(); moved.forEach { s.delete(it) }; version++ } })
                if (rest.isNotEmpty()) DropdownMenuItem({ Text("Keep only highlights") }, { menu = false; confirm = "Delete ${rest.size} points and free ${size(rest.sumOf { it.bytes })}? The report and highlights stay." to { player.stop(); rest.forEach { s.delete(it) }; version++ } })
                DropdownMenuItem({ Text("Delete session", color = colors.error) }, { menu = false; confirm = "Delete this session and its videos from Baseline? This can't be undone. Copies you saved or shared stay." to { player.stop(); s.dir.deleteRecursively(); onBack() } })
            }
        }
    }

    @Composable fun list(m: Modifier) = LazyColumn(m, contentPadding = PaddingValues(bottom = 24.dp)) {
        val side = Modifier.padding(horizontal = 20.dp)
        item {
            Column(side.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                notice?.let { Text(it, color = colors.error) }
                // These act on whatever is in the player: one point, or the highlights.
                val c = playing; val n = clips.indexOfFirst { it.startMs == c?.startMs } + 1; val one = c != null && n > 0; val ready = one || !joining && highlights.isNotEmpty()
                val what = if (one) "point $n" else "highlights"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (one) title!!.replace("Half speed", "Point $n, half speed") else "Highlights", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.onBackground)
                    if (one) TextButton({ playJoined(highlights, "Highlights") }, enabled = !joining) { Text("Play highlights") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton({ if (one) Gallery.share(ctx, s.file(c!!), label(what)) else joined(highlights, "highlights") { f, _ -> Gallery.share(ctx, f, label(what)) } }, Modifier.weight(1f), enabled = ready) { Icon(R.drawable.ic_share, null, Modifier.size(20.dp)); Text("Share", Modifier.padding(start = 8.dp)) }
                    FilledTonalButton({ if (one) save(s.file(c!!), what) else joined(highlights, "save") { f, _ -> save(f, what, true) } }, Modifier.weight(1f), enabled = ready) { Icon(R.drawable.ic_save, null, Modifier.size(20.dp)); Text("Save", Modifier.padding(start = 8.dp)) }
                }
                Row {
                    Stat("${clips.size}", "points", Modifier.weight(1f)); Stat(clock(clips.sumOf { it.durationMs }), "of play", Modifier.weight(1f)); Stat(if (busy) "..." else "${s.strokes.size}", "your strokes", Modifier.weight(1f))
                }
                if (match && s.results.isNotEmpty()) Stat(Score.of(s.results).toString(), "score")
                if (busy) {
                    Body(if (progress!! < 1f) "Measuring your strokes, ${(progress * 100).toInt()}%. You can watch meanwhile, but keep the app open." else "Finishing your report.")
                    LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                }
            }
        }
        item {
            TabRow(tab, Modifier.padding(top = 10.dp), containerColor = Color.Transparent) {
                listOf("Points", "Coaching").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t, fontWeight = FontWeight.SemiBold) }) }
            }
        }
        if (tab == 0) {
            if (match && s.results.isEmpty()) item { Column(side.padding(top = 12.dp)) { Body("Tap who won each point and the score fills in.") } }
            items(clips, key = { it.startMs }) { c ->
                val n = clips.indexOfFirst { it.startMs == c.startMs } + 1; var more by remember { mutableStateOf(false) }
                fun go() = play(c, 0, "Point $n", false)
                Row(Modifier.fillMaxWidth().background(if (title == "Point $n") colors.surfaceVariant else Color.Transparent).clickable(onClickLabel = "Play point $n") { go() }.padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(128.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
                        Still(s, c, Modifier.matchParentSize())
                        Icon(R.drawable.ic_play, null, Modifier.align(Alignment.Center).size(34.dp).clip(CircleShape).background(Color(0x990B1524)).padding(5.dp), tint = Color.White)
                    }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Point $n", fontWeight = FontWeight.SemiBold, color = colors.onBackground)
                            Text("${c.durationMs / 1000} s", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        before(c).takeIf { it.isNotEmpty() }?.let { Text(it, fontFamily = Numerals, color = colors.onSurfaceVariant) }
                        if (match) {
                            val w = remember(version) { s.winner(c) }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for ((who, label) in listOf(true to "Me", false to "Them")) FilterChip(w == who, { s.setWinner(c, if (w == who) null else who); version++ }, { Text(label) },
                                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = if (who) Ball else colors.primaryContainer, selectedLabelColor = if (who) OnBall else colors.onPrimaryContainer))
                            }
                        }
                    }
                    Column {
                        IconButton({ Gallery.share(ctx, s.file(c), label("point $n")) }) { Icon(R.drawable.ic_share, "Share point $n", Modifier.size(22.dp), tint = colors.onSurfaceVariant) }
                        Box {
                            IconButton({ more = true }) { Icon(R.drawable.ic_more, "Options for point $n", tint = colors.onSurfaceVariant) }
                            DropdownMenu(more, { more = false }) {
                                DropdownMenuItem({ Text("Save to phone") }, { more = false; save(s.file(c), "point $n") })
                                DropdownMenuItem({ Text("Delete", color = colors.error) }, { more = false; confirm = "Delete point $n? This can't be undone." to { if (playing?.startMs == c.startMs) { player.stop(); title = null; playing = null }; s.delete(c); version++ } })
                            }
                        }
                    }
                }
            }
        } else if (busy) item { Column(side.padding(vertical = 16.dp)) { Body("Your report appears here when your strokes have been measured.") } }
        else item {
            Column(side.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Head("Work on")
                if (report.findings.isEmpty()) Body(if (s.strokes.size < 12) "Too few strokes were seen at your end for reliable advice. Film a longer session from behind your baseline." else "Nothing stood out this time.")
                for (f in report.findings) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainerLow).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(f.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    Body(f.detail)
                    Text(f.drill, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                    val m = f.moments.filter { t -> s.clipFor(t)?.let { s.file(it).exists() } == true }.sorted()
                    if (m.isNotEmpty()) { Body("See it at half speed"); Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { m.forEach { t -> AssistChip({ moment(t) }, { Text(clock(t), maxLines = 1) }) } } }
                }
                if (report.strengths.isNotEmpty()) { Head("Keep doing"); report.strengths.forEach { Body(it) } }
                StrokeType.entries.mapNotNull { t -> s.strokes.count { it.type == t }.takeIf { it > 0 }?.let { it to t.label } }.takeIf { it.isNotEmpty() }?.let { l ->
                    Head("Your strokes"); Row { l.forEach { (n, t) -> Stat("$n", "${t.lowercase()}${if (n == 1) "" else "s"}", Modifier.weight(1f)) } }
                }
                if (report.comparison.isNotEmpty()) {
                    Head("${s.kind} against your last ${previous!!.kind.lowercase()}")
                    @Composable fun line(a: String, b: String, c: String, w: FontWeight) = Row { Text(a, Modifier.weight(2f), fontWeight = w, color = colors.onBackground); Text(b, Modifier.weight(1f), fontWeight = w, color = colors.onBackground); Text(c, Modifier.weight(1f), fontWeight = w, color = colors.onBackground) }
                    line("", s.kind, previous.kind, FontWeight.SemiBold)
                    report.comparison.forEach { line(it.label, it.now, it.other, FontWeight.Normal) }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()) { Column {
        top()
        if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) Row { video(Modifier.weight(1.2f).aspectRatio(16f / 9f)); list(Modifier.weight(1f)) }
        else { video(Modifier.fillMaxWidth().aspectRatio(16f / 9f)); list(Modifier.weight(1f)) }
    }; SnackbarHost(snack, Modifier.align(Alignment.BottomCenter)) }
    if (renaming) RenameDialog(s) { renaming = false; version++ }
    confirm?.let { (msg, act) -> AlertDialog({ confirm = null }, { TextButton({ confirm = null; act() }) { Text("Delete") } }, dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } }, text = { Text(msg) }) }
}

@Composable private fun Head(t: String) = Text(t, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
@Composable private fun Body(t: String) = Text(t, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
