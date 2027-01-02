package com.baseline.coach.ui

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.baseline.coach.core.*
import com.baseline.coach.record.CameraSession
import java.io.File

/** How the phone is held up. [up] is about how high it stands, in metres, which decides how the court will look. */
enum class Mount(val label: String, val tip: String, val up: Float) {
    STICK("On a stick", "Stand it on the centre line, 3 to 5 metres behind the baseline, as high as it goes. Height is what lets the app see where balls land.", 2.8f),
    FENCE("Clamped to the fence", "Clamp it above head height, behind the centre of the baseline, and tip it down until the baseline is in the picture.", 2.2f),
    TRIPOD("On a tripod", "Raise it fully and put it on the centre line, 3 to 5 metres behind the baseline.", 1.5f),
    FLOOR("On the floor", "Lean it on a bag or the fence, on the centre line. From this low the far side is squeezed together, so expect to correct the score more often.", .35f)
}

/** What the player chose, kept between visits. */
class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun put(k: String, v: String) = p.edit().putString(k, v).apply()
    private inline fun <reified T : Enum<T>> get(k: String, d: T) = runCatching { enumValueOf<T>(p.getString(k, d.name)!!) }.getOrDefault(d)
    var quality: Quality get() = get("quality", Quality.NORMAL); set(v) = put("quality", v.name)
    var mount: Mount get() = get("mount", Mount.STICK); set(v) = put("mount", v.name)
    var kind: String get() = p.getString("kind", Session.MATCH)!!; set(v) = put("kind", v)
    var doubles: Boolean get() = p.getBoolean("doubles", false); set(v) = p.edit().putBoolean("doubles", v).apply()
    var auto: Boolean get() = p.getBoolean("auto", true); set(v) = p.edit().putBoolean("auto", v).apply()
    var wide: Boolean get() = p.getBoolean("wide", true); set(v) = p.edit().putBoolean("wide", v).apply()
    /** Miles in the countries that use them, unless the player chose. */
    var miles: Boolean get() = p.getBoolean("miles", java.util.Locale.getDefault().country in setOf("US", "GB", "LR", "MM")); set(v) = p.edit().putBoolean("miles", v).apply()
    fun names(doubles: Boolean) = (p.getString("a$doubles", "")!!) to (p.getString("b$doubles", "")!!)
    fun names(doubles: Boolean, a: String, b: String) = p.edit().putString("a$doubles", a.trim()).putString("b$doubles", b.trim()).apply()
    fun smooth(q: Quality) = p.getBoolean(q.smoothKey, q.smoothByDefault)
    fun smooth(q: Quality, on: Boolean) = p.edit().putBoolean(q.smoothKey, on).apply()
    fun fps(ctx: Context, q: Quality = quality) = if (smooth(q) && CameraSession.smooth(ctx, q)) 60 else 30
}
fun speed(kmh: Int, miles: Boolean) = if (miles) "${(kmh * .6214f).toInt()} mph" else "$kmh km/h"

/** Until there is history, assume the ball is in play for a third of the session. */
fun hourly(ctx: Context, p: Prefs, q: Quality, sessions: List<Session>): String {
    val share = sessions.filter { it.totalMs > 60_000 }.let { l -> if (l.isEmpty()) 0.33 else (l.sumOf { it.playMs }.toDouble() / l.sumOf { it.totalMs }).coerceIn(0.1, 1.0) }
    return "about ${size((q.estimateMb(60.0, share, p.fps(ctx, q)) * 1e6).toLong())} an hour"
}

/** A white box with soft corners, the building block of every screen. */
@Composable fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(18.dp), content = content)

@Composable fun TopBar(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, more: @Composable RowScope.() -> Unit = {}) =
    Row(modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(com.baseline.coach.R.drawable.ic_back, "Back", tint = MaterialTheme.colorScheme.onBackground) }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground); more()
    }

@Composable fun SettingsScreen(root: File, sessions: List<Session>, onBack: () -> Unit) {
    val ctx = LocalContext.current; val p = remember { Prefs(ctx) }; val colors = MaterialTheme.colorScheme; var v by remember { mutableIntStateOf(0) }
    fun change(f: () -> Unit) { f(); v++ }
    Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()) {
        TopBar("Settings", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val mount = remember(v) { p.mount }; val q = remember(v) { p.quality }
            Panel {
                Title("How do you film?"); Note("This sets the guide lines and the set-up tips.")
                for (row in Mount.entries.chunked(2)) Row(Modifier.padding(top = 10.dp).height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (m in row) Choice(m == mount, { change { p.mount = m } }, Modifier.weight(1f).fillMaxHeight()) { MountPicture(m, Modifier.fillMaxWidth().height(74.dp)); Text(m.label, Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold, color = colors.onSurface) }
                }
                Note(mount.tip, Modifier.padding(top = 12.dp))
            }
            Panel {
                Title("Video"); Note("${size(root.usableSpace)} free on this phone. Only the points are saved.")
                for (o in Quality.entries) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(o == q, role = Role.RadioButton) { change { p.quality = o } }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(o == q, null); Column(Modifier.padding(start = 14.dp)) { Text(o.label, fontWeight = FontWeight.SemiBold, color = colors.onSurface); Note("${o.blurb}, ${hourly(ctx, p, o, sessions)}") }
                }
                if (remember(q) { CameraSession.smooth(ctx, q) }) Toggle("Smooth motion in ${q.label}", "60 pictures a second. Fast swings look clearer, for a little more space and battery.", remember(v) { p.smooth(q) }) { change { p.smooth(q, it) } }
            }
            Panel {
                Toggle("Keep score automatically", "The app watches where the ball lands and works out the score. You can correct any point.", remember(v) { p.auto }) { change { p.auto = it } }
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Shot speed in", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                    SingleChoiceSegmentedButtonRow { listOf(false to "km/h", true to "mph").forEachIndexed { i, (m, t) -> SegmentedButton(remember(v) { p.miles } == m, { change { p.miles = m } }, SegmentedButtonDefaults.itemShape(i, 2), icon = {}) { Text(t) } } }
                }
            }
        }
    }
}

@Composable fun Title(t: String, modifier: Modifier = Modifier) = Text(t, modifier, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
@Composable fun Note(t: String, modifier: Modifier = Modifier) = Text(t, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable fun Toggle(title: String, note: String, on: Boolean, set: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).toggleable(on, role = Role.Switch, onValueChange = set).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface); Note(note) }
        Switch(on, null, Modifier.padding(start = 12.dp))
    }

/** One of several boxes to pick from. The chosen one has a firm edge. */
@Composable fun Choice(on: Boolean, pick: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(if (on) c.primaryContainer else c.surfaceVariant.copy(alpha = .55f)).border(2.dp, if (on) c.primary else Color.Transparent, RoundedCornerShape(16.dp))
        .selectable(on, role = Role.RadioButton, onClick = pick).padding(12.dp), content = content)
}

/** Small drawings of the phone on a stick, a fence, a tripod and the floor. */
@Composable private fun MountPicture(m: Mount, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface; val pale = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        val w = size.width; val h = size.height; val u = h / 74f; val x = w / 2; val floor = h - 5 * u; val st = 2.6f * u
        fun phone(cx: Float, cy: Float, tilt: Float = 0f) = withRotation(tilt, Offset(cx, cy)) { drawRoundRect(ink, Offset(cx - 13 * u, cy - 7.5f * u), Size(26 * u, 15 * u), CornerRadius(3 * u)); drawCircle(Ball, 2.6f * u, Offset(cx - 7 * u, cy - 1.5f * u)) }
        drawLine(pale, Offset(w * .12f, floor), Offset(w * .88f, floor), 1.6f * u, StrokeCap.Round)
        when (m) {
            Mount.STICK -> { drawLine(ink, Offset(x, 14 * u), Offset(x, floor), st, StrokeCap.Round); drawLine(ink, Offset(x - 9 * u, floor), Offset(x + 9 * u, floor), st, StrokeCap.Round); phone(x, 11 * u) }
            Mount.FENCE -> { val l = x - 34 * u; val r = x + 34 * u; for (i in 0..8) { val a = l + i * 8.5f * u; drawLine(pale, Offset(a, 6 * u), Offset((a + 20 * u).coerceAtMost(r), 6 * u + (((a + 20 * u).coerceAtMost(r) - a) / (20 * u)) * (floor - 6 * u)), 1.1f * u); drawLine(pale, Offset(a, 6 * u), Offset((a - 20 * u).coerceAtLeast(l), 6 * u + ((a - (a - 20 * u).coerceAtLeast(l)) / (20 * u)) * (floor - 6 * u)), 1.1f * u) }
                for (a in listOf(l, r)) drawLine(ink, Offset(a, 4 * u), Offset(a, floor), st, StrokeCap.Round); drawLine(ink, Offset(l, 5 * u), Offset(r, 5 * u), st); phone(x, 22 * u); drawRoundRect(Ball, Offset(x - 3 * u, 9 * u), Size(6 * u, 7 * u), CornerRadius(1.5f * u)) }
            Mount.TRIPOD -> { val top = Offset(x, 34 * u); drawLine(ink, Offset(x, 24 * u), top, st, StrokeCap.Round); for (d in listOf(-17f, 0f, 17f)) drawLine(ink, top, Offset(x + d * u, floor), st, StrokeCap.Round); phone(x, 19 * u) }
            Mount.FLOOR -> { drawRoundRect(pale, Offset(x + 7 * u, floor - 20 * u), Size(24 * u, 20 * u), CornerRadius(6 * u)); drawArc(pale, 180f, 180f, false, Offset(x + 13 * u, floor - 27 * u), Size(12 * u, 14 * u), style = Stroke(2 * u)); phone(x - 7 * u, floor - 10.5f * u, -14f) }
        }
    }
}
private inline fun androidx.compose.ui.graphics.drawscope.DrawScope.withRotation(d: Float, p: Offset, crossinline f: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) { drawContext.canvas.save(); drawContext.transform.rotate(d, p); f(); drawContext.canvas.restore() }
