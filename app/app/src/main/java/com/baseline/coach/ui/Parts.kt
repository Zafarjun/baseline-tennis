package com.baseline.coach.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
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

private class View(val w: Float, val horizon: Float, val f: Float) {
    fun at(x: Float, y: Float, up: Float = 0f) = Offset(w / 2 + f * x / (y + BEHIND), horizon + f * (HEIGHT - up) / (y + BEHIND))
}

private fun DrawScope.courtLines(v: View, c: Color, width: Float) {
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, w: Float = width) = drawLine(c, v.at(x1, y1), v.at(x2, y2), w, StrokeCap.Round)
    line(-5.485f, 0f, 5.485f, 0f, width * 1.8f); line(-5.485f, LENGTH, 5.485f, LENGTH)
    for (x in listOf(-5.485f, -4.115f, 4.115f, 5.485f)) line(x, 0f, x, LENGTH)
    line(-4.115f, 5.485f, 4.115f, 5.485f); line(-4.115f, LENGTH - 5.485f, 4.115f, LENGTH - 5.485f); line(0f, 5.485f, 0f, LENGTH - 5.485f)
    drawLine(c, v.at(-6.4f, LENGTH / 2, 1.07f), v.at(6.4f, LENGTH / 2, 1.07f), width * 1.4f)
    for (x in listOf(-6.4f, 6.4f)) drawLine(c, v.at(x, LENGTH / 2), v.at(x, LENGTH / 2, 1.07f), width * 1.4f)
}

/** The court as the phone should see it. */
@Composable fun CourtPicture(modifier: Modifier) {
    val night = MaterialTheme.colorScheme.background.luminance() < .5f
    val ground = if (night) Color(0xFF17443A) else Color(0xFF3F8A6A); val court = if (night) Color(0xFF1B4F8C) else Color(0xFF2A6CB4)
    val far = if (night) Color(0xFF12233C) else Color(0xFFBFD6EE)
    Canvas(modifier.background(far)) {
        val v = View(size.width, size.height * .56f, minOf(size.width * .5f, size.height * 1.02f))
        val edge = v.at(0f, LENGTH + 6f).y
        drawRect(ground, Offset(0f, edge), androidx.compose.ui.geometry.Size(size.width, size.height - edge))
        drawPath(Path().apply { listOf(v.at(-5.485f, 0f), v.at(5.485f, 0f), v.at(5.485f, LENGTH), v.at(-5.485f, LENGTH)).forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }, court)
        courtLines(v, Color.White.copy(alpha = if (night) .8f else .95f), 1.5.dp.toPx())
        drawCircle(Ball, 5.dp.toPx(), v.at(1.6f, 1.5f, 3.1f))
    }
}

/** Faint lines to line the real court up with while the phone is being set up. */
@Composable fun CourtGuide(modifier: Modifier) = Canvas(modifier) { courtLines(View(size.width, size.height * .42f, size.width * .5f), Ball.copy(alpha = .55f), 1.5.dp.toPx()) }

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

@Composable fun RenameDialog(s: Session, onClose: () -> Unit) {
    var t by remember { mutableStateOf(s.name) }
    AlertDialog(onClose, { TextButton({ s.rename(t); onClose() }) { Text("Rename") } }, dismissButton = { TextButton(onClose) { Text("Cancel") } }, title = { Text("Name this session") },
        text = { OutlinedTextField(t, { t = it.take(60) }, singleLine = true, placeholder = { Text(whenText(s.createdAt)) }, supportingText = { Text("Leave it empty to use the date.") }) })
}
