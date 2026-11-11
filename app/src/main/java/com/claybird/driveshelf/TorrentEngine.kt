package com.claybird.driveshelf

import android.content.Context
import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File

/**
 * Embedded BitTorrent session for user-selected, authorized content.
 *
 * The engine accepts explicit magnet URIs and .torrent files. It deliberately does not
 * discover indexers or select content on the user's behalf. Downloads stay in Bookee's
 * app-specific storage until a later, explicit import action succeeds.
 */
object TorrentEngine {
    private val lock = Any()
    @Volatile private var session: SessionManager? = null
    @Volatile private var downloadDirectory: File? = null
    private val torrentFolders = java.util.concurrent.ConcurrentHashMap<String, File>()

    @Volatile var lastError: String? = null
        private set

    data class DownloadSnapshot(
        val id: String,
        val name: String,
        val progress: Float,
        val totalBytes: Long,
        val downloadedBytes: Long,
        val downloadRate: Long,
        val uploadRate: Long,
        val peers: Int,
        val status: String,
        val isPaused: Boolean,
        val isComplete: Boolean,
    )

    fun snapshots(): List<DownloadSnapshot> {
        val manager = session ?: return emptyList()
        return runCatching {
            val handles = manager.swig().get_torrents()
            (0 until handles.size().toInt()).mapNotNull { index ->
                val native = handles.get(index.toLong())
                runCatching {
                    val handle = TorrentHandle(native)
                    val status = handle.status()
                    val name = status.name().takeIf { it.isNotBlank() } ?: "Fetching torrent metadata…"
                    val total = status.totalWanted().coerceAtLeast(0L)
                    val done = status.totalWantedDone().coerceAtLeast(0L)
                    val complete = status.isSeeding() || status.isFinished()
                    DownloadSnapshot(
                        id = handle.infoHash().toString(),
                        name = name,
                        progress = if (total > 0L) (done.toFloat() / total).coerceIn(0f, 1f) else status.progress().coerceIn(0f, 1f),
                        totalBytes = total,
                        downloadedBytes = done,
                        downloadRate = status.downloadRate().toLong(),
                        uploadRate = status.uploadRate().toLong(),
                        peers = status.numPeers(),
                        status = when {
                            status.isSeeding() -> "Seeding"
                            complete -> "Complete"
                            status.isPaused() -> "Paused"
                            else -> status.state().toString().replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
                        },
                        isPaused = status.isPaused(),
                        isComplete = complete,
                    )
                }.getOrNull()
            }.sortedWith(compareBy<DownloadSnapshot> { it.isComplete }.thenBy { it.name.lowercase() })
        }.getOrElse {
            lastError = it.message ?: "Could not read torrent status."
            emptyList()
        }
    }

    private val alerts = object : AlertListener {
        override fun types(): IntArray = intArrayOf(AlertType.ADD_TORRENT.swig())

        override fun alert(alert: Alert<*>) {
            if (alert is AddTorrentAlert) {
                runCatching { alert.handle().resume() }
                    .onFailure { lastError = it.message ?: "Could not start torrent." }
            }
        }
    }

    fun start(context: Context) {
        synchronized(lock) {
            if (session?.isRunning == true) return
            val dir = File(context.applicationContext.getExternalFilesDir(null) ?: context.filesDir, "downloads")
            check(dir.exists() || dir.mkdirs()) { "Could not create Bookee's download folder." }
            downloadDirectory = dir
            val manager = SessionManager()
            manager.addListener(alerts)
            manager.start()
            session = manager
        }
    }

    private fun magnetInfoHash(value: String): String? {
        val raw = Regex("(?i)xt=urn:btih:([a-z2-7]{32}|[a-f0-9]{40})").find(value)?.groupValues?.get(1) ?: return null
        if (raw.length == 40) return raw.lowercase()
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        raw.uppercase().forEach { ch ->
            val digit = alphabet.indexOf(ch)
            if (digit < 0) return null
            buffer = (buffer shl 5) or digit
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.append("%02x".format((buffer shr bits) and 0xff))
            }
        }
        return out.toString().takeIf { it.length == 40 }
    }

    fun addMagnet(context: Context, magnetUri: String) {
        val value = magnetUri.trim()
        require(value.startsWith("magnet:?", ignoreCase = true)) { "This is not a valid magnet link." }
        start(context)
        val manager = checkNotNull(session) { "Torrent session did not start." }
        val hash = magnetInfoHash(value)
            ?: throw IllegalArgumentException("This magnet link does not contain a valid BitTorrent info hash.")
        val folder = File(checkNotNull(downloadDirectory), hash)
        check(folder.exists() || folder.mkdirs()) { "Could not create this torrent's temporary folder." }
        torrentFolders[hash] = folder
        manager.download(value, folder, torrent_flags_t())
    }

    fun addTorrentFile(context: Context, torrentFile: File) {
        require(torrentFile.isFile && torrentFile.extension.equals("torrent", true)) {
            "Choose a valid .torrent file."
        }
        start(context)
        val manager = checkNotNull(session) { "Torrent session did not start." }
        val info = TorrentInfo(torrentFile)
        val hash = info.infoHash().toString().lowercase()
        val folder = File(checkNotNull(downloadDirectory), hash)
        check(folder.exists() || folder.mkdirs()) { "Could not create this torrent's temporary folder." }
        torrentFolders[hash] = folder
        val metadataCopy = File(folder, torrentFile.name)
        if (torrentFile.absolutePath != metadataCopy.absolutePath) torrentFile.copyTo(metadataCopy, overwrite = true)
        manager.download(info, folder)
        if (torrentFile.absolutePath != metadataCopy.absolutePath) torrentFile.delete()
    }

    fun pauseAll() {
        session?.pause()
    }

    fun resumeAll() {
        session?.resume()
    }

    fun pauseTorrent(id: String): Boolean {
        val manager = session ?: return false
        return runCatching {
            val handles = manager.swig().get_torrents()
            (0 until handles.size().toInt()).firstNotNullOfOrNull { index ->
                val handle = TorrentHandle(handles.get(index.toLong()))
                if (handle.infoHash().toString().equals(id, true)) handle else null
            }?.let { it.pause(); true } ?: false
        }.getOrDefault(false)
    }

    fun folderForTorrent(id: String): File? = torrentFolders[id]

    fun isRunning(): Boolean = session?.isRunning == true

    /** Stops the native session. Completed files are intentionally left on disk. */
    fun stop() {
        synchronized(lock) {
            val manager = session ?: return
            session = null
            torrentFolders.clear()
            manager.removeListener(alerts)
            manager.stop()
        }
    }

    fun downloadsFolder(context: Context): File =
        File(context.applicationContext.getExternalFilesDir(null) ?: context.filesDir, "downloads")
}
