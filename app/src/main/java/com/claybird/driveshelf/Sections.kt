package com.claybird.driveshelf

/** One place you can jump to in a book: a chapter inside a file, or a whole file when it has no chapters of its own. */
data class ChapterEntry(val fileIndex: Int, val startMs: Long, val title: String)

/**
 * Builds one chapter list for the whole book and names its entries.
 *
 * Files often start with an intro, acknowledgements or a prologue, so "the first entry" is not Chapter 1.
 * Entries with a real name keep it. Entries with no name (or just "Track 3") are numbered as chapters
 * starting after any front matter named in the list, and the person can say which entry is Chapter 1.
 */
object Sections {
    private val FRONT = Regex(
        "(?i)\\b(intro|introduction|acknowledg\\w*|foreword|preface|prologue|dedication|epigraph|opening credits|credits|copyright|title page|" +
            "table of contents|contents|about the (author|book)|also by|cast of characters|dramatis personae|author'?s note|translator'?s note|preamble)\\b",
    )
    private val BACK = Regex("(?i)\\b(epilogue|afterword|acknowledg\\w*|end credits|closing credits|about the (author|narrator)|also by|credits|bonus|preview|excerpt|sample)\\b")
    private val EXPLICIT = Regex("(?i)^(?:chapter|ch\\.?)\\s*0*(\\d{1,4})\\s*$")
    private val GENERIC = Regex("(?i)^(?:track|file|part|section|chapter|ch\\.?|disc|cd)?\\s*[-_.:]?\\s*0*\\d{0,4}\\s*$")
    private val LEAD_NUM = Regex("^\\s*\\d{1,4}\\s*[-_.:)]*\\s+")

    private fun titleFromFile(name: String): String {
        val base = name.substringBeforeLast('.').trim()
        val rest = base.replace(LEAD_NUM, "").trim()
        return rest.ifBlank { base }
    }

    fun of(book: Book): List<ChapterEntry> {
        val out = mutableListOf<ChapterEntry>()
        book.files.forEachIndexed { i, f ->
            val chs = Store.chapters(f.id)
            if (chs != null && chs.size >= 2) chs.forEach { out += ChapterEntry(i, it.startMs, it.title.trim()) }
            else out += ChapterEntry(i, 0L, titleFromFile(f.name))
        }
        return out
    }

    private fun generic(title: String) = title.isBlank() || GENERIC.matches(title.trim())

    /** Display names, in the same order as [sections]. */
    fun labels(bookId: String, sections: List<ChapterEntry>): List<String> {
        val manual = Store.chapterStart(bookId)?.takeIf { it in sections.indices }
        if (manual != null) return manualLabels(sections, manual)
        var anchor = 0
        while (anchor < sections.size && !generic(sections[anchor].title) && FRONT.containsMatchIn(sections[anchor].title)) anchor++
        var n = 0
        return sections.mapIndexed { i, s ->
            val t = s.title.trim()
            val explicit = EXPLICIT.find(t)
            when {
                explicit != null -> "Chapter ${explicit.groupValues[1]}"
                !generic(t) -> t
                i < anchor -> t.ifBlank { "Front matter" }
                else -> "Chapter ${++n}"
            }
        }
    }

    private fun manualLabels(sections: List<ChapterEntry>, first: Int): List<String> {
        var front = 0
        var n = 0
        return sections.mapIndexed { i, s ->
            val t = s.title.trim()
            val named = !generic(t) && !EXPLICIT.matches(t)
            when {
                i < first -> if (named) t else "Front matter ${++front}"
                named && BACK.containsMatchIn(t) -> t
                named -> "Chapter ${++n}: $t"
                else -> "Chapter ${++n}"
            }
        }
    }

    /** Index of the entry being played. */
    fun indexAt(sections: List<ChapterEntry>, fileIndex: Int, posMs: Long): Int {
        var idx = sections.indexOfFirst { it.fileIndex == fileIndex }.takeIf { it >= 0 } ?: return 0
        for (i in sections.indices) if (sections[i].fileIndex == fileIndex && sections[i].startMs <= posMs) idx = i
        return idx
    }
}
