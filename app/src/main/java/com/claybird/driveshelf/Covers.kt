package com.claybird.driveshelf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

/** Cover images are small thumbnails kept in the app cache; audio is never written to disk. */
object Covers {
    private val mem = LruCache<String, Bitmap>(48)

    fun file(ctx: Context, id: String): File {
        val dir = File(ctx.applicationContext.cacheDir, "covers")
        dir.mkdirs()
        return File(dir, "$id.jpg")
    }

    /** Downloads and downsizes the cover if needed. Returns the cached file, or null if unavailable. */
    suspend fun ensure(ctx: Context, id: String): File? = withContext(Dispatchers.IO) {
        val f = file(ctx, id)
        if (f.exists() && f.length() > 0) return@withContext f
        runCatching {
            val bytes = DriveApi.client.newCall(Request.Builder().url(DriveApi.mediaUrl(id)).build())
                .execute().use { r ->
                    if (!r.isSuccessful) return@runCatching null
                    r.body?.bytes()
                } ?: return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 700) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return@runCatching null
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            f
        }.getOrNull()
    }

    suspend fun bitmap(ctx: Context, id: String): Bitmap? {
        mem.get(id)?.let { return it }
        val f = ensure(ctx, id) ?: return null
        return withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(f.path)?.also { mem.put(id, it) }
        }
    }
}
