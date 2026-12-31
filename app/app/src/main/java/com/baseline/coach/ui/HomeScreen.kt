package com.baseline.coach.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.BatteryManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.baseline.coach.R
import com.baseline.coach.core.*
import com.baseline.coach.record.CameraSession
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(sessions: List<Session>, root: File, notice: String?, onRecord: (Quality, String) -> Unit, onOpen: (Session) -> Unit) {
    val ctx = LocalContext.current; val colors = MaterialTheme.colorScheme
    val prefs = remember { ctx.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var q by remember { mutableStateOf(runCatching { Quality.valueOf(prefs.getString("quality", "NORMAL")!!) }.getOrDefault(Quality.NORMAL)) }
    var kind by remember { mutableStateOf(prefs.getString("kind", "Match")!!) }
    var choosing by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Session?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    val found = sessions.filter { it.matches(search) }
    // While searching, only the search and its results are shown, so the keyboard doesn't hide them.
    var typing by remember { mutableStateOf(false) }
    val searching = typing || search.isNotEmpty(); val focus = LocalFocusManager.current
    BackHandler(searching) { search = ""; focus.clearFocus() }
    val can60 = remember { Quality.entries.associateWith { CameraSession.smooth(ctx, it) } }
    var smooth by remember { mutableStateOf(Quality.entries.associateWith { prefs.getBoolean(it.smoothKey, it.smoothByDefault) }) }
    fun fps(o: Quality) = if (can60[o] == true && smooth[o] == true) 60 else 30
    val battery = remember { ctx.getSystemService(BatteryManager::class.java).let { if (it.isCharging) 100 else it.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) } }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> if (r.values.all { it }) onRecord(q, kind) else denied = true }
    // Until there is history, assume the ball is in play for a third of the session.
    val share = sessions.filter { it.totalMs > 60_000 }.let { l -> if (l.isEmpty()) 0.33 else (l.sumOf { it.playMs }.toDouble() / l.sumOf { it.totalMs }).coerceIn(0.1, 1.0) }
    fun hourly(o: Quality) = "about ${size((o.estimateMb(60.0, share, fps(o)) * 1e6).toLong())} an hour"
    val wide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val side = Modifier.padding(horizontal = 20.dp)

    Column(Modifier.fillMaxSize().background(colors.background).imePadding()) {
        LazyColumn(Modifier.weight(1f)) {
            if (!searching) item {
                Box {
                    CourtPicture(Modifier.fillMaxWidth().height(if (wide) 120.dp else 230.dp))
                    Text("Baseline", Modifier.statusBarsPadding().padding(horizontal = 20.dp, vertical = 10.dp), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = colors.onBackground)
                }
            }
            notice?.let { item { Text(it, side.padding(top = 16.dp), color = colors.error) } }
            if (!searching) item {
                SingleChoiceSegmentedButtonRow(side.fillMaxWidth().padding(top = 20.dp)) {
                    listOf("Match", "Practice").forEachIndexed { i, k -> SegmentedButton(kind == k, { kind = k; prefs.edit().putString("kind", k).apply() }, SegmentedButtonDefaults.itemShape(i, 2), icon = {}) { Text(k) } }
                }
            }
            if (!searching) item {
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { choosing = true }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${q.label} video", fontWeight = FontWeight.SemiBold, color = colors.onBackground)
                        Text("${hourly(q)}, ${size(root.usableSpace)} free".replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                    Text("Change", color = colors.primary, fontWeight = FontWeight.SemiBold)
                }
            }
            if (battery < 60 && !searching) item {
                Text("Battery is at $battery%. An hour of filming can use a third of a full charge, so charge first or plug in for a long match.",
                    side.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceVariant).padding(14.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
            }
            item { Text("Your sessions", (if (searching) side.statusBarsPadding() else side).padding(top = 20.dp, bottom = 6.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.onBackground) }
            if (sessions.size > 1) item("search") {
                OutlinedTextField(search, { search = it }, side.fillMaxWidth().padding(bottom = 8.dp).onFocusChanged { typing = it.isFocused }, singleLine = true, shape = RoundedCornerShape(14.dp), placeholder = { Text("Search by name or date") },
                    trailingIcon = if (search.isEmpty()) null else ({ TextButton({ search = "" }) { Text("Clear") } }))
            }
            if (sessions.isNotEmpty() && found.isEmpty()) item { Text("No session matches \"$search\".", side.padding(vertical = 12.dp), color = colors.onSurfaceVariant) }
            if (sessions.isEmpty()) item { Text("Stand the phone behind your baseline, press record and play. Baseline keeps the points and leaves out the walking around.", side, color = colors.onSurfaceVariant) }
            items(found, key = { it.createdAt }) { s ->
                val tennis = s.clips.filter { !it.handled }
                Row(Modifier.fillMaxWidth().clickable { onOpen(s) }.padding(start = 20.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Still(s, tennis.maxByOrNull { it.durationMs }, Modifier.width(104.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, fontWeight = FontWeight.SemiBold, color = colors.onBackground, maxLines = 2)
                        if (s.name.isNotEmpty()) Text(whenText(s.createdAt), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        Text("${s.kind}, ${tennis.size} point${if (tennis.size == 1) "" else "s"}", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        if (s.results.isNotEmpty()) Text(Score.of(s.results).toString(), fontFamily = Numerals, color = colors.onBackground)
                    }
                    IconButton({ renaming = s }) { Icon(R.drawable.ic_edit, "Rename ${s.title}", tint = colors.outline) }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
        // Always in reach, even in landscape with the phone already mounted.
        if (!searching) Column(Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
            if (denied) Text("Baseline needs the camera to film and the microphone to hear the ball. Allow both in Android settings.", Modifier.padding(bottom = 10.dp), color = colors.error)
            Button({
                val need = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                if (need.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) onRecord(q, kind) else ask.launch(need)
            }, Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = Ball, contentColor = OnBall)) {
                Text("Record ${kind.lowercase()}", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    renaming?.let { RenameDialog(it) { renaming = null } }
    if (choosing) ModalBottomSheet({ choosing = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("Video quality", side.padding(bottom = 8.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        for (o in Quality.entries) Row(Modifier.fillMaxWidth().selectable(o == q, role = Role.RadioButton) { q = o; prefs.edit().putString("quality", o.name).apply() }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(o == q, null); Spacer(Modifier.width(16.dp))
            Column { Text(o.label, fontWeight = FontWeight.SemiBold); Text("${o.blurb}. ${o.height}p at ${fps(o)} frames a second, ${hourly(o)}", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
        }
        if (can60[q] == true) Row(Modifier.fillMaxWidth().toggleable(smooth[q] == true, role = Role.Switch) { smooth = smooth + (q to it); prefs.edit().putBoolean(q.smoothKey, it).apply() }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Smooth motion in ${q.label}", fontWeight = FontWeight.SemiBold); Text("60 pictures a second instead of 30. Fast swings look clearer. Uses a little more space and battery.", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
            Switch(smooth[q] == true, null, Modifier.padding(start = 12.dp))
        }
        Text("Only the points are saved, so files stay small.", side.padding(top = 8.dp, bottom = 28.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
}
