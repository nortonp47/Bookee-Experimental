package com.claybird.driveshelf

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class DriveImportResult(
    val driveFileId: String,
    val bookFolderId: String,
    val localFileDeleted: Boolean,
)

/**
 * Moves a completed download into Bookee's Drive library.
 *
 * The book title determines the folder. Existing folders are reused regardless of whether
 * they already contain audiobook parts, an ebook, or both. The local file is deleted only
 * after Drive confirms the uploaded object has the exact expected byte count.
 */
object DriveLibraryImporter {
    suspend fun uploadAndCleanup(
        rootFolderId: String,
        bookTitle: String,
        localFile: File,
    ): DriveImportResult = withContext(Dispatchers.IO) {
        require(bookTitle.isNotBlank()) { "A book title is required." }
        require(localFile.isFile && localFile.length() > 0L) { "The completed download is missing or empty." }

        val expectedSize = localFile.length()
        val bookFolder = DriveApi.findOrCreateBookFolder(rootFolderId, bookTitle)
        val mime = mimeType(localFile.name)
        val uploadedId = DriveApi.uploadLocalFile(bookFolder.id, localFile, mime)

        if (!DriveApi.verifyUploadedFile(uploadedId, expectedSize)) {
            throw IllegalStateException("Drive upload could not be verified. The local download was kept.")
        }

        // Never delete the only copy if filesystem cleanup itself fails.
        val deleted = localFile.delete()
        DriveImportResult(uploadedId, bookFolder.id, deleted)
    }

    private fun mimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "epub" -> "application/epub+zip"
        "pdf" -> "application/pdf"
        "mobi", "azw", "azw3", "prc" -> "application/octet-stream"
        "mp3" -> "audio/mpeg"
        "m4a", "m4b" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg", "oga" -> "audio/ogg"
        "opus" -> "audio/opus"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "wma" -> "audio/x-ms-wma"
        "fb2" -> "application/x-fictionbook+xml"
        "cbz" -> "application/vnd.comicbook+zip"
        "cbr" -> "application/vnd.comicbook-rar"
        "txt" -> "text/plain"
        else -> "application/octet-stream"
    }
}
