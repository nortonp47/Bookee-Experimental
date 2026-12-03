package com.claybird.driveshelf

import com.github.junrar.Archive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Unpacks .zip, .rar and .7z files found inside a finished download so their books go through the normal sorting and review. */
object Archives {
    private const val MAX_BYTES = 40L shl 30
    private const val SPARE_BYTES = 256L shl 20
    private val KINDS = setOf("zip", "rar", "7z")
    // Later volumes of a split RAR (book.part2.rar, ...) are read through the first one.
    private val LATER_VOLUME = Regex("\\.part0*([2-9]|[1-9]\\d+)\\.rar$", RegexOption.IGNORE_CASE)

    /** Unpacks every archive under [root] (and archives inside those, up to three levels) next to where it sits, then removes it. */
    fun extractAll(root: File) {
        repeat(3) {
            val found = root.walkTopDown().filter { it.isFile && it.extension.lowercase(Locale.ROOT) in KINDS && !LATER_VOLUME.containsMatchIn(it.name) }.toList()
            if (found.isEmpty()) return
            found.forEach { extract(it) }
        }
    }

    private fun skipped(name: String) =
        name.startsWith("__MACOSX/") || name.contains("/._") || name.startsWith("._") || name.endsWith(".DS_Store") || name.endsWith("Thumbs.db")

    private fun checkRoom(archive: File, total: Long) {
        if (total > MAX_BYTES) throw IllegalStateException("${archive.name} unpacks to more than 40 GB, so it was left alone.")
        if ((archive.parentFile?.usableSpace ?: 0L) < total + SPARE_BYTES) {
            throw IllegalStateException("Not enough free space on the phone to unpack ${archive.name}.")
        }
    }

    /** Writes one entry, refusing any name that would land outside [dest]. */
    private fun write(archive: File, dest: File, base: String, rawName: String, input: InputStream) {
        val out = File(dest, rawName.replace('\\', '/'))
        if (!out.canonicalPath.startsWith(base)) throw IllegalStateException("${archive.name} has an unsafe file path and was not unpacked.")
        out.parentFile?.mkdirs()
        out.outputStream().use { input.copyTo(it) }
    }

    private fun extract(archive: File) {
        val parent = archive.parentFile ?: return
        var dest = File(parent, archive.nameWithoutExtension.replace(Regex("\\.part0*1$", RegexOption.IGNORE_CASE), ""))
        if (dest.exists()) dest = File(parent, dest.name + " (unpacked)")
        try {
            dest.mkdirs()
            val base = dest.canonicalPath + File.separator
            when (archive.extension.lowercase(Locale.ROOT)) {
                "zip" -> ZipFile(archive).use { zf ->
                    val entries = zf.entries().asSequence().filter { !it.isDirectory && !skipped(it.name.replace('\\', '/')) }.toList()
                    checkRoom(archive, entries.sumOf { maxOf(it.size, 0L) })
                    entries.forEach { e -> zf.getInputStream(e).use { write(archive, dest, base, e.name, it) } }
                }
                "7z" -> {
                    SevenZFile(archive).use { sz ->
                        checkRoom(archive, sz.entries.filter { !it.isDirectory }.sumOf { maxOf(it.size, 0L) })
                        while (true) {
                            val e = sz.nextEntry ?: break
                            if (e.isDirectory || skipped(e.name.replace('\\', '/'))) continue
                            // Reads exactly this entry's bytes from the archive stream.
                            val bytes = ByteArray(maxOf(e.size, 0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                            val out = File(dest, e.name.replace('\\', '/'))
                            if (!out.canonicalPath.startsWith(base)) throw IllegalStateException("${archive.name} has an unsafe file path and was not unpacked.")
                            out.parentFile?.mkdirs()
                            out.outputStream().use { os ->
                                val buf = ByteArray(1 shl 16)
                                while (true) { val n = sz.read(buf); if (n < 0) break; os.write(buf, 0, n) }
                            }
                            bytes.size // (size is only used for the room check above)
                        }
                    }
                }
                "rar" -> Archive(archive).use { rar ->
                    val headers = rar.fileHeaders.filter { !it.isDirectory && !skipped(it.fileName.replace('\\', '/')) }
                    if (headers.any { it.isEncrypted }) throw IllegalStateException("${archive.name} is password-protected.")
                    checkRoom(archive, headers.sumOf { maxOf(it.fullUnpackSize, 0L) })
                    headers.forEach { h ->
                        val out = File(dest, h.fileName.replace('\\', '/'))
                        if (!out.canonicalPath.startsWith(base)) throw IllegalStateException("${archive.name} has an unsafe file path and was not unpacked.")
                        out.parentFile?.mkdirs()
                        out.outputStream().use { rar.extractFile(h, it) }
                    }
                }
            }
        } catch (ex: IllegalStateException) {
            dest.deleteRecursively()
            throw ex
        } catch (ex: Throwable) {
            dest.deleteRecursively()
            val why = when {
                ex is ZipException -> "it may be password-protected or damaged"
                ex.javaClass.simpleName.contains("Password", ignoreCase = true) -> "it is password-protected"
                ex.javaClass.simpleName.contains("RarV5", ignoreCase = true) || ex.message?.contains("RAR5", ignoreCase = true) == true -> "it uses the newer RAR5 format, which Bookee cannot read yet; re-download a .zip or .7z"
                else -> "it may be damaged or use an unsupported format"
            }
            throw IllegalStateException("${archive.name} could not be unpacked ($why).")
        }
        archive.delete()
    }
}
