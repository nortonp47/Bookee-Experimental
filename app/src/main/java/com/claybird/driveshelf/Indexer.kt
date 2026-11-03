package com.claybird.driveshelf

import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Request
import java.io.IOException

/** Ranged reads against Drive. Refuses to run if the server ignores Range, so it can never pull a whole file. */
class DriveRangeReader(private val fileId: String, private val total: Long) : Mp4Meta.Reader {
    override fun size() = total

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset >= total || length <= 0) return ByteArray(0)
        val end = minOf(total - 1, offset + length - 1)
        val req = Request.Builder().url(DriveApi.mediaUrl(fileId)).header("Range", "bytes=$offset-$end").build()
        DriveApi.client.newCall(req).execute().use { r ->
            if (r.code != 206) throw IOException("Range not honoured (${r.code})")
            return r.body?.bytes() ?: ByteArray(0)
        }
    }
}

/** Lets Android's own metadata reader (MP3, OGG, FLAC...) probe a Drive file through ranged reads. */
private class DriveMediaSource(private val reader: DriveRangeReader, private val total: Long) : MediaDataSource() {
    private var blockStart = -1L
    private var block = ByteArray(0)

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= total) return -1
        if (position < blockStart || position >= blockStart + block.size) {
            blockStart = position
            block = reader.read(position, 256 * 1024)
            if (block.isEmpty()) return -1
        }
        val n = minOf(size, (blockStart + block.size - position).toInt())
        System.arraycopy(block, (position - blockStart).toInt(), buffer, offset, n)
        return n
    }

    override fun getSize() = total

    override fun close() {}
}

/**
 * Learns every file's exact length (and each m4b's chapters) in the background so time-left is exact
 * before you ever press play. Costs a few small ranged reads per file; nothing is downloaded.
 */
object Indexer {
    private val MP4_EXT = setOf("m4b", "m4a", "mp4", "m4p")
    private val gate = Semaphore(3)

    private fun isMp4(f: AudioFile) = f.name.substringAfterLast('.', "").lowercase() in MP4_EXT

    /** Books you are partway through are indexed first. */
    suspend fun run(books: List<Book>, onFileDone: () -> Unit) = coroutineScope {
        val todo = books.flatMap { it.files }.filter {
            it.size > 0 && (Store.duration(it.id) == null || (isMp4(it) && Store.chapters(it.id) == null))
        }
        todo.map { f ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    runCatching { indexFile(f) }
                    onFileDone()
                }
            }
        }.awaitAll()
    }

    private fun indexFile(f: AudioFile) {
        val reader = DriveRangeReader(f.id, f.size)
        if (isMp4(f)) {
            val r = Mp4Meta.parse(reader)
            if (r.durationMs > 0) Store.setDuration(f.id, r.durationMs)
            // One chapter is no navigation; store an empty list so we know it was scanned.
            val chapters = if (r.chapters.size >= 2) r.chapters.map { Chapter(it.startMs, it.title) } else emptyList()
            Store.setChapters(f.id, chapters)
        } else {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(DriveMediaSource(reader, f.size))
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?.takeIf { it > 0 }?.let { Store.setDuration(f.id, it) }
            } finally {
                mmr.release()
            }
        }
    }
}
