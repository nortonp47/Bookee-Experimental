package com.claybird.driveshelf

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

object Library {
    private val EXT = setOf("mp3", "m4a", "m4b", "aac", "ogg", "opus", "flac", "wav", "wma")

    private fun isAudio(i: DriveItem) =
        !i.isFolder && (i.mimeType.startsWith("audio/") || i.name.substringAfterLast('.', "").lowercase() in EXT)

    /** Prefer files named cover/folder/front/album (newest first, so a re-saved cover wins); otherwise the first image by name. */
    private fun pickCover(images: List<DriveItem>): String? {
        if (images.isEmpty()) return null
        val pref = listOf("cover", "folder", "front", "album")
        fun rank(i: DriveItem) = pref.indexOfFirst { i.name.lowercase().contains(it) }.let { if (it < 0) 99 else it }
        val named = images.filter { rank(it) < 99 }
        if (named.isNotEmpty()) {
            val best = named.minOf { rank(it) }
            return named.filter { rank(it) == best }.maxWithOrNull(compareBy<DriveItem> { it.modified }.thenBy { it.name })?.id
        }
        return images.minByOrNull { it.name.lowercase() }?.id
    }

    /** "Chapter 2" sorts before "Chapter 10". */
    private val natural = Comparator<String> { a, b ->
        val ra = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
        val rb = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
        for (k in 0 until minOf(ra.size, rb.size)) {
            val x = ra[k]; val y = rb[k]
            val c = if (x[0].isDigit() && y[0].isDigit())
                x.toBigInteger().compareTo(y.toBigInteger()).takeIf { it != 0 } ?: x.length.compareTo(y.length)
            else x.compareTo(y)
            if (c != 0) return@Comparator c
        }
        ra.size.compareTo(rb.size)
    }

    /**
     * Rules: a loose audio file directly in the chosen root is its own book (single m4b/mp3).
     * Any folder that contains audio files is one book, its files played in natural name order.
     * Folders are searched up to 4 levels deep, so Author/Series/Book layouts work.
     */
    /** Ebooks found by the most recent scan (same walk, no extra Drive calls). */
    @Volatile
    var lastEbooks: List<Ebook> = emptyList()

    suspend fun scan(rootId: String, rootName: String): List<Book> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Book>()
        val ebooks = mutableListOf<Ebook>()
        DriveApi.shortcutsSeen = 0
        DriveApi.shortcutsBroken = 0
        fun walk(id: String, name: String, depth: Int) {
            val kids = DriveApi.listChildren(id)
            val allImages = kids.filter { !it.isFolder && it.mimeType.startsWith("image/") }
            for (k in kids) {
                if (k.isFolder || !EbookStore.looksLikeBook(k.name, k.size)) continue
                val fmt = EbookStore.formatOf(k.name) ?: continue
                val base = k.name.substringBeforeLast('.')
                ebooks += Ebook(k.id, k.name, k.size, fmt, allImages.firstOrNull { it.name.substringBeforeLast('.').equals(base, ignoreCase = true) }?.id, folderId = id)
            }
            val audio = kids.filter(::isAudio).sortedWith { a, b -> natural.compare(a.name, b.name) }
            val images = kids.filter { !it.isFolder && it.mimeType.startsWith("image/") }
            if (depth == 0) {
                audio.forEach { f ->
                    val base = f.name.substringBeforeLast('.')
                    // A loose file's cover is an image in the same folder with the same base name.
                    val cover = images.firstOrNull { it.name.substringBeforeLast('.').equals(base, ignoreCase = true) }
                    out += Book(f.id, base, listOf(AudioFile(f.id, f.name, f.size)), cover?.id)
                }
            } else if (audio.isNotEmpty()) {
                out += Book(id, name, audio.map { AudioFile(it.id, it.name, it.size) }, pickCover(images))
            }
            if (depth < 4) {
                kids.filter { it.isFolder }.sortedBy { it.name.lowercase() }.forEach { walk(it.id, it.name, depth + 1) }
            }
        }
        walk(rootId, rootName, 0)
        if (DriveApi.shortcutsSeen > 0 || DriveApi.shortcutsBroken > 0) {
            val bad = DriveApi.shortcutsBroken
            withContext(Dispatchers.Main) {
                AppModel.setMessage(
                    "Followed ${DriveApi.shortcutsSeen - bad} Drive shortcut(s)" +
                        if (bad > 0) "; $bad could not be opened by this Google account (share the original with it)." else "."
                )
            }
        }
        lastEbooks = ebooks.sortedBy { it.fileTitle.lowercase() }
        out.sortedBy { it.title.lowercase() }
    }
}

/** Pull remote progress, keep the newest per book, push back if we had anything newer. */
object Sync {
    private val lock = Mutex()

    suspend fun run(): Result<Unit> = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) return@withContext Result.success(Unit)
        try {
            runCatching {
                val remote = DriveApi.readSync()
                val merged = Store.mergeSync(remote)
                if (merged != remote) DriveApi.writeSync(merged)
            }
        } finally {
            lock.unlock()
        }
    }
}
