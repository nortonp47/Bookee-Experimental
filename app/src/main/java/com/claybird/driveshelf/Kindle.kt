package com.claybird.driveshelf

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Hands an ebook to the person's mail or Kindle app, addressed to their Send-to-Kindle email when they have set one. */
object Kindle {
    /** Formats Amazon accepts by email. Others (MOBI, CBZ...) are refused or converted badly, so the person is told. */
    private val SUPPORTED = setOf("epub", "pdf", "docx", "doc", "txt", "rtf", "html", "htm")

    fun supported(format: String) = format.lowercase() in SUPPORTED

    private fun mime(format: String) = when (format.lowercase()) {
        "epub" -> "application/epub+zip"
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "txt" -> "text/plain"
        "html", "htm" -> "text/html"
        else -> "application/octet-stream"
    }

    /** Returns an error message, or null when the share sheet was opened. */
    suspend fun send(ctx: Context, book: Ebook, title: String): String? {
        if (!supported(book.format)) return "Amazon can't take .${book.format} files by email. EPUB and PDF work."
        val out = runCatching {
            withContext(Dispatchers.IO) {
                val src = EbookFiles.get(ctx, book)
                val dir = File(ctx.cacheDir, "outgoing").also { it.mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                // Kindle uses the attachment's file name as the title, so name it after the book.
                val safe = title.replace(Regex("[\\\\/:*?\"<>|]"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifBlank { "book" }
                File(dir, "$safe.${book.format.lowercase()}").also { src.copyTo(it, overwrite = true) }
            }
        }.getOrElse { return "Could not prepare the file: ${it.message ?: "download failed"}" }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", out)
        val kindle = Store.kindleEmail.trim()
        val send = Intent(Intent.ACTION_SEND).setType(mime(book.format))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (kindle.isNotEmpty()) send.putExtra(Intent.EXTRA_EMAIL, arrayOf(kindle))
        return runCatching {
            ctx.startActivity(Intent.createChooser(send, "Send to Kindle").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        }.getOrElse { "No app could take the file." }
    }
}
