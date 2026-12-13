package com.claybird.driveshelf

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** One ebook file somewhere under the chosen Drive folder. */
data class Ebook(
    val id: String,
    val name: String,
    val size: Long,
    val format: String,
    val coverId: String? = null,
    /** Drive folder this file was found in, so it can be paired with an audiobook in the same folder. */
    val folderId: String? = null,
) {
    /** File name without the extension, the fallback title until the book's own metadata is read. */
    val fileTitle: String get() = name.substringBeforeLast('.').replace('_', ' ').trim()

    fun toJson(): JSONObject = JSONObject().put("id", id).put("n", name).put("s", size).put("f", format).apply {
        coverId?.let { put("c", it) }
        folderId?.let { put("p", it) }
    }

    companion object {
        fun fromJson(o: JSONObject) = Ebook(o.getString("id"), o.getString("n"), o.optLong("s"), o.optString("f"), o.optString("c").ifEmpty { null }, o.optString("p").ifEmpty { null })
    }
}

/** Where the reader was. [loc] is the section (chapter) and [frac] is how far through its text. */
data class EbookPos(
    val bookId: String,
    val section: Int,
    val frac: Float,
    val overall: Float,
    val finished: Boolean,
    val updatedAt: Long,
) {
    fun toJson(): JSONObject = JSONObject().put("b", bookId).put("s", section).put("f", frac.toDouble())
        .put("o", overall.toDouble()).put("d", finished).put("t", updatedAt)

    companion object {
        fun fromJson(o: JSONObject) = EbookPos(
            o.getString("b"), o.optInt("s"), o.optDouble("f").toFloat(), o.optDouble("o").toFloat(),
            o.optBoolean("d"), o.getLong("t"),
        )
    }
}

data class EbookMark(
    val id: String,
    val bookId: String,
    val section: Int,
    val frac: Float,
    val label: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("i", id).put("b", bookId).put("s", section).put("f", frac.toDouble())
        .put("l", label).put("c", createdAt).put("t", updatedAt).put("x", deleted)

    companion object {
        fun fromJson(o: JSONObject) = EbookMark(
            o.getString("i"), o.getString("b"), o.optInt("s"), o.optDouble("f").toFloat(),
            o.optString("l"), o.optLong("c"), o.getLong("t"), o.optBoolean("x"),
        )
    }
}

/** A highlight, anchored by text offsets inside one section. [note] is optional. */
data class EbookHl(
    val id: String,
    val bookId: String,
    val section: Int,
    val start: Int,
    val end: Int,
    val text: String,
    val color: Int,
    val note: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("i", id).put("b", bookId).put("s", section).put("a", start).put("e", end)
        .put("x", text).put("k", color).put("n", note).put("c", createdAt).put("t", updatedAt).put("d", deleted)

    companion object {
        fun fromJson(o: JSONObject) = EbookHl(
            o.getString("i"), o.getString("b"), o.optInt("s"), o.optInt("a"), o.optInt("e"),
            o.optString("x"), o.optInt("k"), o.optString("n"), o.optLong("c"), o.getLong("t"), o.optBoolean("d"),
        )
    }
}

data class EbookMeta(val title: String, val author: String?)

/** Everything the reader can be tuned with. Kept on the device; reading position and notes sync. */
data class ReaderPrefs(
    val theme: String = "auto",        // auto, paper, sepia, book, gray, dark, black
    val font: String = "publisher",    // publisher, serif, sans, mono
    val fontPct: Int = 100,
    val lineHeight: Float = 1.5f,
    val marginDp: Int = 20,
    val paraSpacing: Float = 0.6f,
    val align: String = "publisher",   // publisher, left, justify
    val hyphenate: Boolean = true,
    val overrideStyles: Boolean = false,
    val scrollMode: Boolean = false,
    val twoPage: Boolean = true,
    val animate: Boolean = true,
    val swapTaps: Boolean = false,
    val rtl: Boolean = false,
    val brightness: Float = -1f,       // -1 = system
    val keepOn: Boolean = true,
    val ttsRate: Float = 1f,
    val volumeKeys: Boolean = true,    // volume down = next page, volume up = previous, while a book is open
)

object EbookStore {
    private lateinit var sp: SharedPreferences

    @Synchronized
    fun init(ctx: Context) {
        if (!::sp.isInitialized) sp = ctx.applicationContext.getSharedPreferences("bookee_reader", Context.MODE_PRIVATE)
    }

    // ---- format detection ----

    val EXT = setOf(
        "epub", "pdf", "mobi", "azw", "azw3", "prc", "fb2", "fbz", "cbz", "cbr",
        "txt", "md", "markdown", "html", "htm", "xhtml", "rtf", "docx", "odt",
    )
    private val TEXTY = setOf("txt", "md", "markdown", "html", "htm", "xhtml", "rtf")

    fun formatOf(name: String): String? {
        val lower = name.lowercase()
        if (lower.endsWith(".fb2.zip")) return "fbz"
        val ext = lower.substringAfterLast('.', "")
        return ext.takeIf { it in EXT }
    }

    /** Skips tiny text files (read-me notes, cue sheets) that sit next to audio. */
    fun looksLikeBook(name: String, size: Long): Boolean {
        val f = formatOf(name) ?: return false
        return !(f in TEXTY && size in 0 until 10_000)
    }

    // ---- library ----

    @Synchronized
    fun library(): List<Ebook> {
        val raw = sp.getString("library", null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { Ebook.fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveLibrary(list: List<Ebook>) {
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        sp.edit().putString("library", a.toString()).apply()
    }

    // ---- metadata learned from the files themselves ----

    @Synchronized
    fun meta(bookId: String): EbookMeta? {
        val o = runCatching { JSONObject(sp.getString("meta", "{}") ?: "{}") }.getOrNull() ?: return null
        val m = o.optJSONObject(bookId) ?: return null
        return EbookMeta(m.optString("t"), m.optString("a").ifEmpty { null })
    }

    @Synchronized
    fun setMeta(bookId: String, m: EbookMeta) {
        val o = runCatching { JSONObject(sp.getString("meta", "{}") ?: "{}") }.getOrDefault(JSONObject())
        o.put(bookId, JSONObject().put("t", m.title).put("a", m.author ?: ""))
        sp.edit().putString("meta", o.toString()).apply()
    }

    // ---- section text lengths, so whole-book progress and time left work ----

    @Synchronized
    fun lengths(bookId: String): IntArray? {
        val raw = sp.getString("len_$bookId", null) ?: return null
        return runCatching { raw.split(',').map { it.toInt() }.toIntArray() }.getOrNull()
    }

    @Synchronized
    fun setLengths(bookId: String, l: IntArray) {
        sp.edit().putString("len_$bookId", l.joinToString(",")).apply()
    }

    // ---- reading speed (characters per minute), learned as you read ----

    var charsPerMin: Float
        get() = sp.getFloat("cpm", 1150f)
        set(v) { sp.edit().putFloat("cpm", v.coerceIn(300f, 4000f)).apply() }

    /** Read titles and covers out of ebooks in the background (downloads each file once, only off mobile data). */
    var indexInBackground: Boolean
        get() = sp.getBoolean("bg_index", true)
        set(v) { sp.edit().putBoolean("bg_index", v).apply() }

    // ---- preferences ----

    @Synchronized
    fun prefs(): ReaderPrefs {
        val d = ReaderPrefs()
        return ReaderPrefs(
            theme = sp.getString("p_theme", d.theme) ?: d.theme,
            font = sp.getString("p_font", d.font) ?: d.font,
            fontPct = sp.getInt("p_fontpct", d.fontPct),
            lineHeight = sp.getFloat("p_lh", d.lineHeight),
            marginDp = sp.getInt("p_margin", d.marginDp),
            paraSpacing = sp.getFloat("p_para", d.paraSpacing),
            align = sp.getString("p_align", d.align) ?: d.align,
            hyphenate = sp.getBoolean("p_hyph", d.hyphenate),
            overrideStyles = sp.getBoolean("p_override", d.overrideStyles),
            scrollMode = sp.getBoolean("p_scroll", d.scrollMode),
            twoPage = sp.getBoolean("p_two2", d.twoPage),
            animate = sp.getBoolean("p_anim", d.animate),
            swapTaps = sp.getBoolean("p_swap", d.swapTaps),
            rtl = sp.getBoolean("p_rtl", d.rtl),
            brightness = sp.getFloat("p_bright", d.brightness),
            keepOn = sp.getBoolean("p_keepon", d.keepOn),
            ttsRate = sp.getFloat("p_tts", d.ttsRate),
            volumeKeys = sp.getBoolean("p_volkeys", d.volumeKeys),
        )
    }

    @Synchronized
    fun savePrefs(p: ReaderPrefs) {
        sp.edit()
            .putString("p_theme", p.theme).putString("p_font", p.font).putInt("p_fontpct", p.fontPct)
            .putFloat("p_lh", p.lineHeight).putInt("p_margin", p.marginDp).putFloat("p_para", p.paraSpacing)
            .putString("p_align", p.align).putBoolean("p_hyph", p.hyphenate).putBoolean("p_override", p.overrideStyles)
            .putBoolean("p_scroll", p.scrollMode).putBoolean("p_two2", p.twoPage).putBoolean("p_anim", p.animate).putBoolean("p_swap", p.swapTaps)
            .putBoolean("p_rtl", p.rtl).putFloat("p_bright", p.brightness).putBoolean("p_keepon", p.keepOn)
            .putFloat("p_tts", p.ttsRate).putBoolean("p_volkeys", p.volumeKeys)
            .apply()
    }

    // ---- positions, bookmarks, highlights ----

    @Synchronized
    fun positions(): Map<String, EbookPos> {
        val raw = sp.getString("pos", null) ?: return emptyMap()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { EbookPos.fromJson(a.getJSONObject(it)) }.associateBy { it.bookId }
        }.getOrDefault(emptyMap())
    }

    private fun writePositions(m: Map<String, EbookPos>) {
        val a = JSONArray()
        m.values.sortedBy { it.bookId }.forEach { a.put(it.toJson()) }
        sp.edit().putString("pos", a.toString()).apply()
    }

    @Synchronized
    fun savePos(p: EbookPos) {
        val m = positions().toMutableMap()
        m[p.bookId] = p
        writePositions(m)
    }

    @Synchronized
    fun allMarks(): List<EbookMark> {
        val raw = sp.getString("marks", null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { EbookMark.fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    private fun writeMarks(l: List<EbookMark>) {
        val a = JSONArray()
        l.sortedBy { it.id }.forEach { a.put(it.toJson()) }
        sp.edit().putString("marks", a.toString()).apply()
    }

    @Synchronized
    fun putMark(m: EbookMark) {
        writeMarks(allMarks().filter { it.id != m.id } + m)
    }

    @Synchronized
    fun allHl(): List<EbookHl> {
        val raw = sp.getString("hl", null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { EbookHl.fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    private fun writeHl(l: List<EbookHl>) {
        val a = JSONArray()
        l.sortedBy { it.id }.forEach { a.put(it.toJson()) }
        sp.edit().putString("hl", a.toString()).apply()
    }

    @Synchronized
    fun putHl(h: EbookHl) {
        writeHl(allHl().filter { it.id != h.id } + h)
    }

    fun newId(): String = UUID.randomUUID().toString().take(12)

    // ---- sync: merge newest-wins, deletions are tombstones ----

    @Synchronized
    fun snapshot(): JSONObject {
        val pos = JSONArray(); positions().values.sortedBy { it.bookId }.forEach { pos.put(it.toJson()) }
        val marks = JSONArray(); allMarks().sortedBy { it.id }.forEach { marks.put(it.toJson()) }
        val hl = JSONArray(); allHl().sortedBy { it.id }.forEach { hl.put(it.toJson()) }
        return JSONObject().put("v", 1).put("pos", pos).put("marks", marks).put("hl", hl)
    }

    /** Merges the remote copy in and returns the merged JSON. */
    @Synchronized
    fun merge(remote: JSONObject?): JSONObject {
        if (remote != null) {
            val rp = remote.optJSONArray("pos") ?: JSONArray()
            val pos = positions().toMutableMap()
            for (i in 0 until rp.length()) {
                val r = EbookPos.fromJson(rp.getJSONObject(i))
                val l = pos[r.bookId]
                if (l == null || r.updatedAt > l.updatedAt) pos[r.bookId] = r
            }
            writePositions(pos)

            val rm = remote.optJSONArray("marks") ?: JSONArray()
            val marks = allMarks().associateBy { it.id }.toMutableMap()
            for (i in 0 until rm.length()) {
                val r = EbookMark.fromJson(rm.getJSONObject(i))
                val l = marks[r.id]
                if (l == null || r.updatedAt > l.updatedAt) marks[r.id] = r
            }
            writeMarks(marks.values.toList())

            val rh = remote.optJSONArray("hl") ?: JSONArray()
            val hl = allHl().associateBy { it.id }.toMutableMap()
            for (i in 0 until rh.length()) {
                val r = EbookHl.fromJson(rh.getJSONObject(i))
                val l = hl[r.id]
                if (l == null || r.updatedAt > l.updatedAt) hl[r.id] = r
            }
            writeHl(hl.values.toList())
        }
        return snapshot()
    }

    // ---- offline pins ----

    @Synchronized
    fun pinned(): Set<String> = sp.getStringSet("pinned", emptySet())?.toSet() ?: emptySet()

    @Synchronized
    fun setPinned(id: String, on: Boolean) {
        val s = pinned().toMutableSet()
        if (on) s += id else s -= id
        sp.edit().putStringSet("pinned", s).apply()
    }
}

/** Ebook position, bookmarks and highlights ride along in their own small file in the user's Drive app data. */
object EbookSync {
    private const val FILE = "ebooks.json"
    private val lock = Mutex()

    suspend fun run(): Result<Unit> = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) return@withContext Result.success(Unit)
        try {
            runCatching {
                val remote = DriveApi.readAppJson(FILE)
                val merged = EbookStore.merge(remote)
                if (remote == null || merged.toString() != remote.toString()) DriveApi.writeAppJson(FILE, merged.toString())
            }
        } finally {
            lock.unlock()
        }
    }
}

/** Ebook files are downloaded whole (readers need random access). Pinned books stay; the rest is an evictable cache. */
object EbookFiles {
    private fun cacheDir(ctx: Context) = File(ctx.applicationContext.cacheDir, "books").also { it.mkdirs() }
    private fun pinDir(ctx: Context) = File(ctx.applicationContext.filesDir, "books").also { it.mkdirs() }
    private fun fileName(b: Ebook) = b.id + "." + b.format

    fun existing(ctx: Context, b: Ebook): File? {
        val p = File(pinDir(ctx), fileName(b))
        if (p.exists() && p.length() > 0) return p
        val c = File(cacheDir(ctx), fileName(b))
        return c.takeIf { it.exists() && it.length() > 0 }
    }

    /** Returns the local file, downloading it first if needed. */
    fun get(ctx: Context, b: Ebook, onProgress: (Long, Long) -> Unit = { _, _ -> }): File {
        existing(ctx, b)?.let { it.setLastModified(System.currentTimeMillis()); return it }
        val pinned = b.id in EbookStore.pinned()
        val dest = File(if (pinned) pinDir(ctx) else cacheDir(ctx), fileName(b))
        DriveApi.download(b.id, dest, onProgress)
        if (!pinned) evict(ctx)
        return dest
    }

    fun pin(ctx: Context, b: Ebook, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        EbookStore.setPinned(b.id, true)
        val c = File(cacheDir(ctx), fileName(b))
        val p = File(pinDir(ctx), fileName(b))
        if (c.exists() && !p.exists()) c.copyTo(p, overwrite = true)
        if (!p.exists()) DriveApi.download(b.id, p, onProgress)
        c.delete()
    }

    fun unpin(ctx: Context, b: Ebook) {
        EbookStore.setPinned(b.id, false)
        File(pinDir(ctx), fileName(b)).delete()
    }

    /** Keeps the cache under about 600 MB by dropping the least recently opened files. */
    private fun evict(ctx: Context) {
        val files = cacheDir(ctx).listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: return
        var total = files.sumOf { it.length() }
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= 600L * 1024 * 1024) break
            total -= f.length()
            f.delete()
        }
    }
}

/** Learns real titles, authors and covers from the ebook files themselves, one at a time. */
object EbookIndexer {
    private const val MAX_BYTES = 40L * 1024 * 1024

    private fun metered(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        return cm.isActiveNetworkMetered
    }

    suspend fun run(ctx: Context, books: List<Ebook>, onProgress: () -> Unit) = withContext(Dispatchers.IO) {
        if (!EbookStore.indexInBackground) return@withContext
        for (b in books) {
            if (EbookCovers.file(ctx, b.id).exists() && EbookStore.meta(b.id) != null) continue
            if (b.size > MAX_BYTES || b.format == "cbr") continue
            if (EbookFiles.existing(ctx, b) == null && metered(ctx)) continue
            runCatching {
                val f = EbookFiles.get(ctx, b)
                if (b.format == "pdf") {
                    val pfd = android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                    android.graphics.pdf.PdfRenderer(pfd).use { r ->
                        r.openPage(0).use { page ->
                            val w = 500
                            val bmp = android.graphics.Bitmap.createBitmap(w, (w.toFloat() * page.height / page.width).toInt().coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            EbookCovers.saveBitmap(ctx, b.id, bmp)
                        }
                    }
                    pfd.close()
                    if (EbookStore.meta(b.id) == null) EbookStore.setMeta(b.id, EbookMeta(b.fileTitle, null))
                } else {
                    val p = BookReaders.open(f, b.format, b.fileTitle)
                    try {
                        EbookStore.setMeta(b.id, EbookMeta(p.title, p.author))
                        if (!EbookCovers.file(ctx, b.id).exists()) p.coverBytes()?.let { EbookCovers.save(ctx, b.id, it) }
                    } finally { p.close() }
                }
                onProgress()
            }
        }
    }
}
