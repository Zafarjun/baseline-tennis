package com.baseline.coach.record

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/** Videos stay inside Baseline. They leave it only when the player saves or shares one, as a copy. */
object Gallery {
    /** Puts a copy in the phone's gallery, in Movies/Baseline. Nothing half-written is left behind if it fails. */
    fun save(ctx: Context, src: File, name: String): Boolean {
        val r = ctx.contentResolver
        val v = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4"); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Baseline"); put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val u = runCatching { r.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v) }.getOrNull() ?: return false
        return runCatching {
            r.openOutputStream(u)!!.use { o -> src.inputStream().use { it.copyTo(o, 1 shl 18) } }
            r.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        }.onFailure { runCatching { r.delete(u, null, null) } }.isSuccess
    }

    /** Opens Android's share menu: WhatsApp, email, Drive and so on. The other app may read only this one video. */
    fun share(ctx: Context, f: File, name: String) {
        val u = FileProvider.getUriForFile(ctx, "${ctx.packageName}.share", f, "$name.mp4")
        val i = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri(name, u)
        ctx.startActivity(Intent.createChooser(i, null))
    }
}
