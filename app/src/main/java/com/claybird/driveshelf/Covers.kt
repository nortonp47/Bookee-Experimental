package com.claybird.driveshelf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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

    private fun urlKey(url: String) =
        "web_" + java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

    private fun localFile(ctx: Context, bookId: String): File =
        File(File(ctx.applicationContext.filesDir, "covers_local").also { it.mkdirs() }, "$bookId.jpg")

    /** A photo picked from the phone, kept in app storage (not the evictable cache). */
    fun saveLocal(ctx: Context, bookId: String, bytes: ByteArray): Boolean = save(bytes, localFile(ctx, bookId)) != null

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

    // ---- automatic matching: only accept a cover whose title really matches ----

    private val STOP = setOf("the", "a", "an", "of", "and", "book", "books", "audiobook", "unabridged", "abridged", "novel", "part", "vol", "volume", "in", "to")

    private fun tokens(t: String): List<String> =
        cleanTitle(t).lowercase().replace("\u2019", "").replace("'", "")
            .split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() && it !in STOP }

    private class Hit(val url: String, val title: String, val author: String)

    /** 0..1: how well a catalog entry fits the book's title (the author counts when the title has it). Different numbers in a series never match. */
    private fun score(query: List<String>, h: Hit): Float {
        if (query.isEmpty()) return 0f
        val t = tokens(h.title).toSet()
        val all = t + tokens(h.author)
        if (t.isEmpty()) return 0f
        val q = query.toSet()
        val qCov = q.count { it in all }.toFloat() / q.size
        val cCov = t.count { it in q }.toFloat() / t.size
        var sc = qCov * 0.6f + cCov * 0.4f
        val qn = q.filter { it.all(Char::isDigit) && it.length < 4 }.toSet()
        val cn = t.filter { it.all(Char::isDigit) && it.length < 4 }.toSet()
        if (qn.isNotEmpty() && cn.isNotEmpty() && qn.intersect(cn).isEmpty()) sc *= 0.3f
        return sc
    }

    private suspend fun appleHits(q: String): List<Hit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("term", q).addQueryParameter("media", "audiobook")
                .addQueryParameter("entity", "audiobook").addQueryParameter("limit", "15").build()
            DriveApi.client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching emptyList<Hit>()
                val arr = JSONObject(r.body?.string().orEmpty()).optJSONArray("results") ?: return@runCatching emptyList<Hit>()
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.getJSONObject(i)
                    val art = o.optString("artworkUrl100").ifEmpty { null } ?: return@mapNotNull null
                    Hit(art.replace("100x100bb", "800x800bb"), o.optString("collectionName"), o.optString("artistName"))
                }
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun abcHits(q: String): List<Hit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = SEARCH.toHttpUrl().newBuilder().addQueryParameter("q", q).build()
            DriveApi.client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching emptyList<Hit>()
                val arr = JSONObject(r.body?.string().orEmpty()).optJSONArray("results") ?: return@runCatching emptyList<Hit>()
                (0 until minOf(arr.length(), 12)).mapNotNull { i ->
                    val o = arr.getJSONObject(i)
                    val jpeg = o.optJSONObject("images")?.optJSONObject("jpeg")
                    val u = jpeg?.optString("640")?.ifEmpty { null } ?: jpeg?.optString("320")?.ifEmpty { null } ?: o.optString("url").ifEmpty { null }
                    u?.let { Hit(it, o.optString("title"), o.optString("author")) }
                }
            }
        }.getOrDefault(emptyList())
    }

    /** What the catalog says a book is. Used to name folders and to pick artwork. */
    class Meta(val title: String, val author: String, val narrator: String, val series: String, val cover: String?, val score: Float)

    private suspend fun audible(q: String): List<Meta> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://api.audible.com/1.0/catalog/products".toHttpUrl().newBuilder()
                .addQueryParameter("title", q).addQueryParameter("num_results", "10")
                .addQueryParameter("products_sort_by", "Relevance")
                .addQueryParameter("response_groups", "contributors,media,series,product_attrs").build()
            DriveApi.client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching emptyList<Meta>()
                val arr = JSONObject(r.body?.string().orEmpty()).optJSONArray("products") ?: return@runCatching emptyList<Meta>()
                fun names(o: JSONObject, k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).joinToString(", ") { a.getJSONObject(it).optString("name") } }.orEmpty()
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    val img = o.optJSONObject("product_images")
                    val cover = (img?.optString("500")?.ifEmpty { null } ?: img?.keys()?.asSequence()?.firstOrNull()?.let { img.optString(it) })
                    val ser = o.optJSONArray("series")?.takeIf { it.length() > 0 }?.getJSONObject(0)
                    Meta(o.optString("title"), names(o, "authors"), names(o, "narrators"),
                        ser?.let { it.optString("title") + (it.optString("sequence").takeIf { s -> s.isNotEmpty() }?.let { s -> " #$s" } ?: "") }.orEmpty(),
                        cover, 0f)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun scored(qt: List<String>, m: Meta): Meta =
        Meta(m.title, m.author, m.narrator, m.series, m.cover, score(qt, Hit(m.cover.orEmpty(), m.title, m.author)))

    /** The best catalog match for a raw title (a folder or torrent name), or null if nothing matches confidently. */
    suspend fun identify(rawTitle: String, author: String = ""): Meta? = lookups.withPermit {
        val qt = tokens(rawTitle)
        if (qt.isEmpty()) return@withPermit null
        val at = tokens(author).toSet()
        audible((cleanTitle(rawTitle) + " " + author).trim()).map { m ->
            val sc = scored(qt, m)
            // A known author that matches nobody's name makes it a different book with the same title.
            val authorOk = at.isEmpty() || tokens(m.author).any { it in at }
            if (authorOk) sc else Meta(sc.title, sc.author, sc.narrator, sc.series, sc.cover, sc.score * 0.5f)
        }.filter { it.score >= 0.8f }.maxByOrNull { it.score }
    }

    /** 0..1 similarity between two titles (noise words and punctuation ignored; different series numbers never match). */
    fun similarity(a: String, b: String): Float = score(tokens(a), Hit("", b, ""))

    private const val MIN_SCORE = 0.7f

    /**
     * Searches Apple's catalog and audiobookcovers.com, scores every hit against the title, and keeps only real matches,
     * best first. An empty list means "nothing matched well enough", which shows the plain placeholder instead of a wrong cover.
     * Null only when every source failed (network), so the lookup is retried later.
     */
    private suspend fun search(book: Book): List<String>? = lookups.withPermit {
        val q = cleanTitle(book.title)
        val qt = tokens(book.title)
        if (qt.isEmpty()) return@withPermit emptyList<String>()
        val (apple, abc, aud) = kotlinx.coroutines.coroutineScope {
            val a = async { appleHits(q) }
            val b = async { abcHits(q) }
            val c = async { audible(q).filter { it.cover != null }.map { Hit(it.cover!!, it.title, it.author) } }
            Triple(a.await(), b.await(), c.await())
        }
        if (apple.isEmpty() && abc.isEmpty() && aud.isEmpty()) return@withPermit null
        // Audible first: on a tie its artwork wins (sortedByDescending is stable).
        (aud + apple + abc).map { it to score(qt, it) }
            .filter { it.second >= MIN_SCORE }
            .sortedByDescending { it.second }
            .map { it.first.url }.distinct().take(6)
    }

    /** The cover image file for a book, fetching it if needed. Null if there is none. */
    suspend fun fileFor(ctx: Context, book: Book): File? {
        Store.coverOverride(book.id)?.let { o ->
            return when (o.kind) {
                "url" -> ensureWeb(ctx, o.value)
                "drive" -> ensureDrive(ctx, o.value)
                "local" -> localFile(ctx, book.id).takeIf { it.exists() }
                else -> null
            }
        }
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

    /** Thumbnail for a search result's remote cover URL (cached on disk like other covers). */
    suspend fun webBitmap(ctx: Context, url: String): Bitmap? = withContext(Dispatchers.IO) {
        val f = ensureWeb(ctx, url) ?: return@withContext null
        mem.get(f.path) ?: BitmapFactory.decodeFile(f.path)?.also { mem.put(f.path, it) }
    }

    suspend fun bitmap(ctx: Context, book: Book): Bitmap? {
        val f = fileFor(ctx, book) ?: return null
        mem.get(f.path)?.let { return it }
        return withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(f.path)?.also { mem.put(f.path, it) }
        }
    }

    /** Switch to the next candidate (wrong match? hold the cover in the player). */
    fun next(book: Book) {
        val oc = Store.onlineCover(book.id) ?: return
        if (oc.urls.size < 2) return
        Store.setOnlineCover(book.id, oc.copy(index = (oc.index + 1) % oc.urls.size))
        bump()
    }

    // ---- the artwork picker ----

    class Candidate(val kind: String, val value: String, val label: String)

    /** Images sitting in the book's own Drive folder. Empty for single loose files. */
    private suspend fun folderImages(book: Book): List<Candidate> = withContext(Dispatchers.IO) {
        runCatching {
            DriveApi.listChildren(book.id)
                .filter { !it.isFolder && it.mimeType.startsWith("image/") }
                .sortedBy { it.name.lowercase() }
                .map { Candidate("drive", it.id, "In folder: ${it.name}") }
        }.getOrDefault(emptyList())
    }

    /** Apple's audiobook catalog. Same publisher artwork you see on Audible and Apple Books, square and high resolution. */
    private suspend fun itunes(q: String): List<Candidate> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("term", q).addQueryParameter("media", "audiobook")
                .addQueryParameter("entity", "audiobook").addQueryParameter("limit", "15").build()
            DriveApi.client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching emptyList<Candidate>()
                val arr = JSONObject(r.body?.string().orEmpty()).optJSONArray("results") ?: return@runCatching emptyList<Candidate>()
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.getJSONObject(i)
                    val art = o.optString("artworkUrl100").ifEmpty { null } ?: return@mapNotNull null
                    Candidate("url", art.replace("100x100bb", "800x800bb"), (o.optString("collectionName") + " \u2014 " + o.optString("artistName")).take(80))
                }
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun abc(q: String): List<Candidate> = withContext(Dispatchers.IO) {
        runCatching {
            val url = SEARCH.toHttpUrl().newBuilder().addQueryParameter("q", q).build()
            DriveApi.client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching emptyList<Candidate>()
                val arr = JSONObject(r.body?.string().orEmpty()).optJSONArray("results") ?: return@runCatching emptyList<Candidate>()
                (0 until minOf(arr.length(), 12)).mapNotNull { i ->
                    val o = arr.getJSONObject(i)
                    val jpeg = o.optJSONObject("images")?.optJSONObject("jpeg")
                    val u = jpeg?.optString("640")?.ifEmpty { null } ?: jpeg?.optString("320")?.ifEmpty { null } ?: o.optString("url").ifEmpty { null }
                    u?.let { Candidate("url", it, o.optString("title").ifEmpty { "audiobookcovers.com" }.take(80)) }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun defaultQuery(book: Book) = cleanTitle(book.title)

    /** Everything worth offering: the folder's own images first, then Apple's catalog, then audiobookcovers.com. */
    suspend fun webCandidates(query: String): List<Candidate> = candidatesFor(null, query)

    suspend fun candidates(book: Book, query: String): List<Candidate> = candidatesFor(book, query)

    private suspend fun candidatesFor(book: Book?, query: String): List<Candidate> = kotlinx.coroutines.coroutineScope {
        val q = query.trim()
        val folder = async { if (book == null) emptyList() else folderImages(book) }
        val aud = async { if (q.isEmpty()) emptyList() else audible(q).filter { it.cover != null }.map { Candidate("url", it.cover!!, (it.title + " \u2014 " + it.author).take(80)) } }
        val apple = async { if (q.isEmpty()) emptyList() else itunes(q) }
        val other = async { if (q.isEmpty() || !Store.onlineCovers) emptyList() else abc(q) }
        val seen = HashSet<String>()
        (folder.await() + aud.await() + apple.await() + other.await()).filter { seen.add(it.value) }
    }

    suspend fun previewBitmap(ctx: Context, c: Candidate): Bitmap? {
        val f = when (c.kind) { "drive" -> ensureDrive(ctx, c.value); else -> ensureWeb(ctx, c.value) } ?: return null
        return withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 })
        }
    }

    fun choose(book: Book, c: CoverChoice?) {
        Store.setCoverOverride(book.id, c)
        bump()
    }

    /** Downloads a candidate straight into memory. Nothing is written to the phone. */
    suspend fun fetchBytes(c: Candidate): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val url = if (c.kind == "drive") DriveApi.mediaUrl(c.value) else c.value
            DriveApi.client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                if (!r.isSuccessful) null else r.body?.bytes()?.takeIf { it.size in 1..(12 * 1024 * 1024) }
            }
        }.getOrNull()
    }

    /** Removes the temporary preview file for a candidate. */
    fun forget(ctx: Context, c: Candidate) {
        if (c.kind == "url") runCatching { file(ctx, urlKey(c.value)).delete() }
    }

    fun removeLocal(ctx: Context, bookId: String) {
        runCatching { localFile(ctx, bookId).delete() }
    }
}
