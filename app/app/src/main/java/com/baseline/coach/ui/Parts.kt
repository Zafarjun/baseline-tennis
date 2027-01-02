package com.baseline.coach.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.baseline.coach.core.*
import kotlinx.coroutines.*
import java.io.File

@Composable fun Icon(id: Int, label: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) = Icon(painterResource(id), label, modifier, tint)

@Composable fun Stat(value: String, label: String, modifier: Modifier = Modifier) = Column(modifier) {
    Text(value, fontFamily = Numerals, fontSize = 30.sp, lineHeight = 34.sp, color = MaterialTheme.colorScheme.onBackground)
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A real court in metres, seen by a phone [HEIGHT] m up and [BEHIND] m behind the baseline. */
private const val BEHIND = 6f
private const val HEIGHT = 2.4f
private const val LENGTH = 23.77f

private class View(val w: Float, val horizon: Float, val f: Float, val height: Float = HEIGHT, val middle: Float = w / 2, val behind: Float = BEHIND) {
    fun at(x: Float, y: Float, up: Float = 0f) = Offset(middle + f * x / (y + behind), horizon + f * (height - up) / (y + behind))
}

private fun DrawScope.courtLines(v: View, c: Color, width: Float) {
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, w: Float = width) = drawLine(c, v.at(x1, y1), v.at(x2, y2), w, StrokeCap.Round)
    line(-5.485f, 0f, 5.485f, 0f, width * 1.8f); line(-5.485f, LENGTH, 5.485f, LENGTH)
    for (x in listOf(-5.485f, -4.115f, 4.115f, 5.485f)) line(x, 0f, x, LENGTH)
    line(-4.115f, 5.485f, 4.115f, 5.485f); line(-4.115f, LENGTH - 5.485f, 4.115f, LENGTH - 5.485f); line(0f, 5.485f, 0f, LENGTH - 5.485f)
    drawLine(c, v.at(-6.4f, LENGTH / 2, 1.07f), v.at(6.4f, LENGTH / 2, 1.07f), width * 1.4f)
    for (x in listOf(-6.4f, 6.4f)) drawLine(c, v.at(x, LENGTH / 2), v.at(x, LENGTH / 2, 1.07f), width * 1.4f)
}

/** The opening picture, as a camera behind the baseline sees a match: the server left of the centre mark with the ball tossed up, the receiver waiting out wide. */
@Composable fun CourtPicture(modifier: Modifier) {
    val night = MaterialTheme.colorScheme.background.luminance() < .5f
    val ground = if (night) Color(0xFF17443A) else Color(0xFF3F8A6A); val court = if (night) Color(0xFF1B4F8C) else Color(0xFF2A6CB4)
    val wall = if (night) Color(0xFF12294A) else Color(0xFF1F4478); val stand = if (night) Color(0xFF1A2E4D) else Color(0xFF7F9CBF)
    val sky = if (night) listOf(Color(0xFF0B1524), Color(0xFF1D3A62)) else listOf(Color(0xFFA9CBEE), Color(0xFFE3EFFA))
    val server = painterResource(com.baseline.coach.R.drawable.server)
    Canvas(modifier.background(Brush.verticalGradient(sky)).clipToBounds().semantics { contentDescription = "A player at the baseline, about to serve" }) {
        // A metre at the baseline, in pixels. Everything else follows from it, so player and court are the same size as in life.
        val m = minOf(size.height * .205f, size.width * .168f); val feet = size.height * .945f; val line = 1.5.dp.toPx()
        val v = View(size.width, feet - .18f * m - EYE * m, m * AWAY, EYE, size.width * .385f, AWAY)
        fun at(x: Float, y: Float, up: Float = 0f) = v.at(x + ASIDE, y, up)
        fun poly(c: Color, vararg p: Float) = drawPath(Path().apply { for (i in p.indices step 2) at(p[i], p[i + 1]).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }; close() }, c)
        val foot = at(0f, LENGTH + 7f).y; val top = at(0f, LENGTH + 7f, 2.6f).y

        // The crowd, fading out towards the top.
        val row = m * .115f; val rows = 5
        for (r in 0 until rows) { val y = top - row * (r + 1); val seen = 1f - r / rows.toFloat()
            drawRect(stand.copy(alpha = seen * .9f), Offset(0f, y), androidx.compose.ui.geometry.Size(size.width, row + 1))
            var x = -row * (r % 2) * .5f; var i = 0
            while (x < size.width + row) { val k = (i * 37 + r * 53 + i * i * 7) % 23; if (k > 6) drawCircle(CROWD[k % 7].copy(alpha = seen * if (night) .5f else .75f), row * .27f, Offset(x, y + row * .5f)); x += row * .86f; i++ } }
        drawRect(wall, Offset(0f, top), androidx.compose.ui.geometry.Size(size.width, foot - top)); drawRect(if (night) Color(0xFF8FA9CC) else Color.White, Offset(0f, top), androidx.compose.ui.geometry.Size(size.width, m * .02f))
        drawRect(ground, Offset(0f, foot), androidx.compose.ui.geometry.Size(size.width, size.height - foot))

        poly(court, -5.485f, 0f, 5.485f, 0f, 5.485f, LENGTH, -5.485f, LENGTH)
        val white = Color.White.copy(alpha = if (night) .85f else .95f)
        // Near lines have a real width, far ones would be too thin to see.
        fun across(x1: Float, x2: Float, y: Float, wide: Float) = poly(white, x1, y - wide, x2, y - wide, x2, y + wide, x1, y + wide)
        fun along(x: Float, y1: Float, y2: Float, wide: Float = .035f) = poly(white, x - wide, y1, x + wide, y1, x + wide, y2, x - wide, y2)
        for (x in listOf(-5.485f, -4.115f, 4.115f, 5.485f)) along(x, 0f, LENGTH)
        across(-5.485f, 5.485f, 0f, .06f); along(0f, 0f, .25f, .045f); across(-4.115f, 4.115f, 5.485f, .06f); along(0f, 5.485f, LENGTH - 5.485f)
        drawLine(white, at(-4.115f, LENGTH - 5.485f), at(4.115f, LENGTH - 5.485f), line); drawLine(white, at(-5.485f, LENGTH), at(5.485f, LENGTH), line)

        // The receiver, far away and ready.
        val r = at(3.7f, LENGTH + 1.2f); val u = (r.y - at(3.7f, LENGTH + 1.2f, 1.8f).y) / 17f; val skin = Color(0xFFD9A583)
        fun bar(c: Color, x1: Float, y1: Float, x2: Float, y2: Float, w: Float) = drawLine(c, Offset(r.x + x1 * u, r.y - y1 * u), Offset(r.x + x2 * u, r.y - y2 * u), w * u, StrokeCap.Round)
        bar(skin, -2.4f, .5f, -1.2f, 6.5f, 1.6f); bar(skin, 2.4f, .5f, 1.2f, 6.5f, 1.6f); bar(CROWD[2], -.9f, 7f, .9f, 7f, 3.4f); bar(Color(0xFFFF7A4D), 0f, 9f, 0f, 11.6f, 4.6f)
        bar(skin, -1.8f, 11f, -3.2f, 8.6f, 1.3f); bar(skin, 1.8f, 11f, -1.6f, 8.4f, 1.3f); bar(Ball, -3.4f, 9f, -5f, 11.4f, 1.5f); drawCircle(skin, 1.7f * u, Offset(r.x, r.y - 15.2f * u))

        // The net, over the far half.
        val net = LENGTH / 2; fun sag(x: Float) = .914f + .156f * (x / 6.4f) * (x / 6.4f)
        val tape = Path().apply { for (i in 0..16) { val x = -6.4f + .8f * i; val p = at(x, net, sag(x)); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
        drawPath(Path().apply { addPath(tape); at(6.4f, net).let { lineTo(it.x, it.y) }; at(-6.4f, net).let { lineTo(it.x, it.y) }; close() }, Color(0xFF0B1524).copy(alpha = if (night) .5f else .32f))
        for (x in listOf(-6.4f, 6.4f)) drawLine(Color(0xFF0B1524), at(x, net), at(x, net, 1.07f), line * 2, StrokeCap.Round); drawLine(white, at(0f, net), at(0f, net, .914f), line)
        drawPath(tape, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(line * 1.7f, cap = StrokeCap.Round))

        // The server, knees bent, is 1.78 metres tall here, which is 333 of the drawing's units. His feet are 49 from its left edge and 396 from its top.
        val k = m * 1.78f / 333f; val x = at(-1.25f, 0f).x
        drawOval(Color.Black.copy(alpha = .22f), Offset(x - m * .18f, feet - m * .125f), androidx.compose.ui.geometry.Size(m * .68f, m * .11f))
        drawCircle(Ball, m * .055f, Offset(x + m * .155f, feet - m * 2.72f))
        drawContext.canvas.save(); drawContext.transform.translate(x - 49f * k, feet - 396f * k); with(server) { draw(androidx.compose.ui.geometry.Size(123f * k, 401f * k)) }; drawContext.canvas.restore()
    }
}
/** Where the opening picture is seen from, in metres: behind the baseline, left of the centre, and above the ground. */
private const val AWAY = 8.9f
private const val ASIDE = 1.7f
private const val EYE = 2.3f
private val CROWD = listOf(Color(0xFFF2D3B8), Color(0xFFE98F6F), Color(0xFFF4F1EA), Color(0xFF8FB6E3), Color(0xFFDDF04A), Color(0xFFC98F6B), Color(0xFF5D7FB0))

/** Faint lines to line the real court up with while the phone is being set up. */
@Composable fun CourtGuide(modifier: Modifier, up: Float = HEIGHT) = Canvas(modifier) { courtLines(View(size.width, size.height * .42f, size.width * .5f, up), Ball.copy(alpha = .55f), 1.5.dp.toPx()) }

private val thumbs = LruCache<String, ImageBitmap>(40)
@OptIn(ExperimentalCoroutinesApi::class) private val loader = Dispatchers.IO.limitedParallelism(2)

/** Stills are kept as small pictures in the cache, so each video is opened for this only once. */
private fun thumb(ctx: Context, s: Session, c: Clip): ImageBitmap? = runCatching {
    val f = File(ctx.cacheDir, "stills/${s.createdAt}-${c.startMs}.jpg")
    BitmapFactory.decodeFile(f.path)?.let { return@runCatching it.asImageBitmap() }
    val b = ThumbnailUtils.createVideoThumbnail(s.file(c), Size(320, 180), null)
    f.parentFile!!.mkdirs(); f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    b.asImageBitmap()
}.getOrNull()

/** A small still of the video. */
@Composable fun Still(s: Session, c: Clip?, modifier: Modifier) {
    val ctx = LocalContext.current; val key = "${s.createdAt}/${c?.startMs}"
    val img by produceState(thumbs[key], key, c?.file) { if (value == null && c != null) value = withContext(loader) { thumb(ctx, s, c) }?.also { thumbs.put(key, it) } }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) { img?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) } }
}

/** A close picture of someone at the moment of one of their strokes, cut out of the video. */
private fun portrait(ctx: Context, s: Session, p: Person): ImageBitmap? = runCatching {
    // The middle one of their strokes that is still on video, and not one right at the edge of the picture.
    val h = p.strokes.filter { h -> s.clipFor(h.tMs)?.let { s.file(it).exists() } == true }.let { l -> l[l.size / 2] }; val c = s.clipFor(h.tMs)!!
    val f = File(ctx.cacheDir, "stills/${s.createdAt}-p${h.tMs}.jpg")
    BitmapFactory.decodeFile(f.path)?.let { return@runCatching it.asImageBitmap() }
    val full = MediaMetadataRetriever().run { try { setDataSource(s.file(c).path); getFrameAtTime((h.tMs - c.startMs) * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!! } finally { release() } }
    val top = h.look!![12]; val tall = h.look[13]; val side = (tall * 1.1f * full.height).toInt().coerceIn(24, minOf(full.width, full.height))
    val b = Bitmap.createBitmap(full, (h.x * full.height - side / 2).toInt().coerceIn(0, full.width - side), ((top - tall * .42f) * full.height).toInt().coerceIn(0, full.height - side), side, side)
    f.parentFile!!.mkdirs(); f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    b.asImageBitmap()
}.getOrNull()

@Composable fun Portrait(s: Session, p: Person, modifier: Modifier) {
    val ctx = LocalContext.current; val key = "${s.createdAt}/p${p.strokes.first().tMs}"
    val img by produceState(thumbs[key], key) { if (value == null) value = withContext(loader) { portrait(ctx, s, p) }?.also { thumbs.put(key, it) } }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) { img?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) } }
}

/** The score in a corner of the picture, as on television: one line for each player, sets won, games, and the points of this game. */
@Composable fun ScoreBoard(b: Board, modifier: Modifier = Modifier, scale: Float = 1f) {
    val navy = Color(0xF20B1524); val h = (26 * scale).dp; val text = (15 * scale).sp
    val sets = b.score.sets.takeLast(4); val (pa, pb) = b.score.labels; val line = (17 * scale).sp
    @Composable fun cell(t: String, on: Color, back: Color, w: Float, strong: Boolean = true) = Box(Modifier.width((w * scale).dp).height(h).background(back), androidx.compose.ui.Alignment.Center) { Text(t, color = on, fontFamily = Numerals, fontSize = text, lineHeight = line, fontWeight = if (strong) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal) }
    Row(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape((8 * scale).dp)).background(navy).height(IntrinsicSize.Min)) {
        Column(Modifier.widthIn(max = (150 * scale).dp).width(IntrinsicSize.Max)) {
            for (first in listOf(true, false)) {
                if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x33FFFFFF)))
                Row(Modifier.height(h).padding(start = (9 * scale).dp, end = (10 * scale).dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box(Modifier.size((7 * scale).dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (b.aServes == first) Ball else Color.Transparent))
                    Text(if (first) b.a else b.b, Modifier.padding(start = (8 * scale).dp), color = Color.White, fontSize = (14 * scale).sp, lineHeight = line, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }
        for (s in sets) Column { cell("${s.first}", if (s.first > s.second) Color.White else Color(0xFF8FA3BD), Color.Transparent, 20f, s.first > s.second); Spacer(Modifier.height(1.dp)); cell("${s.second}", if (s.second > s.first) Color.White else Color(0xFF8FA3BD), Color.Transparent, 20f, s.second > s.first) }
        Column { cell("${b.score.games.first}", Color.White, Color(0xFF1F4A7D), 26f); Box(Modifier.width((26 * scale).dp).height(1.dp).background(Color(0xFF0B1524))); cell("${b.score.games.second}", Color.White, Color(0xFF1F4A7D), 26f) }
        Column { cell(pa, OnBall, Ball, 34f); Box(Modifier.width((34 * scale).dp).height(1.dp).background(OnBall)); cell(pb, OnBall, Ball, 34f) }
    }
}

@Composable fun RenameDialog(s: Session, onClose: () -> Unit) {
    var t by remember { mutableStateOf(s.name) }
    AlertDialog(onClose, { TextButton({ s.rename(t); onClose() }) { Text("Rename") } }, dismissButton = { TextButton(onClose) { Text("Cancel") } }, title = { Text("Name this session") },
        text = { OutlinedTextField(t, { t = it.take(60) }, singleLine = true, placeholder = { Text(whenText(s.createdAt)) }, supportingText = { Text("Leave it empty to use the date.") }) })
}

@Composable fun PlayersDialog(s: Session, onClose: () -> Unit) {
    var a by remember { mutableStateOf(if (s.a == Session.PLAYER_A) "" else s.a) }; var b by remember { mutableStateOf(if (s.b == Session.PLAYER_B) "" else s.b) }
    AlertDialog(onClose, { TextButton({ s.players(a, b); onClose() }) { Text("Save") } }, dismissButton = { TextButton(onClose) { Text("Cancel") } }, title = { Text("Who is playing?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { NameField(a, { a = it }, if (s.doubles) "Team A, near end" else "Player A, near end", "Name"); NameField(b, { b = it }, if (s.doubles) "Team B, far end" else "Player B, far end", "Name"); Text("Ends are as they were at the start. The app keeps track when you change sides.", style = MaterialTheme.typography.bodySmall) } })
}
@Composable fun NameField(v: String, set: (String) -> Unit, label: String, empty: String) =
    OutlinedTextField(v, { set(it.take(24)) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, placeholder = { Text(empty) }, shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words))

/** Lets the player type the real score. Everything after it counts on from there. */
@Composable fun ScoreDialog(s: Session, atMs: Long, now: Score, onClose: () -> Unit) {
    var sets by remember { mutableStateOf(now.sets) }; var games by remember { mutableStateOf(now.games) }; var points by remember { mutableStateOf(now.points) }
    val two = { p: Pair<Int, Int>, first: Boolean, d: Int, top: Int -> if (first) (p.first + d).coerceIn(0, top) to p.second else p.first to (p.second + d).coerceIn(0, top) }
    AlertDialog(onClose, { TextButton({ val tie = games == 6 to 6; val p = if (!tie && minOf(points.first, points.second) >= 3) minOf(points.first, points.second).let { m -> (points.first - m + 3) to (points.second - m + 3) } else points; s.fix(Fix(atMs, Score(sets, games, p))); onClose() }) { Text("Set score") } }, dismissButton = { TextButton(onClose) { Text("Cancel") } }, title = { Text("Correct the score") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val names = listOf(true to s.a, false to s.b)
            @Composable fun step(label: String, v: String, less: () -> Unit, more: () -> Unit) = Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Text(label, Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis); FilledTonalIconButton(less) { Text("-", fontSize = 22.sp) }; Text(v, Modifier.width(44.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontFamily = Numerals, fontSize = 22.sp); FilledTonalIconButton(more) { Text("+", fontSize = 20.sp) } }
            sets.forEachIndexed { i, g -> Text("Set ${i + 1}", style = MaterialTheme.typography.labelLarge); for ((f, n) in names) step(n, "${if (f) g.first else g.second}", { sets = sets.toMutableList().also { it[i] = two(g, f, -1, 7) } }, { sets = sets.toMutableList().also { it[i] = two(g, f, 1, 7) } }) }
            Row { if (sets.size < 4) TextButton({ sets = sets + (6 to 4) }) { Text("Add a finished set") }; if (sets.isNotEmpty()) TextButton({ sets = sets.dropLast(1) }) { Text("Remove") } }
            Text("Games in this set", style = MaterialTheme.typography.labelLarge); for ((f, n) in names) step(n, "${if (f) games.first else games.second}", { games = two(games, f, -1, 6) }, { games = two(games, f, 1, 6) })
            Text("Points in this game", style = MaterialTheme.typography.labelLarge); val l = Score(games = games, points = points).labels
            val top = if (games == 6 to 6) 30 else 4; for ((f, n) in names) step(n, if (f) l.first else l.second, { points = two(points, f, -1, top) }, { points = two(points, f, 1, top).let { q -> if (games == 6 to 6 || maxOf(q.first, q.second) < 4 || minOf(q.first, q.second) >= 3) q else points } })
        } })
}
