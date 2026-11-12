package com.claybird.driveshelf

import android.content.Context
import org.json.JSONObject
import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Priority
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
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
    private val torrentFolders = java.util.concurrent.ConcurrentHashMap<String, File>()
    @Volatile private var appContext: Context? = null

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
        val hasMetadata: Boolean = false,
        val note: String? = null,
    )

    data class FileEntry(val index: Int, val path: String, val size: Long, val selected: Boolean)

    fun snapshots(): List<DownloadSnapshot> {
        val manager = session ?: return emptyList()
        return runCatching {
            val handles = manager.swig().get_torrents()
            (0 until handles.size).mapNotNull { index ->
                val native = handles.get(index)
                runCatching {
                    val handle = TorrentHandle(native)
                    val status = handle.status()
                    val infoHash = handle.infoHash().toString()
                    // libtorrent names a magnet by its hash until metadata arrives (when the link has no dn=).
                    // status().name() is only filled when asked for, so prefer the torrent's own metadata, then the
                    // title saved with the magnet (dn=), then the placeholder.
                    val name = runCatching { handle.torrentFile()?.name() }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: status.name().takeIf { it.isNotBlank() && !it.equals(infoHash, true) }
                        ?: savedTitle(infoHash)
                        ?: "Fetching torrent metadata…"
                    val total = status.totalWanted().coerceAtLeast(0L)
                    val done = status.totalWantedDone().coerceAtLeast(0L)
                    val complete = status.isSeeding() || status.isFinished()
                    val paused = status.flags().and_(TorrentFlags.PAUSED).non_zero()
                    DownloadSnapshot(
                        id = infoHash,
                        name = name,
                        progress = if (total > 0L) (done.toFloat() / total).coerceIn(0f, 1f) else status.progress().coerceIn(0f, 1f),
                        totalBytes = total,
                        downloadedBytes = done,
                        downloadRate = status.downloadRate().toLong(),
                        uploadRate = status.uploadRate().toLong(),
                        peers = status.numPeers(),
                        status = when {
                            complete && paused -> "Finished (not seeding)"
                            status.isSeeding() -> "Seeding"
                            complete -> "Complete"
                            paused -> "Paused"
                            totalBytes0(total) && status.numPeers() == 0 -> "Looking for peers…"
                            else -> status.state().toString().replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
                        },
                        isPaused = paused,
                        isComplete = complete,
                        hasMetadata = runCatching { handle.torrentFile() != null }.getOrDefault(false),
                        note = uploadNotes[infoHash.lowercase()],
                    )
                }.getOrNull()
            }.sortedWith(compareBy<DownloadSnapshot> { it.isComplete }.thenBy { it.name.lowercase() })
        }.getOrElse {
            lastError = it.message ?: "Could not read torrent status."
            emptyList()
        }
    }

    private fun totalBytes0(total: Long) = total <= 0L

    @Volatile var heartbeat: String = "Upload loop has not run yet."

    private val uploadNotes = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** What the Drive import is doing (or why it is waiting) for a torrent; shown on its card. */
    fun setUploadNote(id: String, note: String?) {
        if (note == null) uploadNotes.remove(id.lowercase()) else uploadNotes[id.lowercase()] = note
        if (note != null) log("UPLOAD ${id.take(6)}: $note")
    }

    private val logLines = java.util.concurrent.ConcurrentLinkedDeque<String>()

    /** The most recent session events (listen status, DHT, trackers, errors), newest last. */
    fun recentLog(): List<String> = logLines.toList()

    private fun log(line: String) {
        logLines.addLast(line.take(220))
        while (logLines.size > 40) logLines.pollFirst()
    }

    private val interesting = listOf(
        "LISTEN", "TRACKER", "DHT_BOOTSTRAP", "DHT_ERROR", "TORRENT_ERROR", "METADATA", "PORTMAP",
        "EXTERNAL_IP", "SESSION_ERROR", "FILE_ERROR", "STORAGE", "PEER_ERROR", "TORRENT_CHECKED", "ADD_TORRENT",
    )

    private val alerts = object : AlertListener {
        override fun types(): IntArray? = null

        override fun alert(alert: Alert<*>) {
            val name = alert.type().name
            if (interesting.any { name.contains(it) }) log("$name: ${alert.message()}")
            if (alert is org.libtorrent4j.alerts.TorrentFinishedAlert) {
                // Bookee+ downloads for the Drive library; it does not seed.
                runCatching {
                    val handle = alert.handle()
                    handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                    handle.pause()
                    log("FINISHED: ${handle.infoHash().toString().take(6)} complete; seeding is off")
                }
            }
            if (alert is AddTorrentAlert) {
                runCatching {
                    val handle = alert.handle()
                    // Take the torrent out of libtorrent's queue management so it is never held back.
                    handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                    // A torrent you paused stays paused when the service restarts or the app is relaunched.
                    if (isSavedPaused(handle.infoHash().toString())) handle.pause() else handle.resume()
                }.onFailure { lastError = it.message ?: "Could not start torrent." }
            }
        }
    }

    fun start(context: Context) {
        synchronized(lock) {
            if (session?.isRunning == true) return
            val dir = downloadsFolder(context)
            check(dir.exists() || dir.mkdirs()) { "Could not create Bookee's download folder." }
            downloadDirectory = dir
            appContext = context.applicationContext
            val manager = SessionManager()
            manager.addListener(alerts)
            // The default also listens on [::]:6881; on mobile networks without working IPv6 most tracker
            // announces then fail with "Network is unreachable", so listen on IPv4 only.
            val settings = SettingsPack()
            settings.listenInterfaces("0.0.0.0:6881")
            manager.start(SessionParams(settings))
            session = manager
            restoreSaved(manager, dir)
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

    // --- Persistence -------------------------------------------------------------------------
    // The native session does not survive process death, so every accepted magnet/.torrent is
    // recorded here until its Drive import completes. On the next session start the queue is
    // re-added; libtorrent re-checks the files already on disk and carries on (or reports the
    // torrent complete, which hands it to the importer).

    private fun queuePrefs() = appContext?.getSharedPreferences("torrent_queue", Context.MODE_PRIVATE)

    private fun saveEntry(id: String, kind: String, value: String) {
        queuePrefs()?.edit()?.putString(id, JSONObject().put("kind", kind).put("value", value).toString())?.apply()
    }

    /** Same check usable before the engine has ever started in this process (e.g. right after an app update). */
    fun hasSavedDownloads(context: Context): Boolean =
        context.applicationContext.getSharedPreferences("torrent_queue", Context.MODE_PRIVATE).all.isNotEmpty()

    fun hasSavedDownloads(): Boolean = queuePrefs()?.all?.isNotEmpty() == true

    /** The `dn=` display name of the magnet this torrent was added with, if it had one. */
    fun savedTitle(id: String): String? {
        val raw = queuePrefs()?.getString(id.lowercase(), null) ?: return null
        val entry = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (entry.optString("kind") != "magnet") return null
        val dn = Regex("[?&]dn=([^&]+)").find(entry.optString("value"))?.groupValues?.get(1) ?: return null
        return runCatching { java.net.URLDecoder.decode(dn, "UTF-8").trim() }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun forgetEntry(id: String) {
        queuePrefs()?.edit()?.remove(id)?.apply()
    }

    private fun restoreSaved(manager: SessionManager, downloads: File) {
        val prefs = queuePrefs() ?: return
        prefs.all.forEach { (id, raw) ->
            runCatching {
                val entry = JSONObject(raw as String)
                val value = entry.getString("value")
                val folder = File(downloads, id)
                if (!folder.exists() && !folder.mkdirs()) return@runCatching
                torrentFolders[id] = folder
                when (entry.getString("kind")) {
                    "magnet" -> manager.download(value, folder, torrent_flags_t())
                    "file" -> {
                        val file = File(value)
                        if (file.isFile) manager.download(TorrentInfo(file), folder) else forgetEntry(id)
                    }
                    else -> forgetEntry(id)
                }
            }.onFailure { lastError = it.message ?: "Could not restore a saved download." }
        }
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
        saveEntry(hash, "magnet", value)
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
        saveEntry(hash, "file", metadataCopy.absolutePath)
        manager.download(info, folder)
        if (torrentFile.absolutePath != metadataCopy.absolutePath) torrentFile.delete()
    }

    private fun allHandles(): List<TorrentHandle> {
        val manager = session ?: return emptyList()
        return runCatching {
            val handles = manager.swig().get_torrents()
            (0 until handles.size).map { TorrentHandle(handles.get(it)) }
        }.getOrDefault(emptyList())
    }

    // --- Pause state survives restarts ---------------------------------------------------------

    private fun pausePrefs() = appContext?.getSharedPreferences("torrent_paused", Context.MODE_PRIVATE)

    private fun isSavedPaused(id: String): Boolean = pausePrefs()?.getBoolean(id.lowercase(), false) == true

    private fun savePaused(id: String, paused: Boolean) {
        val editor = pausePrefs()?.edit() ?: return
        if (paused) editor.putBoolean(id.lowercase(), true) else editor.remove(id.lowercase())
        editor.apply()
    }

    /**
     * Keeps paused torrents paused. libtorrent can restart a paused torrent on its own (queue management of
     * auto-managed torrents), so each pass re-applies the saved pause and says so in the engine log.
     */
    fun enforcePausedTorrents() {
        allHandles().forEach { handle ->
            runCatching {
                val id = handle.infoHash().toString()
                val status = handle.status()
                if (status.isSeeding() && !status.flags().and_(TorrentFlags.PAUSED).non_zero()) {
                    handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                    handle.pause()
                    log("FINISHED: ${id.take(6)} complete; seeding is off")
                }
                if (!isSavedPaused(id)) return@runCatching
                val flags = handle.status().flags()
                if (flags.and_(TorrentFlags.AUTO_MANAGED).non_zero()) handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                if (!flags.and_(TorrentFlags.PAUSED).non_zero()) {
                    log("PAUSE_ENFORCED: ${id.take(6)} was running again after you paused it; pausing it again")
                    handle.pause()
                }
            }
        }
    }

    fun pauseAll() {
        allHandles().forEach { handle ->
            runCatching { handle.unsetFlags(TorrentFlags.AUTO_MANAGED); handle.pause(); savePaused(handle.infoHash().toString(), true) }
        }
    }

    fun resumeAll() {
        allHandles().forEach { handle ->
            runCatching { handle.resume(); savePaused(handle.infoHash().toString(), false) }
        }
    }

    fun resumeTorrent(id: String): Boolean {
        val handle = findHandle(id) ?: return false
        return runCatching { handle.resume(); savePaused(id, false); true }.getOrDefault(false)
    }

    // --- File selection ------------------------------------------------------------------------

    private fun selectionPrefs() = appContext?.getSharedPreferences("torrent_selection", Context.MODE_PRIVATE)
    private val appliedSelections = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Files in the torrent, or null while the magnet's metadata has not arrived yet. */
    fun listFiles(id: String): List<FileEntry>? {
        val handle = findHandle(id) ?: return null
        return runCatching {
            val info = handle.torrentFile() ?: return@runCatching null
            val files = info.files()
            val priorities = handle.filePriorities()
            (0 until info.numFiles()).map { i ->
                FileEntry(i, files.filePath(i), files.fileSize(i), priorities.getOrNull(i) != Priority.IGNORE)
            }
        }.getOrNull()
    }

    /** Downloads only the chosen file indices; the choice is saved so it survives a restart. */
    fun setSelectedFiles(id: String, selected: Set<Int>): Boolean {
        val key = id.lowercase()
        val handle = findHandle(key) ?: return false
        val ok = runCatching {
            val count = handle.torrentFile()?.numFiles() ?: return false
            val priorities = Array(count) { if (it in selected) Priority.DEFAULT else Priority.IGNORE }
            handle.prioritizeFiles(priorities)
            true
        }.getOrDefault(false)
        if (ok) {
            selectionPrefs()?.edit()?.putString(key, org.json.JSONArray(selected.sorted()).toString())?.apply()
            appliedSelections.add(key)
        }
        return ok
    }

    /** Re-applies saved file choices once a restored torrent has its metadata; call periodically. */
    fun applySavedSelections() {
        val prefs = selectionPrefs() ?: return
        prefs.all.forEach { (id, raw) ->
            if (id in appliedSelections) return@forEach
            val chosen = runCatching {
                val array = org.json.JSONArray(raw as String)
                (0 until array.length()).map { array.getInt(it) }.toSet()
            }.getOrNull() ?: return@forEach
            setSelectedFiles(id, chosen)
        }
    }

    /** Stops the torrent and deletes its downloaded data. */
    fun removeTorrentAndData(id: String): Boolean {
        val key = id.lowercase()
        val folder = folderForTorrent(key)
        selectionPrefs()?.edit()?.remove(key)?.apply()
        savePaused(key, false)
        appliedSelections.remove(key)
        torrentFolders.remove(key)
        forgetEntry(key)
        val manager = session
        val handle = findHandle(key)
        if (manager != null && handle != null) runCatching { manager.remove(handle) }
        folder?.let { runCatching { it.deleteRecursively() } }
        return true
    }

    private fun findHandle(id: String): TorrentHandle? {
        val manager = session ?: return null
        return runCatching {
            val handles = manager.swig().get_torrents()
            (0 until handles.size).firstNotNullOfOrNull { index ->
                val handle = TorrentHandle(handles.get(index))
                if (handle.infoHash().toString().equals(id, true)) handle else null
            }
        }.getOrNull()
    }

    fun pauseTorrent(id: String): Boolean {
        val handle = findHandle(id) ?: return false
        return runCatching { handle.unsetFlags(TorrentFlags.AUTO_MANAGED); handle.pause(); savePaused(id, true); true }.getOrDefault(false)
    }

    /**
     * Drops a torrent from the session without touching files. Used after a verified Drive
     * import has already deleted the local data, so a later "resume all" cannot re-download it.
     */
    fun removeTorrent(id: String): Boolean {
        torrentFolders.remove(id.lowercase())
        forgetEntry(id.lowercase())
        savePaused(id, false)
        val manager = session ?: return false
        val handle = findHandle(id) ?: return false
        return runCatching { manager.remove(handle); true }.getOrDefault(false)
    }

    /** The per-torrent folder is always `<downloads>/<info-hash>`, so it can be found after a restart too. */
    fun folderForTorrent(id: String): File? {
        val key = id.lowercase()
        return torrentFolders[key] ?: downloadDirectory?.let { File(it, key) }?.takeIf { it.isDirectory }
    }

    fun isRunning(): Boolean = session?.isRunning == true

    /** Stops the native session. Completed files are intentionally left on disk. */
    fun stop() {
        synchronized(lock) {
            val manager = session ?: return
            session = null
            torrentFolders.clear()
            appliedSelections.clear()
            manager.removeListener(alerts)
            manager.stop()
        }
    }

    /** True when the app may write to the shared Downloads folder (All files access granted). */
    fun hasPublicStorage(): Boolean =
        android.os.Build.VERSION.SDK_INT >= 30 && android.os.Environment.isExternalStorageManager()

    /**
     * `Download/Bookee` (visible in any file manager) once All files access is granted;
     * otherwise the app's private folder under Android/data.
     */
    fun downloadsFolder(context: Context): File {
        val app = context.applicationContext
        return if (hasPublicStorage()) {
            File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "Bookee")
        } else {
            File(app.getExternalFilesDir(null) ?: app.filesDir, "downloads")
        }
    }

    /** Whether finished files stay on the device after their verified Drive upload. */
    fun keepLocalCopy(context: Context): Boolean =
        context.applicationContext.getSharedPreferences("bookee_torrent_settings", Context.MODE_PRIVATE).getBoolean("keep_local", true)

    fun setKeepLocalCopy(context: Context, keep: Boolean) {
        context.applicationContext.getSharedPreferences("bookee_torrent_settings", Context.MODE_PRIVATE)
            .edit().putBoolean("keep_local", keep).apply()
    }
}
