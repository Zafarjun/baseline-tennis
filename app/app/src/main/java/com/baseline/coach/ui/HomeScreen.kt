package com.baseline.coach.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.BatteryManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.baseline.coach.R
import com.baseline.coach.core.*
import com.baseline.coach.record.Plan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable private fun sideways() = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
private fun tennis(s: Session) = s.clips.filter { !it.handled }
private fun points(n: Int) = "$n point${if (n == 1) "" else "s"}"

/** The first thing seen: record something new, or look back. */
@Composable fun HomeScreen(sessions: List<Session>, notice: String?, onRecord: () -> Unit, onMatches: () -> Unit, onSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme; val wide = sideways()
    @Composable fun hero(m: Modifier) = Box(m) {
        CourtPicture(Modifier.matchParentSize())
        Column(Modifier.statusBarsPadding().padding(start = 22.dp, top = 12.dp)) { Text("Baseline", fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraBold, color = colors.onBackground); Text("Every point,\nnone of the waiting", style = MaterialTheme.typography.bodyMedium, color = colors.onBackground.copy(alpha = .8f)) }
        FilledIconButton(onSettings, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(10.dp).size(48.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.surfaceContainerLow.copy(alpha = .92f), contentColor = colors.onSurface)) { Icon(R.drawable.ic_settings, "Settings") }
    }
    @Composable fun boxes(m: Modifier) = Column(m.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        notice?.let { Text(it, Modifier.padding(horizontal = 6.dp), color = colors.error) }
        Box(Modifier.fillMaxWidth().weight(1f).heightIn(max = 210.dp).clip(RoundedCornerShape(28.dp)).background(Ball).clickable(role = Role.Button, onClick = onRecord)) {
            Canvas(Modifier.matchParentSize()) { // the seam of a ball, very large
                val s = Stroke(10.dp.toPx()); drawArc(OnBall.copy(alpha = .07f), 100f, 160f, false, Offset(size.width * .62f, -size.height * .5f), Size(size.height * 2f, size.height * 2f), style = s) }
            Column(Modifier.align(Alignment.CenterStart).padding(start = 24.dp, end = 110.dp)) { Text("Record", fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, color = OnBall); Text("A new match or practice", Modifier.padding(top = 4.dp), color = OnBall.copy(alpha = .8f)) }
            Box(Modifier.align(Alignment.CenterEnd).padding(end = 24.dp).size(66.dp).clip(CircleShape).background(OnBall), Alignment.Center) { Box(Modifier.size(26.dp).clip(CircleShape).background(Color(0xFFFF5A4E))) }
        }
        Column(Modifier.fillMaxWidth().weight(1.15f).heightIn(max = 240.dp).clip(RoundedCornerShape(28.dp)).background(colors.surfaceContainerLow).clickable(role = Role.Button, onClick = onMatches).padding(start = 24.dp, top = 20.dp, bottom = 18.dp)) {
            Row(Modifier.padding(end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Your matches", fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.ExtraBold, color = colors.onSurface)
                    Text(if (sessions.isEmpty()) "Your recordings will be here" else "${sessions.size} recording${if (sessions.size == 1) "" else "s"}, last on ${java.text.SimpleDateFormat("d MMMM", java.util.Locale.getDefault()).format(sessions.first().createdAt)}", Modifier.padding(top = 4.dp), color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Icon(R.drawable.ic_forward, null, tint = colors.onSurfaceVariant)
            }
            if (sessions.isNotEmpty()) Row(Modifier.padding(top = 14.dp).weight(1f).horizontalScroll(rememberScrollState(), enabled = false), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (s in sessions.take(4)) Still(s, tennis(s).maxByOrNull { it.hits }, Modifier.fillMaxHeight().aspectRatio(16f / 10f, true).clip(RoundedCornerShape(14.dp)))
            } else Spacer(Modifier.weight(1f))
        }
    }
    if (wide) Row(Modifier.fillMaxSize().background(colors.background)) { hero(Modifier.weight(1f).fillMaxHeight()); boxes(Modifier.weight(1f).fillMaxHeight().safeDrawingPadding()) }
    else Column(Modifier.fillMaxSize().background(colors.background)) { hero(Modifier.fillMaxWidth().weight(.92f)); boxes(Modifier.weight(1f).navigationBarsPadding()) }
}

/** Every recording, newest first, with a picture and the score. */
@Composable fun MatchesScreen(sessions: List<Session>, onOpen: (Session) -> Unit, onRecord: () -> Unit, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme; var search by rememberSaveable { mutableStateOf("") }; var renaming by remember { mutableStateOf<Session?>(null) }; var v by remember { mutableIntStateOf(0) }
    val found = remember(search, sessions, v) { sessions.filter { it.matches(search) } }; val focus = LocalFocusManager.current
    BackHandler(search.isNotEmpty()) { search = ""; focus.clearFocus() }
    Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding()) {
        TopBar("Your matches", onBack)
        LazyVerticalGrid(GridCells.Adaptive(300.dp), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (sessions.size > 1) item("search", { GridItemSpan(maxLineSpan) }) {
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp), placeholder = { Text("Search by name, player or date") }, trailingIcon = if (search.isEmpty()) null else ({ TextButton({ search = ""; focus.clearFocus() }) { Text("Clear") } }))
            }
            if (sessions.isEmpty()) item("none", { GridItemSpan(maxLineSpan) }) {
                Panel { Title("Nothing here yet"); Note("Stand the phone behind your baseline, press record and play. Baseline keeps the points and leaves out the walking around.", Modifier.padding(top = 4.dp, bottom = 14.dp)); Button(onRecord, colors = ButtonDefaults.buttonColors(containerColor = Ball, contentColor = OnBall)) { Text("Record your first", fontWeight = FontWeight.Bold) } }
            } else if (found.isEmpty()) item("nothing", { GridItemSpan(maxLineSpan) }) { Note("No recording matches \"$search\".", Modifier.padding(8.dp)) }
            items(found, { it.createdAt }) { s ->
                val t = tennis(s); val board by produceState<Board?>(null, s, v) { value = withContext(Dispatchers.Default) { if (s.match) runCatching { s.board() }.getOrNull()?.takeIf { !it.score.isStart } else null } }
                Column(Modifier.clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainerLow).clickable { onOpen(s) }) {
                    Box { Still(s, t.maxByOrNull { it.hits * 1000L + it.durationMs / 1000 }, Modifier.fillMaxWidth().aspectRatio(16f / 9f)); board?.let { ScoreBoard(it, Modifier.align(Alignment.BottomStart).padding(12.dp)) } }
                    Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.title, fontWeight = FontWeight.Bold, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Note(listOfNotNull(if (s.name.isNotEmpty()) whenText(s.createdAt) else null, if (s.doubles) "${s.kind}, doubles" else s.kind, points(t.size)).joinToString("  ·  "))
                        }
                        IconButton({ renaming = s }) { Icon(R.drawable.ic_edit, "Rename ${s.title}", tint = colors.outline) }
                    }
                }
            }
        }
    }
    renaming?.let { RenameDialog(it) { renaming = null; v++ } }
}

/** Two short questions, then the names, then play. */
@Composable fun NewRecordingScreen(onStart: (Plan) -> Unit, onSettings: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current; val p = remember { Prefs(ctx) }; val colors = MaterialTheme.colorScheme; var step by rememberSaveable { mutableIntStateOf(0) }; val wide = sideways()
    var doubles by rememberSaveable { mutableStateOf(p.doubles) }; var kind by rememberSaveable { mutableStateOf(p.kind) }
    var a by rememberSaveable { mutableStateOf("") }; var b by rememberSaveable { mutableStateOf("") }; var denied by remember { mutableStateOf(false) }
    fun back() { if (step > 0) step-- else onBack() }
    BackHandler { back() }
    val battery = remember { ctx.getSystemService(BatteryManager::class.java).let { if (it.isCharging) 100 else it.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) } }
    fun go() { p.names(doubles, a, b); p.doubles = doubles; p.kind = kind
        onStart(Plan(p.quality, p.fps(ctx), kind, doubles, a.trim().ifEmpty { if (doubles) "Team A" else Session.PLAYER_A }, b.trim().ifEmpty { if (doubles) "Team B" else Session.PLAYER_B }, p.auto)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> if (r.values.all { it }) go() else denied = true }
    Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding()) {
        TopBar(listOf("Who is on court?", "What are you playing?", "Ready when you are")[step], ::back)
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (i in 0..2) Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(if (i <= step) colors.primary else colors.outlineVariant)) }
        if (step < 2) {
            @Composable fun option(title: String, note: String, m: Modifier, pick: () -> Unit, art: @Composable (Modifier) -> Unit) = Column(m.clip(RoundedCornerShape(28.dp)).background(colors.surfaceContainerLow).clickable(role = Role.Button, onClick = pick).padding(20.dp)) {
                art(Modifier.fillMaxWidth().weight(1f)); Text(title, Modifier.padding(top = 14.dp), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = colors.onSurface); Note(note) }
            val two: @Composable (Modifier) -> Unit = { m ->
                if (step == 0) { option("Singles", "One against one. The outer lanes are out.", m, { doubles = false; val n = p.names(false); a = n.first; b = n.second; step = 1 }) { CourtPlan(false, it) }
                    option("Doubles", "Two against two, on the full width.", m, { doubles = true; val n = p.names(true); a = n.first; b = n.second; step = 1 }) { CourtPlan(true, it) } }
                else { option("Match", "Keeps the score, point by point.", m, { kind = Session.MATCH; step = 2 }) { Box(it, Alignment.Center) { ScoreBoard(Board(Session.PLAYER_A, Session.PLAYER_B, Score(listOf(6 to 4), 3 to 2, 2 to 1), true), scale = 1.35f) } }
                    option("Practice", "No score. Just your shots and what to work on.", m, { kind = Session.PRACTICE; step = 2 }) { PracticeArt(it) } }
            }
            if (wide) Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { two(Modifier.weight(1f).fillMaxHeight()) }
            else Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { two(Modifier.fillMaxWidth().weight(1f)) }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Panel { Title(if (doubles) "Who is playing? Name each pair" else "Who is playing?"); Note("Optional. The near end is the one by the phone.", Modifier.padding(bottom = 10.dp))
                    NameField(a, { a = it }, if (doubles) "Team A, near end" else "Player A, near end", "Name"); Spacer(Modifier.height(8.dp)); NameField(b, { b = it }, if (doubles) "Team B, far end" else "Player B, far end", "Name") }
                Panel { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Title("Phone ${p.mount.label.replaceFirstChar { it.lowercase() }}"); Note(p.mount.tip) } }; TextButton(onSettings, Modifier.align(Alignment.End)) { Text("Change") } }
                if (battery < 60) Panel { Title("Battery is at $battery%"); Note("An hour of filming can use a third of a full charge. Charge first, or plug in for a long match.") }
                if (denied) Text("Baseline needs the camera to film and the microphone to hear the ball. Allow both in Android settings.", color = colors.error)
            }
            Button({ val need = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO); if (need.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) go() else ask.launch(need) },
                Modifier.fillMaxWidth().padding(16.dp).height(62.dp), shape = RoundedCornerShape(20.dp), colors = ButtonDefaults.buttonColors(containerColor = Ball, contentColor = OnBall)) { Text("Start ${if (doubles) "doubles" else "singles"} ${kind.lowercase()}", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/** A court from above, with the part that counts filled in. */
@Composable private fun CourtPlan(doubles: Boolean, m: Modifier) = Canvas(m) {
    val w = minOf(size.width * .96f, size.height * 2.1f); val h = w / 2.17f; val u = w / 23.77f; val x = (size.width - w) / 2; val y = (size.height - h) / 2; val lane = 1.37f * u; val line = 1.6.dp.toPx()
    drawRoundRect(Color(0xFF3F8A6A), Offset(x - 10.dp.toPx(), y - 8.dp.toPx()), Size(w + 20.dp.toPx(), h + 16.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()))
    drawRect(Color(0xFF2A6CB4).copy(alpha = if (doubles) 1f else .35f), Offset(x, y), Size(w, h)); drawRect(Color(0xFF2A6CB4), Offset(x, y + lane), Size(w, h - 2 * lane))
    drawRect(Color.White.copy(alpha = if (doubles) 1f else .5f), Offset(x, y), Size(w, h), style = Stroke(line)); drawRect(Color.White, Offset(x, y + lane), Size(w, h - 2 * lane), style = Stroke(line))
    for (s in listOf(5.485f, 23.77f - 5.485f)) drawLine(Color.White, Offset(x + s * u, y + lane), Offset(x + s * u, y + h - lane), line); drawLine(Color.White, Offset(x + 5.485f * u, y + h / 2), Offset(x + w - 5.485f * u, y + h / 2), line)
    drawLine(Color.White, Offset(x + w / 2, y - 5.dp.toPx()), Offset(x + w / 2, y + h + 5.dp.toPx()), line * 1.8f)
    val r = h * .055f
    fun player(px: Float, py: Float, c: Color) { drawCircle(Color.Black.copy(alpha = .18f), r, Offset(x + px * w + r * .3f, y + py * h + r * .4f)); drawCircle(c, r, Offset(x + px * w, y + py * h)) }
    val blue = Color(0xFFDCEAFB); if (doubles) { player(.05f, .28f, Ball); player(.33f, .70f, Ball); player(.95f, .72f, blue); player(.67f, .30f, blue) } else { player(.04f, .36f, Ball); player(.96f, .64f, blue) }
}

/** The path of a rally, over and over. */
@Composable private fun PracticeArt(m: Modifier) { val ink = MaterialTheme.colorScheme.onSurface; val pale = MaterialTheme.colorScheme.outline
    Canvas(m) { val w = size.width; val base = size.height * .80f; val s = 2.5.dp.toPx()
        drawLine(pale, Offset(w * .06f, base), Offset(w * .94f, base), s * .7f, StrokeCap.Round); drawLine(ink, Offset(w / 2, base), Offset(w / 2, base - size.height * .2f), s * 1.2f, StrokeCap.Round)
        for ((i, top) in listOf(.62f, .48f, .34f).withIndex()) { val q = Path().apply { moveTo(w * .12f, base - size.height * .12f); quadraticTo(w * .5f, base - size.height * top * 1.35f, w * (.80f + i * .03f), base); }; drawPath(q, pale.copy(alpha = .45f + i * .25f), style = Stroke(s, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(s * 3, s * 3)))) }
        drawCircle(Ball, 8.dp.toPx(), Offset(w * .47f, base - size.height * .385f)); drawCircle(OnBall, 8.dp.toPx(), Offset(w * .47f, base - size.height * .385f), style = Stroke(s * .6f)) }
}
