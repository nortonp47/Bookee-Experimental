package com.claybird.driveshelf

import android.content.Context
import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentInfo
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

    @Volatile var lastError: String? = null
        private set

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

    fun addMagnet(context: Context, magnetUri: String) {
        val value = magnetUri.trim()
        require(value.startsWith("magnet:?", ignoreCase = true)) { "This is not a valid magnet link." }
        start(context)
        val manager = checkNotNull(session) { "Torrent session did not start." }
        manager.download(value, checkNotNull(downloadDirectory), torrent_flags_t())
    }

    fun addTorrentFile(context: Context, torrentFile: File) {
        require(torrentFile.isFile && torrentFile.extension.equals("torrent", true)) {
            "Choose a valid .torrent file."
        }
        start(context)
        val manager = checkNotNull(session) { "Torrent session did not start." }
        manager.download(TorrentInfo(torrentFile), checkNotNull(downloadDirectory))
    }

    fun pauseAll() {
        session?.pause()
    }

    fun resumeAll() {
        session?.resume()
    }

    fun isRunning(): Boolean = session?.isRunning == true

    /** Stops the native session. Completed files are intentionally left on disk. */
    fun stop() {
        synchronized(lock) {
            val manager = session ?: return
            session = null
            manager.removeListener(alerts)
            manager.stop()
        }
    }

    fun downloadsFolder(context: Context): File =
        File(context.applicationContext.getExternalFilesDir(null) ?: context.filesDir, "downloads")
}
