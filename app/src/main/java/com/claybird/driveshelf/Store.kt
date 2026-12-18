package com.claybird.driveshelf

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** A stack of books (a series folder you made on the shelf). Local to this phone. */
data class Shelf(val id: String, val name: String, val bookIds: List<String>)

data class AudioFile(val id: String, val name: String, val size: Long)

data class Book(val id: String, val title: String, val files: List<AudioFile>, val coverId: String? = null)

data class Progress(
    val bookId: String,
    val fileIndex: Int,
    val positionMs: Long,
    val updatedAt: Long,
    val finished: Boolean,
) {
    /** "Mark as unplayed" is stored as a newest-wins record at the very start, so it syncs like any other progress. */
    val unplayed: Boolean get() = !finished && fileIndex == 0 && positionMs == 0L

    fun toJson(): JSONObject = JSONObject()
        .put("b", bookId).put("i", fileIndex).put("p", positionMs)
        .put("t", updatedAt).put("f", finished)

    companion object {
        fun fromJson(o: JSONObject) = Progress(
            o.getString("b"), o.getInt("i"), o.getLong("p"), o.getLong("t"), o.optBoolean("f", false),
        )
    }
}

data class Bookmark(
    val id: String,
    val bookId: String,
    val fileIndex: Int,
    val positionMs: Long,
    val label: String,
    val createdAt: Long,
    val deleted: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("b", bookId).put("i", fileIndex).put("p", positionMs)
        .put("l", label).put("t", createdAt).put("d", deleted)

    companion object {
        fun fromJson(o: JSONObject) = Bookmark(
            o.getString("id"), o.getString("b"), o.getInt("i"), o.getLong("p"),
            o.optString("l"), o.getLong("t"), o.optBoolean("d", false),
        )
    }
}

/** Whether this user hides a book. Newest flag wins when devices sync, so unhiding syncs too. */
data class HiddenFlag(val bookId: String, val hidden: Boolean, val updatedAt: Long) {
    fun toJson(): JSONObject = JSONObject().put("b", bookId).put("h", hidden).put("t", updatedAt)

    companion object {
        fun fromJson(o: JSONObject) = HiddenFlag(o.getString("b"), o.optBoolean("h", true), o.getLong("t"))
    }
}

/** What gets mirrored to Drive's hidden appDataFolder so other devices pick up where you left off. */
data class SyncData(
    val progress: Map<String, Progress>,
    val bookmarks: List<Bookmark>,
    val hidden: List<HiddenFlag> = emptyList(),
)

data class BookStats(val fraction: Float, val remainingMs: Long?, val exact: Boolean = false)

data class Chapter(val startMs: Long, val title: String)

/** Candidate covers found online for a book that has none in Drive. [index] is the one in use. */
/** A cover the user picked. kind: url, drive (a Drive file id), local (a photo from the phone) or none. */
data class CoverChoice(val kind: String, val value: String)

data class OnlineCover(val urls: List<String>, val index: Int, val checkedAt: Long)

/** Everything persisted on the phone is small JSON in SharedPreferences. No audio is stored here. */
object Store {
    private lateinit var sp: SharedPreferences
    private var durations: MutableMap<String, Long>? = null
    private var chapterCache: MutableMap<String, List<Chapter>>? = null

    @Synchronized
    fun init(ctx: Context) {
        if (!::sp.isInitialized) {
            sp = ctx.applicationContext.getSharedPreferences("driveshelf", Context.MODE_PRIVATE)
        }
    }

    var rootId: String?
        get() = sp.getString("root_id", null)
        set(v) { sp.edit().putString("root_id", v).apply() }

    var rootName: String?
        get() = sp.getString("root_name", null)
        set(v) { sp.edit().putString("root_name", v).apply() }

    /** Default speed for books that have no speed of their own yet. */
    var speed: Float
        get() = sp.getFloat("speed", 1f)
        set(v) { sp.edit().putFloat("speed", v).apply() }

    var skipBackSec: Int
        get() = sp.getInt("skip_back", 10)
        set(v) { sp.edit().putInt("skip_back", v).apply() }

    var skipForwardSec: Int
        get() = sp.getInt("skip_fwd", 30)
        set(v) { sp.edit().putInt("skip_fwd", v).apply() }

    /** Library layout (tiles vs list), sort mode (recent | title | custom) and the hand-made order. */
    var libraryGrid: Boolean
        get() = sp.getBoolean("lib_grid", false)
        set(v) { sp.edit().putBoolean("lib_grid", v).apply() }

    /** True after "Sign out": the app stays disconnected until you connect again (no silent re-sign-in). */
    var signedOut: Boolean
        get() = sp.getBoolean("signed_out", false)
        set(v) { sp.edit().putBoolean("signed_out", v).apply() }

    /** Decode with the bundled FFmpeg library before the phone's own decoder. Applies next time the app starts. */
    var ffmpegDecoder: Boolean
        get() = sp.getBoolean("ffmpeg_decoder", true)
        set(v) { sp.edit().putBoolean("ffmpeg_decoder", v).apply() }

    var sortMode: String
        get() = sp.getString("sort_mode", "recent") ?: "recent"
        set(v) { sp.edit().putString("sort_mode", v).apply() }

    var bookOrder: List<String>
        get() = runCatching { JSONArray(sp.getString("book_order", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList())
        set(v) { sp.edit().putString("book_order", JSONArray(v).toString()).apply() }

    /** What to do with a book's offline copy when it is finished: ask | always | never. */
    var finishedOffline: String
        get() = sp.getString("finished_offline", "ask") ?: "ask"
        set(v) { sp.edit().putString("finished_offline", v).apply() }

    @Synchronized
    fun finishPrompts(): List<String> = (sp.getStringSet("finish_prompts", emptySet()) ?: emptySet()).toList().sorted()

    @Synchronized
    fun addFinishPrompt(id: String) {
        sp.edit().putStringSet("finish_prompts", (finishPrompts() + id).toSet()).apply()
    }

    @Synchronized
    fun removeFinishPrompt(id: String) {
        sp.edit().putStringSet("finish_prompts", finishPrompts().filter { it != id }.toSet()).apply()
    }

    var shelves: List<Shelf>
        get() = runCatching {
            JSONArray(sp.getString("shelves", "[]")).let { a ->
                (0 until a.length()).map { i ->
                    val o = a.getJSONObject(i)
                    Shelf(o.getString("i"), o.getString("n"), o.getJSONArray("b").let { b -> (0 until b.length()).map { b.getString(it) } })
                }
            }
        }.getOrDefault(emptyList())
        set(v) {
            val a = JSONArray()
            v.forEach { a.put(JSONObject().put("i", it.id).put("n", it.name).put("b", JSONArray(it.bookIds))) }
            sp.edit().putString("shelves", a.toString()).apply()
        }

    /** Mix 5.1 / surround files down to stereo (best for phone speakers and earbuds). */
    var downmixStereo: Boolean
        get() = sp.getBoolean("downmix", true)
        set(v) { sp.edit().putBoolean("downmix", v).apply() }

    /** Lets Dolby / EQ / spatial audio treat playback as media instead of speech. */
    var systemAudioEffects: Boolean
        get() = sp.getBoolean("audio_fx", true)
        set(v) { sp.edit().putBoolean("audio_fx", v).apply() }

    /** The person's Send-to-Kindle address (name_xxxx@kindle.com). Amazon only accepts mail from approved senders. */
    var kindleEmail: String
        get() = sp.getString("kindle_email", "") ?: ""
        set(v) { sp.edit().putString("kindle_email", v.trim()).apply() }

    /** Show the planned books and folder names for a finished torrent before anything is uploaded. */
    var reviewUploads: Boolean
        get() = sp.getBoolean("review_uploads", true)
        set(v) { sp.edit().putBoolean("review_uploads", v).apply() }

    /** Look up covers online for books without one. Sends only the book title to audiobookcovers.com. */
    var onlineCovers: Boolean
        get() = sp.getBoolean("online_covers", true)
        set(v) { sp.edit().putBoolean("online_covers", v).apply() }

    @Synchronized
    fun onlineCover(bookId: String): OnlineCover? {
        val raw = sp.getString("online_covers_map2", null) ?: return null
        return runCatching {
            val o = JSONObject(raw).optJSONObject(bookId) ?: return null
            val arr = o.getJSONArray("u")
            OnlineCover((0 until arr.length()).map { arr.getString(it) }, o.optInt("i", 0), o.optLong("t", 0L))
        }.getOrNull()
    }

    @Synchronized
    fun setOnlineCover(bookId: String, oc: OnlineCover) {
        val root = runCatching { JSONObject(sp.getString("online_covers_map2", null) ?: "{}") }.getOrDefault(JSONObject())
        val arr = JSONArray()
        oc.urls.forEach { arr.put(it) }
        root.put(bookId, JSONObject().put("u", arr).put("i", oc.index).put("t", oc.checkedAt))
        sp.edit().putString("online_covers_map2", root.toString()).apply()
    }

    // ---- cover chosen by the user (beats every automatic source) ----

    @Synchronized
    fun coverOverride(bookId: String): CoverChoice? {
        val raw = sp.getString("cover_override", null) ?: return null
        return runCatching {
            val o = JSONObject(raw).optJSONObject(bookId) ?: return null
            CoverChoice(o.getString("k"), o.optString("v"))
        }.getOrNull()
    }

    @Synchronized
    fun setCoverOverride(bookId: String, c: CoverChoice?) {
        val root = runCatching { JSONObject(sp.getString("cover_override", null) ?: "{}") }.getOrDefault(JSONObject())
        if (c == null) root.remove(bookId) else root.put(bookId, JSONObject().put("k", c.kind).put("v", c.value))
        sp.edit().putString("cover_override", root.toString()).apply()
    }

    // ---- per-book speed ----

    @Synchronized
    fun bookSpeed(bookId: String): Float? {
        val raw = sp.getString("speeds", null) ?: return null
        return runCatching { JSONObject(raw).optDouble(bookId, Double.NaN).takeIf { !it.isNaN() }?.toFloat() }.getOrNull()
    }

    @Synchronized
    fun setBookSpeed(bookId: String, s: Float) {
        val o = runCatching { JSONObject(sp.getString("speeds", null) ?: "{}") }.getOrDefault(JSONObject())
        o.put(bookId, s.toDouble())
        sp.edit().putString("speeds", o.toString()).apply()
    }

    /** Back up a little when you press play after a pause: more the longer you were away. */
    var smartRewind: Boolean
        get() = sp.getBoolean("smart_rewind", true)
        set(v) { sp.edit().putBoolean("smart_rewind", v).apply() }

    /** Fade the sound out over the last seconds before the sleep timer stops playback. */
    var sleepFade: Boolean
        get() = sp.getBoolean("sleep_fade", true)
        set(v) { sp.edit().putBoolean("sleep_fade", v).apply() }

    /** With a sleep timer armed or just finished, only a tap on the phone starts playback again (not an earbud press). */
    var sleepStrictResume: Boolean
        get() = sp.getBoolean("sleep_strict_resume", true)
        set(v) { sp.edit().putBoolean("sleep_strict_resume", v).apply() }

    /** The last few sleep timer events (set, extended, stopped playback), newest last, so you can tell what happened overnight. */
    var sleepNote: String?
        get() = sp.getString("sleep_note", null)
        set(v) { sp.edit().putString("sleep_note", v).apply() }

    /** Shaking the phone while the sleep timer is about to stop playback adds ten minutes. */
    var sleepShake: Boolean
        get() = sp.getBoolean("sleep_shake", true)
        set(v) { sp.edit().putBoolean("sleep_shake", v).apply() }

    /** When a book in a stack finishes, start the next unfinished one. */
    var autoNextBook: Boolean
        get() = sp.getBoolean("auto_next_book", true)
        set(v) { sp.edit().putBoolean("auto_next_book", v).apply() }

    var skipSilence: Boolean
        get() = sp.getBoolean("skip_silence", false)
        set(v) { sp.edit().putBoolean("skip_silence", v).apply() }

    /** Extra volume in decibels for quiet recordings: 0, 3, 6 or 9. */
    var boostDb: Int
        get() = sp.getInt("boost_db", 0)
        set(v) { sp.edit().putInt("boost_db", v).apply() }

    /** Which entry in a book's chapter list the person says is Chapter 1. Null = work it out from the names. */
    @Synchronized
    fun chapterStart(bookId: String): Int? {
        val raw = sp.getString("chapter_start", null) ?: return null
        return runCatching { JSONObject(raw).optInt(bookId, -1).takeIf { it >= 0 } }.getOrNull()
    }

    @Synchronized
    fun setChapterStart(bookId: String, index: Int?) {
        val o = runCatching { JSONObject(sp.getString("chapter_start", null) ?: "{}") }.getOrDefault(JSONObject())
        if (index == null) o.remove(bookId) else o.put(bookId, index)
        sp.edit().putString("chapter_start", o.toString()).apply()
    }

    // ---- library cache ----

    @Synchronized
    fun library(): List<Book> {
        val raw = sp.getString("library", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val fs = o.getJSONArray("files")
                Book(
                    o.getString("id"), o.getString("title"),
                    (0 until fs.length()).map { j ->
                        val f = fs.getJSONObject(j)
                        AudioFile(f.getString("id"), f.getString("name"), f.optLong("size"))
                    },
                    o.optString("cover").ifEmpty { null },
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveLibrary(books: List<Book>) {
        val arr = JSONArray()
        books.forEach { b ->
            val fs = JSONArray()
            b.files.forEach { f -> fs.put(JSONObject().put("id", f.id).put("name", f.name).put("size", f.size)) }
            val o = JSONObject().put("id", b.id).put("title", b.title).put("files", fs)
            b.coverId?.let { o.put("cover", it) }
            arr.put(o)
        }
        sp.edit().putString("library", arr.toString()).apply()
    }

    // ---- file durations, learned the first time each file plays ----

    @Synchronized
    private fun durMap(): MutableMap<String, Long> {
        durations?.let { return it }
        val m = mutableMapOf<String, Long>()
        runCatching {
            val o = JSONObject(sp.getString("durations", null) ?: "{}")
            o.keys().forEach { m[it] = o.getLong(it) }
        }
        durations = m
        return m
    }

    @Synchronized
    fun duration(fileId: String): Long? = durMap()[fileId]

    @Synchronized
    fun setDuration(fileId: String, ms: Long) {
        val m = durMap()
        val old = m[fileId]
        if (old != null && kotlin.math.abs(old - ms) < 1_000) return
        m[fileId] = ms
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, v) }
        sp.edit().putString("durations", o.toString()).apply()
    }

    // ---- chapters read from m4b metadata. Absent = not scanned yet; empty = scanned, none found. ----

    @Synchronized
    private fun chapterMap(): MutableMap<String, List<Chapter>> {
        chapterCache?.let { return it }
        val m = mutableMapOf<String, List<Chapter>>()
        runCatching {
            val o = JSONObject(sp.getString("chapters", null) ?: "{}")
            o.keys().forEach { k ->
                val arr = o.getJSONArray(k)
                m[k] = (0 until arr.length()).map { i ->
                    val c = arr.getJSONArray(i)
                    Chapter(c.getLong(0), c.getString(1))
                }
            }
        }
        chapterCache = m
        return m
    }

    @Synchronized
    fun chapters(fileId: String): List<Chapter>? = chapterMap()[fileId]

    @Synchronized
    fun setChapters(fileId: String, list: List<Chapter>) {
        val m = chapterMap()
        m[fileId] = list
        val o = JSONObject()
        m.forEach { (k, v) ->
            val arr = JSONArray()
            v.forEach { arr.put(JSONArray().put(it.startMs).put(it.title)) }
            o.put(k, arr)
        }
        sp.edit().putString("chapters", o.toString()).apply()
    }

    /** Index of the chapter containing posMs. */
    fun chapterAt(chapters: List<Chapter>, posMs: Long): Int {
        var idx = 0
        for (i in chapters.indices) if (chapters[i].startMs <= posMs) idx = i
        return idx
    }

    /**
     * Whole-book progress. Files whose length is unknown are estimated from the bitrate of files we
     * have already heard, so the number firms up as you listen.
     */
    fun bookStats(book: Book, fileIndex: Int, posMs: Long, curDurMs: Long?): BookStats {
        val files = book.files
        if (files.isEmpty()) return BookStats(0f, null)
        val idx = fileIndex.coerceIn(0, files.lastIndex)
        fun known(i: Int): Long? = if (i == idx && curDurMs != null && curDurMs > 0) curDurMs else duration(files[i].id)

        var knownBytes = 0L
        var knownMs = 0L
        for (i in files.indices) {
            val d = known(i) ?: continue
            knownBytes += files[i].size
            knownMs += d
        }
        val bytesPerMs = if (knownMs > 0 && knownBytes > 0) knownBytes.toDouble() / knownMs else null
        fun est(i: Int): Long? = known(i) ?: bytesPerMs?.let { (files[i].size / it).toLong() }

        val ests = files.indices.map { est(it) }
        if (ests.any { it == null }) {
            return BookStats(idx.toFloat() / files.size, null)
        }
        val exact = files.indices.all { known(it) != null }
        val total = ests.sumOf { it!! }
        if (total <= 0) return BookStats(0f, null)
        val before = (0 until idx).sumOf { ests[it]!! }
        val elapsed = (before + posMs).coerceIn(0L, total)
        return BookStats(elapsed.toFloat() / total, total - elapsed, exact)
    }

    // ---- listening progress ----

    @Synchronized
    fun progress(): Map<String, Progress> {
        val raw = sp.getString("progress", null) ?: return emptyMap()
        return runCatching { parseProgress(JSONArray(raw)) }.getOrDefault(emptyMap())
    }

    @Synchronized
    fun saveProgress(p: Progress) {
        writeProgress(progress() + (p.bookId to p))
    }

    // ---- bookmarks (deletes are tombstones so they sync) ----

    @Synchronized
    fun allBookmarks(): List<Bookmark> {
        val raw = sp.getString("bookmarks", null) ?: return emptyList()
        return runCatching { parseBookmarks(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    @Synchronized
    fun addBookmark(b: Bookmark) {
        writeBookmarks(allBookmarks() + b)
    }

    @Synchronized
    fun deleteBookmark(id: String) {
        writeBookmarks(allBookmarks().map { if (it.id == id) it.copy(deleted = true) else it })
    }

    // ---- hidden books (per Google account, since each account has its own sync file) ----

    @Synchronized
    fun hiddenFlags(): List<HiddenFlag> {
        val raw = sp.getString("hidden", null) ?: return emptyList()
        return runCatching { parseHidden(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    @Synchronized
    fun hiddenIds(): Set<String> = hiddenFlags().filter { it.hidden }.map { it.bookId }.toSet()

    @Synchronized
    fun setHidden(ids: Collection<String>, hidden: Boolean) {
        val now = System.currentTimeMillis()
        val m = hiddenFlags().associateBy { it.bookId }.toMutableMap()
        ids.forEach { m[it] = HiddenFlag(it, hidden, now) }
        writeHidden(m.values.sortedBy { it.bookId })
    }

    // ---- offline pins ----

    @Synchronized
    fun pinned(): Set<String> = sp.getStringSet("pinned", emptySet())?.toSet() ?: emptySet()

    @Synchronized
    fun setPinned(bookId: String, on: Boolean) {
        val s = pinned().toMutableSet()
        if (on) s += bookId else s -= bookId
        sp.edit().putStringSet("pinned", s).apply()
    }

    // ---- sync ----

    @Synchronized
    fun snapshot(): SyncData = SyncData(progress(), allBookmarks().sortedBy { it.id }, hiddenFlags().sortedBy { it.bookId })

    /** Newest progress per book wins; bookmarks are unioned and a delete on either side sticks. */
    @Synchronized
    fun mergeSync(remote: SyncData): SyncData {
        val prog = progress().toMutableMap()
        for ((k, r) in remote.progress) {
            val l = prog[k]
            if (l == null || r.updatedAt > l.updatedAt) prog[k] = r
        }
        val marks = allBookmarks().associateBy { it.id }.toMutableMap()
        for (r in remote.bookmarks) {
            val l = marks[r.id]
            marks[r.id] = if (l == null) r else l.copy(deleted = l.deleted || r.deleted)
        }
        val sorted = marks.values.sortedBy { it.id }
        val hid = hiddenFlags().associateBy { it.bookId }.toMutableMap()
        for (r in remote.hidden) {
            val l = hid[r.bookId]
            if (l == null || r.updatedAt > l.updatedAt) hid[r.bookId] = r
        }
        val hidSorted = hid.values.sortedBy { it.bookId }
        writeProgress(prog)
        writeBookmarks(sorted)
        writeHidden(hidSorted)
        return SyncData(prog, sorted, hidSorted)
    }

    private fun writeProgress(m: Map<String, Progress>) {
        val arr = JSONArray()
        m.values.forEach { arr.put(it.toJson()) }
        sp.edit().putString("progress", arr.toString()).apply()
    }

    private fun writeHidden(l: List<HiddenFlag>) {
        val arr = JSONArray()
        l.forEach { arr.put(it.toJson()) }
        sp.edit().putString("hidden", arr.toString()).apply()
    }

    fun parseHidden(arr: JSONArray): List<HiddenFlag> =
        (0 until arr.length()).map { HiddenFlag.fromJson(arr.getJSONObject(it)) }

    private fun writeBookmarks(l: List<Bookmark>) {
        val arr = JSONArray()
        l.forEach { arr.put(it.toJson()) }
        sp.edit().putString("bookmarks", arr.toString()).apply()
    }

    fun parseProgress(arr: JSONArray): Map<String, Progress> =
        (0 until arr.length()).map { Progress.fromJson(arr.getJSONObject(it)) }.associateBy { it.bookId }

    fun parseBookmarks(arr: JSONArray): List<Bookmark> =
        (0 until arr.length()).map { Bookmark.fromJson(arr.getJSONObject(it)) }
}
