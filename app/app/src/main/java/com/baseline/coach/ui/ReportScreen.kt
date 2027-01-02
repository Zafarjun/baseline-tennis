package com.baseline.coach.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** Everything the score depends on, worked out away from the screen because it follows every way the match could have gone. */
private class Tally(val now: Board, val before: Map<Long, Board>, val winner: Map<Long, Boolean?>, val marked: Set<Long>, val fault: Set<Long>, val unsure: List<Clip>, val any: Boolean) {
    companion object {
        fun of(s: Session): Tally { val l = synchronized(s) { s.clips.filter { !it.handled } }
            return Tally(s.board(), l.associate { it.startMs to s.boardBefore(it) }, l.associate { it.startMs to if (it.startMs in s.skips) null else s.winner(it) }, l.filter { s.marked(it) != null || it.startMs in s.skips }.map { it.startMs }.toSet(),
                l.filter { s.marked(it) == null && s.ruling(it)?.fault == true && s.ruling(it)?.a == null }.map { it.startMs }.toSet(), s.unsure(), s.results.isNotEmpty() || s.fixes.isNotEmpty() || s.keepsScore && s.rulings().any { it.a != null }) }
    }
}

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
    val match = s.match; val miles = remember { Prefs(ctx).miles }
    val shots = remember(version, busy) { ShotLog.of(s) }
    val people = remember(version, busy) { if (s.doubles) People.of(s.strokes).filter { it.strokes.size >= 3 } else emptyList() }
    val tally by produceState<Tally?>(null, version, busy) { if (match) value = withContext(Dispatchers.Default) { runCatching { Tally.of(s) }.getOrNull() } }
    /** The point being asked about, while the player checks the ones the app was not sure of. */
    var asking by remember { mutableStateOf<Clip?>(null) }; var asked by remember { mutableStateOf(emptySet<Long>()) }
    val place = androidx.compose.foundation.lazy.rememberLazyListState()
    // The question appears near the top, and the button that starts it is further down, so bring each question into view.
    LaunchedEffect(asking?.startMs) { if (asking != null) place.animateScrollToItem(1) }
    var naming by remember { mutableStateOf(false) }; var fixing by remember { mutableStateOf<Clip?>(null) }
    val player = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { player.release(); File(ctx.cacheDir, "share/reel.mp4").delete() } }
    var title by remember { mutableStateOf<String?>(null) }
    var score by remember { mutableStateOf<Board?>(null) }
    var joining by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    var renaming by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<Clip?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    /** What is playing: each point's start time in the current video, and the score before it. */
    var marks by remember { mutableStateOf<List<Pair<Long, Long>>>(emptyList()) }

    LaunchedEffect(marks, tally) { while (marks.isNotEmpty()) { val t = player.currentPosition; score = marks.lastOrNull { it.first <= t }?.let { m -> tally?.takeIf { it.any }?.before?.get(m.second) }; delay(300) } }
    fun start(u: Uri, atMs: Long, name: String, slow: Boolean, m: List<Pair<Long, Long>>) {
        player.setMediaItem(MediaItem.fromUri(u), atMs.coerceAtLeast(0)); player.setPlaybackSpeed(if (slow) 0.5f else 1f); player.prepare(); player.play(); title = name; marks = m; playing = null
    }
    fun play(c: Clip, atMs: Long, name: String, slow: Boolean) { start(Uri.fromFile(s.file(c)), atMs, name, slow, listOf(0L to c.startMs)); playing = c }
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
    fun playJoined(list: List<Clip>, name: String) = joined(list, "reel") { f, at -> start(Uri.fromFile(f), 0, name, false, at.zip(list) { t, c -> t to c.startMs }); asking = null }
    fun number(c: Clip) = clips.indexOfFirst { it.startMs == c.startMs } + 1
    fun ask(c: Clip?) { asking = c; if (c == null) { player.pause(); scope.launch { snack.showSnackbar("That's all of them. The score is up to date.") } } else play(c, 0, "Point ${number(c)}", false) }
    fun answer(c: Clip, a: Boolean?, counts: Boolean = true) { scope.launch {
        withContext(Dispatchers.Default) { s.setWinner(c, a, counts) }; asked = asked + c.startMs; version++
        // Every answer settles others too, so ask again which ones are left.
        if (asking != null) ask(withContext(Dispatchers.Default) { s.unsure().filter { it.startMs !in asked }.minByOrNull { it.startMs } })
    } }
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
            score?.let { ScoreBoard(it, Modifier.padding(if (full) 24.dp else 10.dp), scale = if (full) 1.35f else .95f) }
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
            val kind = if (s.doubles) "Doubles ${s.kind.lowercase()}" else if (s.match) "Singles match" else s.kind
            Text(if (s.name.isEmpty()) kind else "$kind, ${java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.getDefault()).format(s.createdAt)}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

    @Composable fun list(m: Modifier) = LazyColumn(m, place, contentPadding = PaddingValues(bottom = 24.dp)) {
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
            }
        }
        // While checking, the question sits right under the video and everything else waits.
        asking?.let { c -> item("ask") { Panel(side.padding(top = 14.dp)) {
            val left = tally?.unsure?.count { it.startMs !in asked } ?: 0
            Row(verticalAlignment = Alignment.CenterVertically) { Title("Who won point ${number(c)}?", Modifier.weight(1f)); Note(if (left > 1) "$left to check" else "Last one") }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (a in listOf(true, false)) Button({ answer(c, a) }, Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = if (a) Ball else Color(0xFF1F4A7D), contentColor = if (a) OnBall else Color.White)) { Text(if (a) s.a else s.b, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
            Row(Modifier.padding(top = 4.dp)) { TextButton({ answer(c, null, false) }) { Text("No point") }; TextButton({ asked = asked + c.startMs; ask(tally?.unsure?.filter { it.startMs !in asked && it.startMs != c.startMs }?.minByOrNull { it.startMs }) }) { Text("Skip") }; Spacer(Modifier.weight(1f)); TextButton({ asking = null }) { Text("Done for now") } }
        } } }
        if (people.size > 1 && !busy) item("who") { Who(s, people, side.padding(top = 14.dp)) { p -> s.pick(p); version++ } }
        item("tips") { Column(side.padding(top = 14.dp)) {
            if (busy) Panel { Title("Watching your points"); Note("Following the ball and your strokes, ${(progress!! * 100).toInt()}%. Your tips and the score appear here. You can watch meanwhile, but keep the app open.", Modifier.padding(top = 4.dp, bottom = 12.dp)); LinearProgressIndicator({ progress }, Modifier.fillMaxWidth()) }
            else Tips(report, s.strokes.size) { m -> m.filter { t -> s.clipFor(t)?.let { s.file(it).exists() } == true }.sorted().let { l -> if (l.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { l.take(4).forEach { t -> AssistChip({ moment(t) }, { Text(clock(t), maxLines = 1) }, leadingIcon = { Icon(R.drawable.ic_play, null, Modifier.size(16.dp)) }) } } } }
        } }
        if (match) item("score") { Panel(side.padding(top = 14.dp)) {
            val t = tally
            Row(verticalAlignment = Alignment.CenterVertically) { Title("Score", Modifier.weight(1f)); TextButton({ naming = true }) { Text("Names") }; if (clips.isNotEmpty()) TextButton({ fixing = clips.last() }) { Text("Correct") } }
            if (t == null) Note("Working out the score.") else {
                ScoreBoard(t.now, Modifier.padding(top = 4.dp), scale = 1.5f)
                val left = t.unsure.filter { it.startMs !in asked }
                if (!t.any) Note("Tap who won each point below and the score fills in.", Modifier.padding(top = 10.dp))
                else if (left.isNotEmpty() && asking == null) { Note(if (left.size == 1) "The camera could not see clearly who won 1 point." else "The camera could not see clearly who won ${left.size} points. Each one you settle helps with the others.", Modifier.padding(top = 10.dp, bottom = 10.dp))
                    Button({ ask(left.minByOrNull { it.startMs }) }, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = Ball, contentColor = OnBall)) { Text(if (left.size == 1) "Check it" else "Check ${left.size} points", fontWeight = FontWeight.Bold) } }
            }
        } }
        item("stats") { Row(side.padding(top = 18.dp)) { val top = shots.mapNotNull { it.kmh }.maxOrNull()
            Stat("${clips.size}", if (match) "points filmed" else "rallies", Modifier.weight(1f)); Stat(clock(clips.sumOf { it.durationMs }), "of play", Modifier.weight(1f)); if (top != null) Stat(speed(top, miles), "fastest shot", Modifier.weight(1.3f)) else Stat(if (busy) "..." else "${shots.size}", "your shots", Modifier.weight(1f)) } }
        item("tabs") {
            TabRow(tab, Modifier.padding(top = 10.dp), containerColor = Color.Transparent) {
                listOf(if (match) "Points" else "Rallies", "Your shots").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t, fontWeight = FontWeight.SemiBold) }) }
            }
        }
        if (tab == 0) {
            items(clips, key = { it.startMs }) { c ->
                val n = number(c); var more by remember { mutableStateOf(false) }; val word = if (match) "Point" else "Rally"
                fun go() { asking = null; play(c, 0, "Point $n", false) }
                Row(Modifier.fillMaxWidth().background(if (playing?.startMs == c.startMs) colors.surfaceVariant else Color.Transparent).clickable(onClickLabel = "Play point $n") { go() }.padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(128.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))) {
                        Still(s, c, Modifier.matchParentSize())
                        Icon(R.drawable.ic_play, null, Modifier.align(Alignment.Center).size(34.dp).clip(CircleShape).background(Color(0x990B1524)).padding(5.dp), tint = Color.White)
                        Text("${c.durationMs / 1000} s", Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xB80B1524)).padding(horizontal = 5.dp), color = Color.White, fontSize = 11.sp, lineHeight = 16.sp)
                    }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("$word $n", fontWeight = FontWeight.SemiBold, color = colors.onBackground)
                            tally?.takeIf { it.any }?.before?.get(c.startMs)?.let { b -> Text(listOf(b.score.gameLine, b.score.call(b.a, b.b)).joinToString("  "), Modifier.padding(start = 10.dp), fontFamily = Numerals, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        val t = tally
                        if (match && t != null) Winner(s, c, t) { a, counts -> answer(c, a, counts) }
                    }
                    Column {
                        IconButton({ Gallery.share(ctx, s.file(c), label("point $n")) }) { Icon(R.drawable.ic_share, "Share point $n", Modifier.size(22.dp), tint = colors.onSurfaceVariant) }
                        Box {
                            IconButton({ more = true }) { Icon(R.drawable.ic_more, "Options for point $n", tint = colors.onSurfaceVariant) }
                            DropdownMenu(more, { more = false }) {
                                DropdownMenuItem({ Text("Save to phone") }, { more = false; save(s.file(c), "point $n") })
                                if (match) DropdownMenuItem({ Text("Set the score after this") }, { more = false; fixing = c })
                                DropdownMenuItem({ Text("Delete", color = colors.error) }, { more = false; confirm = "Delete ${word.lowercase()} $n? This can't be undone." to { if (playing?.startMs == c.startMs) { player.stop(); title = null; playing = null }; s.delete(c); version++ } })
                            }
                        }
                    }
                }
            }
        } else if (busy) item { Column(side.padding(vertical = 16.dp)) { Note("Your shots appear here when the points have been watched.") } }
        else {
            item("kinds") { Column(side.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (shots.isEmpty()) Note("No shots were seen at the near end. Film from behind your baseline, with the whole court in the picture.")
                else {
                    val k = ShotLog.kinds(shots); val most = k.maxOf { it.count }
                    Panel { Title("By stroke"); for (x in k) KindRow(x, most, miles); Note("Speed and spin are worked out from the curve of the ball, so read them as good estimates. A shot without a number was not seen clearly enough.", Modifier.padding(top = 12.dp)) }
                    val landed = shots.filter { it.ball?.landed == true }; if (landed.size >= 5) Panel { Landings(landed) }
                }
            } }
            if (report.strengths.isNotEmpty()) item("good") { Panel(side.padding(top = 14.dp)) { Title("Keep doing"); report.strengths.forEach { Note(it, Modifier.padding(top = 6.dp)) } } }
            if (report.comparison.isNotEmpty()) item("compare") { Panel(side.padding(top = 14.dp)) {
                Title("${s.kind} against your last ${previous!!.kind.lowercase()}")
                @Composable fun line(a: String, b: String, c: String, w: FontWeight) = Row(Modifier.padding(top = 6.dp)) { Text(a, Modifier.weight(2f), fontWeight = w, color = colors.onSurface); Text(b, Modifier.weight(1f), fontWeight = w, color = colors.onSurface); Text(c, Modifier.weight(1f), fontWeight = w, color = colors.onSurface) }
                line("", s.kind, previous.kind, FontWeight.SemiBold)
                report.comparison.forEach { line(it.label, it.now, it.other, FontWeight.Normal) }
            } }
            if (shots.isNotEmpty()) item("each") { Title("Shot by shot", side.padding(top = 20.dp, bottom = 4.dp)) }
            items(shots, key = { "s${it.tMs}" }) { h ->
                Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Watch this shot at half speed") { asking = null; moment(h.tMs) }.padding(horizontal = 20.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(h.name, fontWeight = FontWeight.SemiBold, color = colors.onBackground); Note(listOfNotNull(clock(h.tMs), when (h.good) { true -> "in"; false -> "out"; else -> null }).joinToString("  ·  ")) }
                    Column(horizontalAlignment = Alignment.End) { h.kmh?.let { Text(speed(it, miles), fontFamily = Numerals, fontSize = 22.sp, lineHeight = 24.sp, color = colors.onBackground) }; h.rpm?.let { Note("$it rpm") } }
                    Icon(R.drawable.ic_play, null, Modifier.padding(start = 14.dp).size(22.dp), tint = colors.outline)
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
    if (naming) PlayersDialog(s) { naming = false; version++ }
    fixing?.let { c -> val now = remember(c) { runCatching { s.scoreAfter(c) }.getOrDefault(Score()) }; ScoreDialog(s, c.endMs, now) { fixing = null; version++ } }
    confirm?.let { (msg, act) -> AlertDialog({ confirm = null }, { TextButton({ confirm = null; act() }) { Text("Delete") } }, dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } }, text = { Text(msg) }) }
}

/** In doubles several people play near the camera. The player picks themselves out once, and the tips and shots are then only theirs. */
@Composable private fun Who(s: Session, people: List<Person>, modifier: Modifier, pick: (Person?) -> Unit) {
    val colors = MaterialTheme.colorScheme; val me = s.me?.let { m -> people.minByOrNull { People.gap(it.look, m) } }
    Panel(modifier) {
        Title(if (me == null) "Which one are you?" else "Tips for")
        Note(if (me == null) "The tips below mix everyone who played at your end. Tap yourself to see only yours." else "Tap someone else to see theirs.", Modifier.padding(top = 4.dp))
        Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            people.forEachIndexed { i, p -> val on = p === me
                Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).selectable(on, role = Role.RadioButton) { pick(if (on) null else p) }.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Portrait(s, p, Modifier.fillMaxWidth().widthIn(max = 110.dp).aspectRatio(1f).clip(RoundedCornerShape(16.dp)).border(if (on) 3.dp else 1.dp, if (on) colors.primary else colors.outlineVariant, RoundedCornerShape(16.dp)).semantics { contentDescription = "Player ${i + 1}" })
                    Text(if (on) "You" else "${p.strokes.size} strokes", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) colors.onSurface else colors.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

/** The three most useful things first, each opening to say why, what to practise and where to see it. */
@Composable private fun Tips(r: Report, strokes: Int, watch: @Composable (List<Long>) -> Unit) {
    val colors = MaterialTheme.colorScheme; var all by remember { mutableStateOf(false) }; var open by remember { mutableIntStateOf(-1) }
    Panel {
        Title(if (r.findings.size > 1) "Work on these first" else "What to work on")
        if (r.findings.isEmpty()) Note(if (strokes < 12) "Too few strokes were seen at your end for reliable tips. Film a longer session from behind your baseline." else "Nothing stood out this time. Well played.", Modifier.padding(top = 4.dp))
        r.findings.forEachIndexed { i, f -> AnimatedVisibility(i < 3 || all) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = if (open == i) "Close" else "Show how") { open = if (open == i) -1 else i }.padding(vertical = 10.dp)) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(if (i < 3) Ball else colors.surfaceVariant), Alignment.Center) { Text("${i + 1}", color = if (i < 3) OnBall else colors.onSurfaceVariant, fontFamily = Numerals, fontSize = 18.sp, lineHeight = 20.sp) }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(f.title, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    Text(f.detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = if (open == i) 9 else 2, overflow = TextOverflow.Ellipsis)
                    AnimatedVisibility(open == i) { Column { Text("Try this", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurface); Text(f.drill, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface); watch(f.moments) } }
                }
            }
        } }
        if (r.findings.size > 3) TextButton({ all = !all; if (!all && open > 2) open = -1 }, Modifier.align(Alignment.CenterHorizontally)) { Text(if (all) "Show fewer" else "Show ${r.findings.size - 3} more") }
    }
}

/** Who won a point, in words, which opens to a choice. */
@Composable private fun Winner(s: Session, c: Clip, t: Tally, set: (Boolean?, Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme; var open by remember { mutableStateOf(false) }
    val w = t.winner[c.startMs]; val mine = c.startMs in t.marked; val unsure = t.unsure.any { it.startMs == c.startMs }; val fault = c.startMs in t.fault
    val text = when { w != null && unsure -> "${if (w) s.a else s.b}?"; w != null -> if (w) s.a else s.b; fault -> "Fault"; mine -> "No point"; unsure -> "Not sure"; s.keepsScore && t.any -> "Not counted"; else -> "Who won it?" }
    val back = when { w == null || unsure -> colors.surfaceVariant; w -> Ball; else -> Color(0xFF1F4A7D) }; val ink = when { w == null || unsure -> colors.onSurface; w -> OnBall; else -> Color.White }
    Box(Modifier.padding(top = 6.dp)) {
        Row(Modifier.clip(RoundedCornerShape(10.dp)).background(back).clickable(onClickLabel = "Change who won") { open = true }.heightIn(min = 36.dp).padding(start = 12.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f, false), color = ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Canvas(Modifier.padding(start = 8.dp).size(9.dp, 5.dp)) { val l = 1.8.dp.toPx(); drawLine(ink, Offset(0f, 0f), Offset(size.width / 2, size.height), l); drawLine(ink, Offset(size.width / 2, size.height), Offset(size.width, 0f), l) }
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("${s.a} won it") }, { open = false; set(true, true) }); DropdownMenuItem({ Text("${s.b} won it") }, { open = false; set(false, true) })
            DropdownMenuItem({ Text("No point, or a fault") }, { open = false; set(null, false) }); if (mine) DropdownMenuItem({ Text(if (s.keepsScore) "Let the app decide" else "Clear") }, { open = false; set(null, true) })
        }
    }
}

@Composable private fun KindRow(k: Kind, most: Int, miles: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 14.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(k.type.label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            k.kmh?.let { Text(speed(it, miles), fontFamily = Numerals, fontSize = 20.sp, lineHeight = 22.sp, color = colors.onSurface) }
            k.rpm?.let { Text("$it rpm", Modifier.padding(start = 12.dp), fontFamily = Numerals, fontSize = 20.sp, lineHeight = 22.sp, color = colors.onSurfaceVariant) }
        }
        Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(8.dp).clip(CircleShape).background(colors.surfaceVariant)) { Box(Modifier.fillMaxWidth(k.count.toFloat() / most).fillMaxHeight().clip(CircleShape).background(colors.primary)) }
        Note(listOfNotNull("${k.count} hit", k.best?.takeIf { it != k.kmh }?.let { "fastest ${speed(it, miles)}" }, if (k.called >= 4) "${k.good * 100 / k.called}% in" else null,
            k.spins.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.value} ${it.key.label.lowercase()}" }.ifEmpty { null }).joinToString("  ·  "))
    }
}

/** The far half of the court from above, with a dot wherever a shot came down. */
@Composable private fun Landings(l: List<Hitting>) {
    val colors = MaterialTheme.colorScheme; var serves by remember { mutableStateOf(l.none { it.type != StrokeType.SERVE }) }; val show = l.filter { (it.type == StrokeType.SERVE) == serves }
    Row(verticalAlignment = Alignment.CenterVertically) { Title("Where they landed", Modifier.weight(1f)); for (v in listOf(false, true)) FilterChip(serves == v, { serves = v }, { Text(if (v) "Serves" else "Rally") }, Modifier.padding(start = 6.dp)) }
    Canvas(Modifier.padding(top = 10.dp).fillMaxWidth().aspectRatio(1.05f).clip(RoundedCornerShape(14.dp))) {
        drawRect(Color(0xFF3F8A6A)); val u = size.height / 15.2f; val cx = size.width / 2; val net = size.height - .7f * u; val w = 1.6.dp.toPx()
        fun at(x: Double, y: Double) = Offset(cx + x.toFloat() * u, net - (y - Court.NET).toFloat() * u)
        drawRect(Color(0xFF2A6CB4), at(-5.485, Court.LENGTH), Size(10.97f * u, 11.885f * u))
        fun line(x1: Double, y1: Double, x2: Double, y2: Double, t: Float = w) = drawLine(Color.White, at(x1, y1), at(x2, y2), t)
        for (x in listOf(-5.485, -4.115, 4.115, 5.485)) line(x, Court.NET, x, Court.LENGTH); line(-5.485, Court.LENGTH, 5.485, Court.LENGTH); val sv = Court.LENGTH - Court.SERVICE; line(-4.115, sv, 4.115, sv); line(0.0, Court.NET, 0.0, sv); line(-6.0, Court.NET, 6.0, Court.NET, w * 2.4f)
        for (h in show) { val b = h.ball!!; val p = at(b.x.toDouble().coerceIn(-7.2, 7.2), b.y.toDouble().coerceIn(Court.NET - .3, Court.LENGTH + 2.4)); val c = when (h.good) { true -> Ball; false -> Color(0xFFFF7A6B); else -> Color.White }
            drawCircle(Color(0x55000000), 6.5.dp.toPx(), p); if (h.good == null) drawCircle(c, 4.5.dp.toPx(), p, style = Stroke(w * 1.2f)) else drawCircle(c, 5.dp.toPx(), p) }
    }
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((t, c) in listOf("In" to Color(0xFF9DB22A), "Out" to Color(0xFFFF7A6B), "Too close to call" to null)) Row(verticalAlignment = Alignment.CenterVertically) { val ring = colors.outline; Canvas(Modifier.size(11.dp)) { if (c == null) drawCircle(ring, size.width / 2 - 1.dp.toPx(), style = Stroke(1.6.dp.toPx())) else drawCircle(c) }; Note(t, Modifier.padding(start = 6.dp)) }
    }
}
