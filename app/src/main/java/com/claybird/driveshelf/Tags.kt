package com.claybird.driveshelf

import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What a file says about itself (ID3 / MP4 tags). The strongest evidence of which book a file belongs to. */
data class FileTags(val album: String, val author: String, val title: String)

object Tags {
    fun read(f: File): FileTags? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.path)
            fun get(k: Int) = runCatching { r.extractMetadata(k) }.getOrNull()?.trim().orEmpty()
            // Album artist / author / writer usually name the author; plain "artist" is often the narrator, so it comes last.
            val author = listOf(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST, MediaMetadataRetriever.METADATA_KEY_AUTHOR,
                MediaMetadataRetriever.METADATA_KEY_WRITER, MediaMetadataRetriever.METADATA_KEY_ARTIST)
                .map(::get).firstOrNull { it.isNotEmpty() }.orEmpty()
            FileTags(get(MediaMetadataRetriever.METADATA_KEY_ALBUM), author, get(MediaMetadataRetriever.METADATA_KEY_TITLE))
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    suspend fun readAll(files: List<File>): Map<File, FileTags> = withContext(Dispatchers.IO) {
        files.mapNotNull { f -> read(f)?.let { f to it } }.toMap()
    }
}
