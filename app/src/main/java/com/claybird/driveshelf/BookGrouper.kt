package com.claybird.driveshelf

import java.io.File
import java.util.Locale

/** One book to create in Drive: the folder name, and the local files that belong in it. */
class CoverPick(val url: String?, val bytes: ByteArray?, val auto: Boolean = false)

data class PlannedBook(val title: String, val files: List<File>, val author: String = "", val cover: CoverPick? = null)

/**
 * Works out which downloaded files belong together, so a torrent holding many books is filed as many books.
 *
 * Rules, in order of how much they are trusted:
 *  1. A folder in the torrent is a book (folders named "CD 1", "Disc 2", "Audio"... are just parts of their parent).
 *  2. Files in one folder that are numbered parts of one title ("Dune 01.mp3", "Dune 02.mp3", "Part 3", "Track 04",
 *     "(3 of 40)", or a track list like "01 - Intro.mp3") go in one folder.
 *  3. Files with different titles each get their own folder.
 *  4. Whole-book-sized files (over about 150 MB) are never treated as parts of each other, so "Saga 1.m4b" and
 *     "Saga 2.m4b" become two books, not one.
 *  5. An ebook with the same title as an audiobook joins that audiobook's folder.
 * A torrent that turns out to be a single book keeps its torrent name as the folder name.
 */
object BookGrouper {
    private val AUDIO = setOf("m4b", "mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "wma")

    /** Parts of one book are small; whole books are not. */
    private const val WHOLE_BOOK_BYTES = 150L * 1024 * 1024

    private val GENERIC_DIR = Regex("(?i)^((cd|disc|disk|part|pt)\\s*[-_.]?\\s*0*\\d{1,3}|audio|mp3|m4b|flac|opus|aac|audiobook|files?)$")
    private val BRACKETS = Regex("\\[[^\\]]*\\]|\\{[^}]*\\}|\\([^)]*\\)")
    private val JUNK = Regex("(?i)unabridged|abridged|audiobook|\\bmp3\\b|\\bm4b\\b|\\bm4a\\b|opus|\\baac\\b|flac|kbps|encode|\\d+(\\.\\d)?\\s*ch\\b|bitrate|narrat|read by|retail|\\bepub\\b|\\bpdf\\b|\\bmobi\\b|\\b\\d{2,3}k\\b")
    private val SPACES = Regex("\\s+")
    private val OF = Regex("(?i)\\(?\\b0*\\d{1,3}\\s*(of|/)\\s*0*\\d{1,3}\\b\\)?")
    private val PART_WORD = Regex("(?i)\\b(part|pt|chapter|ch|track|disc|disk|cd|section)[\\s._-]*0*\\d{1,3}\\b")
    private val LEADING = Regex("^\\s*\\(?0*\\d{1,3}\\)?[\\s._)\\-\\u2013\\u2014]+(?=\\S)")
    private val TRAILING = Regex("(?<=\\S)[\\s._(\\-\\u2013\\u2014#]+0*\\d{1,3}\\)?\\s*$")
    private val EDGE = charArrayOf(' ', '-', '–', '—', '.', ',', '_', ':')

    /** A file name made readable: underscores to spaces, encoding tags like "[Opus 5.1ch Encode]" dropped. */
    fun cleanTitle(raw: String): String {
        var s = raw.trim()
        s = if (' ' in s) s.replace('_', ' ') else s.replace('_', ' ').replace('.', ' ')
        s = BRACKETS.replace(s) { m -> if (JUNK.containsMatchIn(m.value)) "" else m.value }
        s = SPACES.replace(s, " ").trim(*EDGE)
        return s.ifBlank { raw.trim() }
    }

    private val DIGITS = Regex("\\d+")

    /**
     * Name with every number replaced by "#" except the last one, which is the part index: "HP1-0042" and "HP1-7" both
     * give "HP1-#", while "HP2-0042" gives "HP2-#". Files that match are one sequence, whatever the digit count,
     * padding or separator, so nothing depends on guessing a numbering format.
     */
    private fun sequenceKey(title: String): String {
        val runs = DIGITS.findAll(title).toList()
        if (runs.isEmpty()) return title.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        val last = runs.last()
        val shaped = title.substring(0, last.range.first) + "#" + title.substring(last.range.last + 1)
        return shaped.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() || it == '#' }
    }

    private class Info(val base: String, val key: String, val numbered: Boolean, val lead: Boolean, val gkey: String)

    /** The title with any part numbering removed, plus what kind of numbering it had. */
    private fun info(stem: String): Info {
        var s = cleanTitle(stem)
        var numbered = false
        var lead = false
        val a = OF.replace(s, " ")
        if (a != s) { numbered = true; s = a }
        val b = PART_WORD.replace(s, " ")
        if (b != s) { numbered = true; s = b }
        val c = LEADING.replace(s, "")
        if (c != s && c.isNotBlank()) { numbered = true; lead = true; s = c }
        val d = TRAILING.replace(s, "")
        if (d != s && d.isNotBlank()) { numbered = true; s = d }
        s = SPACES.replace(s, " ").trim(*EDGE)
        val key = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        // Names the rules above found no numbering in may still be a sequence ("HP1-1001", "Saga#12"): compare the shapes.
        val gkey = if (numbered) key else sequenceKey(cleanTitle(stem))
        return Info(s, key, numbered, lead, gkey)
    }

    private fun plainKey(name: String) = cleanTitle(name).lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun keyOf(title: String) = info(title).key.ifEmpty { title.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() } }

    fun plan(
        root: File, files: List<File>, torrentName: String, tags: Map<File, FileTags> = emptyMap(),
        sizeOf: (File) -> Long = { it.length() }, renameSingle: Boolean = true,
    ): List<PlannedBook> {
        if (files.isEmpty()) return emptyList()

        // The folder that owns each file; "CD 1"-style folders count as their parent.
        fun unitDir(f: File): String {
            val rel = runCatching { f.relativeTo(root).parentFile?.path.orEmpty() }.getOrDefault("")
            val parts = rel.split(File.separatorChar).filter { it.isNotEmpty() }.toMutableList()
            while (parts.isNotEmpty() && GENERIC_DIR.matches(parts[parts.lastIndex])) parts.removeAt(parts.lastIndex)
            return parts.joinToString("/")
        }

        val byDir = LinkedHashMap<String, MutableList<File>>()
        files.sortedBy { it.path.lowercase(Locale.ROOT) }.forEach { byDir.getOrPut(unitDir(it)) { mutableListOf() }.add(it) }

        val planned = mutableListOf<PlannedBook>()
        byDir.forEach { (dir, list) -> planned += planFolder(dir, list, torrentName, tags, sizeOf) }

        // Same title from two folders (or two passes) is one book.
        val merged = LinkedHashMap<String, PlannedBook>()
        planned.forEach { b ->
            val k = b.title.lowercase(Locale.ROOT)
            val old = merged[k]
            merged[k] = if (old == null) b else PlannedBook(old.title, old.files + b.files, old.author.ifBlank { b.author })
        }
        val result = merged.values.toList()
        // One book in the whole torrent: keep the torrent's own name, as before.
        return if (result.size == 1 && renameSingle) listOf(PlannedBook(cleanTitle(torrentName), result[0].files, result[0].author)) else result
    }

    private val GENERIC_ALBUM = setOf("audiobook", "audiobooks", "unknown", "unknown album", "audio", "untitled", "album", "book", "track")

    /** The author most files agree on. */
    private fun authorOf(files: List<File>, tags: Map<File, FileTags>): String =
        files.mapNotNull { tags[it]?.author?.takeIf { a -> a.isNotBlank() } }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()

    private fun planFolder(dir: String, files: List<File>, torrentName: String, tags: Map<File, FileTags>, sizeOf: (File) -> Long): List<PlannedBook> {
        val folderTitle = if (dir.isEmpty()) cleanTitle(torrentName) else cleanTitle(dir.substringAfterLast('/'))
        val audio = files.filter { it.extension.lowercase(Locale.ROOT) in AUDIO }
        val other = files.filter { it.extension.lowercase(Locale.ROOT) !in AUDIO }
        val books = mutableListOf<PlannedBook>()

        if (audio.isNotEmpty()) {
            // Embedded tags beat file names: when every file names an album and there are several, each album is a book.
            val albums = audio.map { tags[it]?.album?.trim().orEmpty() }
            val albumKeys = albums.map { a -> a.lowercase(Locale.ROOT).filter { c -> c.isLetterOrDigit() } }
            if (albums.none { it.isEmpty() || it.lowercase(Locale.ROOT) in GENERIC_ALBUM } && albumKeys.toSet().size >= 2) {
                audio.indices.groupBy { albumKeys[it] }.values.forEach { idx ->
                    val group = idx.map { audio[it] }
                    books += PlannedBook(cleanTitle(albums[idx.first()]), group, authorOf(group, tags))
                }
                return finishFolder(dir, torrentName, other, audio, books)
            }
            val infos = audio.map { it to info(it.nameWithoutExtension) }
            val keys = infos.map { it.second.gkey }.toSet()
            val wholeBooks = audio.count { sizeOf(it) >= WHOLE_BOOK_BYTES } * 2 > audio.size
            val trackList = infos.count { it.second.lead } * 5 >= infos.size * 4
            val oneBook = audio.size == 1 || (!wholeBooks && (keys.size == 1 || trackList))
            if (oneBook) {
                books += PlannedBook(folderTitle, audio, authorOf(audio, tags))
            } else {
                // Group by title; a group of one, or of whole books, keeps each file's own name.
                infos.groupBy { it.second.gkey }.values.forEach { group ->
                    if (group.size >= 2 && !wholeBooks) {
                        val first = group.first().second
                        val base = (if (first.numbered) first.base else DIGITS.replace(first.base, " ").let { SPACES.replace(it, " ").trim(*EDGE) }).ifBlank { folderTitle }
                        books += PlannedBook(base, group.map { it.first }, authorOf(group.map { it.first }, tags))
                    } else {
                        group.forEach { (f, _) -> books += PlannedBook(cleanTitle(f.nameWithoutExtension), listOf(f), authorOf(listOf(f), tags)) }
                    }
                }
            }
        }

        return finishFolder(dir, torrentName, other, audio, books)
    }

    /** Ebooks: join the audiobook with the same title, or the only audiobook here, else stand on their own. */
    private fun finishFolder(dir: String, torrentName: String, other: List<File>, audio: List<File>, books: MutableList<PlannedBook>): List<PlannedBook> {
        if (other.isNotEmpty()) {
            val own = mutableListOf<PlannedBook>()
            // Every ebook is its own book ("Series 1", "Series 2" are different books, not parts); only the same title in
            // several formats (epub + mobi + pdf) is grouped.
            other.groupBy { plainKey(it.nameWithoutExtension) }.values.forEach { group ->
                val stem = group.first().nameWithoutExtension
                val pk = plainKey(stem)
                val i = books.indexOfFirst { plainKey(it.title) == pk || (!info(stem).numbered && keyOf(it.title) == keyOf(stem)) }
                when {
                    i >= 0 -> books[i] = books[i].copy(files = books[i].files + group)
                    books.size == 1 && audio.isNotEmpty() -> books[0] = books[0].copy(files = books[0].files + group)
                    else -> own += PlannedBook(
                        if (other.size == group.size && audio.isEmpty() && dir.isEmpty()) cleanTitle(torrentName)
                        else cleanTitle(group.first().nameWithoutExtension),
                        group,
                    )
                }
            }
            books += own
        }
        return books
    }
}
