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

data class DriveBatchImportResult(
    val uploadedCount: Int,
    val bookFolderId: String,
    val localFilesDeleted: Int,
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

    /**
     * Upload every part of a multi-file book into one Drive folder. Nothing is deleted
     * until all remote objects have been confirmed with the expected byte count.
     */
    suspend fun uploadBatchAndCleanup(
        rootFolderId: String,
        bookTitle: String,
        localFiles: List<File>,
        cleanupDirectory: File? = null,
    ): DriveBatchImportResult = withContext(Dispatchers.IO) {
        require(bookTitle.isNotBlank()) { "A book title is required." }
        require(localFiles.isNotEmpty()) { "No book files were found to upload." }
        require(localFiles.all { it.isFile && it.length() > 0L }) {
            "One or more book files are missing or empty. Local data was retained."
        }

        val folder = DriveApi.findOrCreateBookFolder(rootFolderId, bookTitle)
        val verifiedFiles = mutableListOf<File>()
        localFiles.forEach { file ->
            val expectedSize = file.length()
            val id = DriveApi.uploadLocalFile(folder.id, file, mimeType(file.name))
            if (!DriveApi.verifyUploadedFile(id, expectedSize)) {
                throw IllegalStateException("Drive could not verify ${file.name}. Local data was retained.")
            }
            verifiedFiles += file
        }

        var deleted = 0
        verifiedFiles.forEach { if (it.delete()) deleted++ }
        if (deleted != verifiedFiles.size) {
            throw IllegalStateException("Drive copies are verified, but some local files could not be deleted. Torrent data was retained.")
        }
        if (cleanupDirectory?.exists() == true && !cleanupDirectory.deleteRecursively()) {
            throw IllegalStateException("Drive copies are verified, but temporary torrent metadata could not be fully removed.")
        }
        DriveBatchImportResult(verifiedFiles.size, folder.id, deleted)
    }

    fun isSupportedBookFile(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        return file.extension.lowercase(Locale.ROOT) in setOf(
            "m4b", "mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "wma",
            "epub", "pdf", "mobi", "azw", "azw3", "prc", "fb2", "cbz", "cbr", "txt"
        )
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
