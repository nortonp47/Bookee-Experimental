package com.claybird.driveshelf

import java.io.File
import java.util.Locale
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Unpacks .zip files found inside a finished download so their books go through the normal sorting and review. */
object Archives {
    private const val MAX_BYTES = 40L shl 30
    private const val SPARE_BYTES = 256L shl 20

    /** Unpacks every .zip under [root] (and zips inside those, up to three levels) next to where it sits, then removes the zip. */
    fun extractAll(root: File) {
        repeat(3) {
            val zips = root.walkTopDown().filter { it.isFile && it.extension.lowercase(Locale.ROOT) == "zip" }.toList()
            if (zips.isEmpty()) return
            zips.forEach { extract(it) }
        }
    }

    private fun skipped(name: String) =
        name.startsWith("__MACOSX/") || name.contains("/._") || name.startsWith("._") || name.endsWith(".DS_Store") || name.endsWith("Thumbs.db")

    private fun extract(zip: File) {
        val parent = zip.parentFile ?: return
        var dest = File(parent, zip.nameWithoutExtension)
        if (dest.exists()) dest = File(parent, zip.nameWithoutExtension + " (unzipped)")
        try {
            ZipFile(zip).use { zf ->
                val entries = zf.entries().asSequence().filter { !it.isDirectory && !skipped(it.name.replace('\\', '/')) }.toList()
                val total = entries.sumOf { maxOf(it.size, 0L) }
                if (total > MAX_BYTES) throw IllegalStateException("${zip.name} unpacks to more than 40 GB, so it was left alone.")
                if (parent.usableSpace < total + SPARE_BYTES) {
                    throw IllegalStateException("Not enough free space on the phone to unpack ${zip.name}.")
                }
                dest.mkdirs()
                val base = dest.canonicalPath + File.separator
                for (e in entries) {
                    val out = File(dest, e.name.replace('\\', '/'))
                    // A zip may not write outside its own folder.
                    if (!out.canonicalPath.startsWith(base)) throw IllegalStateException("${zip.name} has an unsafe file path and was not unpacked.")
                    out.parentFile?.mkdirs()
                    zf.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
                }
            }
        } catch (ex: ZipException) {
            dest.deleteRecursively()
            throw IllegalStateException("${zip.name} could not be unpacked (it may be password-protected or damaged).")
        } catch (ex: Throwable) {
            dest.deleteRecursively()
            throw ex
        }
        zip.delete()
    }
}
