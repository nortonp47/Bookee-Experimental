package com.claybird.driveshelf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Covers come from an image in the book's Drive folder when there is one. Otherwise, if enabled,
 * the title is looked up on audiobookcovers.com. Only small thumbnails are cached; audio is never stored.
 */
object Covers {
    private val mem = LruCache<String, Bitmap>(48)
    private val lookups = Semaphore(2)
    private const val SEARCH = "https://audiobookcovers.com/api/search"
    private const val UA = "Bookee/0.3 (personal audiobook player)"
    private const val RETRY_EMPTY_MS = 7L * 24 * 60 * 60 * 1000

    /** Bumps when a book's chosen cover changes so lists and the player redraw. */
    val version = MutableStateFlow(0)

    fun bump() {
        version.value = version.value + 1
    }

    private fun dir(ctx: Context): File = File(ctx.applicationContext.cacheDir, "covers").also { it.mkdirs() }

    fun file(ctx: Context, key: String): File = File(dir(ctx), "$key.jpg")

    private fun urlKey(url: String) = "web_" + url.substringAfterLast('/').substringBeforeLast('.')

    private fun save(bytes: ByteArray, f: File): File? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 700) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return f
    }

    private fun download(url: String, f: File): File? = runCatching {
        val bytes = DriveApi.client.newCall(Request.Builder().url(url).header("User-Agent", UA).build())
            .execute().use { r -> if (!r.isSuccessful) null else r.body?.bytes() } ?: return@runCatching null
        save(bytes, f)
    }.getOrNull()

    /** Cover image stored in Drive. */
    private suspend fun ensureDrive(ctx: Context, id: String): File? = withContext(Dispatchers.IO) {
        val f = file(ctx, id)
        if (f.exists() && f.length() > 0) f else download(DriveApi.mediaUrl(id), f)
    }

    private suspend fun ensureWeb(ctx: Context, url: String): File? = withContext(Dispatchers.IO) {
        val f = file(ctx, urlKey(url))
        if (f.exists() && f.length() > 0) f else download(url, f)
    }

    /** Titles often carry noise that wrecks a search: "(Unabridged)", brackets, underscores, track numbers. */
    private fun cleanTitle(t: String): String =
        t.replace(Regex("[\\[(].*?[\\])]"), " ")
            .replace(Regex("(?i)\\bunabridged\\b|\\baudiobook\\b"), " ")
            .replace('_', ' ').replace('.', ' ')
            .replace(Regex("^\\s*\\d+\\s*[-.]\\s*"), "")
            .replace(Regex("\\s+"), " ").trim()

    /** Returns null only on network/parse failure; an empty list means "searched, nothing found". */
    private suspend fun search(book: Book): List<String>? = withContext(Dispatchers.IO) {
        lookups.withPermit {
            runCatching {
                val q = cleanTitle(book.title)
                if (q.isEmpty()) return@runCatching emptyList<String>()
                val url = SEARCH.toHttpUrl().newBuilder().addQueryParameter("q", q).build()
                DriveApi.client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                    if (!r.isSuccessful) return@runCatching null
                    val arr = JSONObject(r.body?.string().orEmpty()).optJSONArray("results") ?: return@runCatching emptyList<String>()
                    val out = mutableListOf<String>()
                    for (i in 0 until minOf(arr.length(), 6)) {
                        val o = arr.getJSONObject(i)
                        val jpeg = o.optJSONObject("images")?.optJSONObject("jpeg")
                        val u = jpeg?.optString("640")?.ifEmpty { null } ?: jpeg?.optString("320")?.ifEmpty { null } ?: o.optString("url").ifEmpty { null }
                        if (u != null) out += u
                    }
                    out
                }
            }.getOrNull()
        }
    }

    /** The cover image file for a book, fetching it if needed. Null if there is none. */
    suspend fun fileFor(ctx: Context, book: Book): File? {
        book.coverId?.let { return ensureDrive(ctx, it) }
        if (!Store.onlineCovers) return null
        var oc = Store.onlineCover(book.id)
        val stale = oc != null && oc.urls.isEmpty() && System.currentTimeMillis() - oc.checkedAt > RETRY_EMPTY_MS
        if (oc == null || stale) {
            val urls = search(book) ?: return null
            oc = OnlineCover(urls, 0, System.currentTimeMillis())
            Store.setOnlineCover(book.id, oc)
        }
        val url = oc.urls.getOrNull(oc.index) ?: return null
        return ensureWeb(ctx, url)
    }

    suspend fun bitmap(ctx: Context, book: Book): Bitmap? {
        val f = fileFor(ctx, book) ?: return null
        mem.get(f.path)?.let { return it }
        return withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(f.path)?.also { mem.put(f.path, it) }
        }
    }

    /** How many online candidates exist for a book that has no Drive cover. */
    fun alternatives(book: Book): Int =
        if (book.coverId != null || !Store.onlineCovers) 0 else Store.onlineCover(book.id)?.urls?.size ?: 0

    /** Switch to the next candidate (wrong match? hold the cover in the player). */
    fun next(book: Book) {
        val oc = Store.onlineCover(book.id) ?: return
        if (oc.urls.size < 2) return
        Store.setOnlineCover(book.id, oc.copy(index = (oc.index + 1) % oc.urls.size))
        bump()
    }
}
