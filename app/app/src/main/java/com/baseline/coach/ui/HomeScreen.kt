package com.baseline.coach.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.baseline.coach.core.*
import java.io.File
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(sessions: List<Session>, root: File, notice: String?, onRecord: (Quality, String) -> Unit, onOpen: (Session) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var q by remember { mutableStateOf(runCatching { Quality.valueOf(prefs.getString("quality", "NORMAL")!!) }.getOrDefault(Quality.NORMAL)) }
    var kind by remember { mutableStateOf(prefs.getString("kind", "Match")!!) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> if (r.values.all { it }) onRecord(q, kind) else denied = true }
    // Until there is history, assume the ball is in play for a third of the session.
    val share = sessions.filter { it.totalMs > 60_000 }.let { l -> if (l.isEmpty()) 0.33 else (l.sumOf { it.playMs }.toDouble() / l.sumOf { it.totalMs }).coerceIn(0.1, 1.0) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Baseline", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground) }
        notice?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Practice", "Match").forEachIndexed { i, k -> SegmentedButton(kind == k, { kind = k; prefs.edit().putString("kind", k).apply() }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(k) } }
            }
        }
        item { Text("Video quality", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground) }
        items(Quality.entries) { o ->
            val on = o == q
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                .selectable(on, role = Role.RadioButton) { q = o; prefs.edit().putString("quality", o.name).apply() }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(on, null); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(o.label, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Text(o.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("about ${size((o.estimateMb(60.0, share) * 1e6).toLong())} an hour", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Text("Only points are saved. ${size(root.usableSpace)} free on this phone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (sessions.isNotEmpty()) item { Text("Sessions", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground) }
        items(sessions, key = { it.createdAt }) { s ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable { onOpen(s) }.padding(14.dp)) {
                Text("${s.kind}, ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.createdAt))}", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text("${clock(s.playMs)} of play from ${clock(s.totalMs)}, ${size(s.bytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
        // Always in reach, even in landscape with the phone already mounted.
            Button({
                val need = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                if (need.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) onRecord(q, kind) else ask.launch(need)
            }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp).height(52.dp)) { Text("Set up camera") }
            if (denied) Text("Baseline needs the camera to film and the microphone to hear the ball. Allow both in Android settings.", Modifier.padding(horizontal = 20.dp).padding(bottom = 10.dp), color = MaterialTheme.colorScheme.error)
    }
}
