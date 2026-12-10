package com.claybird.driveshelf

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class TorrentDownloadService : Service() {
    companion object {
        const val ACTION_START_MAGNET = "com.claybird.driveshelf.torrent.START_MAGNET"
        const val ACTION_START_FILE = "com.claybird.driveshelf.torrent.START_FILE"
        const val ACTION_PAUSE = "com.claybird.driveshelf.torrent.PAUSE"
        const val ACTION_RESUME = "com.claybird.driveshelf.torrent.RESUME"
        const val ACTION_UPLOAD_NOW = "com.claybird.driveshelf.torrent.UPLOAD_NOW"
        const val EXTRA_MAGNET = "magnet"
        const val EXTRA_FILE = "torrent_file"
        private const val CHANNEL = "bookee_downloads"
        private const val NOTIFICATION_ID = 4102
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val importing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val retryAfter = java.util.concurrent.ConcurrentHashMap<String, Long>()

    override fun onCreate() {
        super.onCreate()
        createChannel()
        AppModel.init(applicationContext)
        serviceScope.launch {
            while (isActive) {
                runCatching { TorrentEngine.enforcePausedTorrents() }
                runCatching { TorrentEngine.applySavedSelections() }
                runCatching { processCompletedTorrents() }.onFailure {
                    TorrentEngine.heartbeat = "Upload loop error: ${it.message ?: it.javaClass.simpleName}"
                }
                delay(2_000)
            }
        }
    }

    private suspend fun processCompletedTorrents() {
        val now = System.currentTimeMillis()
        val all = TorrentEngine.snapshots()
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        TorrentEngine.heartbeat = "Upload loop ran at $stamp: ${all.size} torrent(s), ${all.count { it.isComplete }} finished, " +
            "rootFolder=${if (Store.rootId.isNullOrBlank()) "NOT SET" else "set"}"
        all.filter { it.isComplete }.forEach { torrent ->
            if (importing.contains(torrent.id) || (retryAfter[torrent.id] ?: 0L) > now) return@forEach
            val folder = TorrentEngine.folderForTorrent(torrent.id)
            if (folder == null || !folder.exists()) {
                TorrentEngine.setUploadNote(torrent.id, "Waiting: the download folder for this torrent was not found.")
                return@forEach
            }
            if (!importing.add(torrent.id)) return@forEach
            try {
                // With review on, the first pass only proposes how the books will be filed; the upload waits for the person.
                var approved: List<PlannedBook>? = null
                if (Store.reviewUploads) {
                    val review = UploadReview.pending[torrent.id]
                    if (review == null) {
                        proposeReview(torrent, folder)
                        return@forEach
                    }
                    if (review.decision != UploadReview.APPROVED) return@forEach
                    approved = review.approvedPlan()
                    if (approved.isEmpty()) { UploadReview.pending.remove(torrent.id); return@forEach }
                }
                TorrentEngine.pauseTorrent(torrent.id)
                TorrentEngine.setUploadNote(torrent.id, "Uploading to Google Drive…")
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID, notification("Uploading ${torrent.name} to Google Drive…")
                )
                delay(1_500)
                val candidates = collectCandidates(folder)
                if (candidates.isEmpty()) throw IllegalStateException("No supported audiobook or ebook files were found.")
                val rootId = Store.rootId?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("Choose your Google Drive library folder before automatic uploads.")
                val title = torrent.name.takeIf { it.isNotBlank() && it != "Fetching torrent metadata…" }
                    ?: throw IllegalStateException("Torrent title is not available yet.")
                // One torrent can hold many books: sort the files into one Drive folder per book first.
                val plan = approved ?: BookGrouper.plan(folder, candidates, title, Tags.readAll(candidates))
                val keepLocal = TorrentEngine.keepLocalCopy(this)
                var uploaded = 0
                plan.forEachIndexed { i, book ->
                    TorrentEngine.setUploadNote(torrent.id, "Uploading ${i + 1} of ${plan.size}: ${book.title}")
                    // Name the folder after the catalog's title when it is a confident match (same toggle as online covers).
                    val official = if (approved == null && Store.onlineCovers) runCatching { Covers.identify(book.title, book.author)?.title }.getOrNull() else null
                    val folderName = (official ?: book.title).replace('/', '-').trim().ifBlank { book.title }
                    val res = DriveLibraryImporter.uploadBatchAndCleanup(rootId, folderName, book.files, null, deleteLocal = false)
                    uploaded += res.uploadedCount
                    book.cover?.let { c -> runCatching { uploadCover(res.bookFolderId, c) } }
                }
                // Local data is only removed once every book's files are verified in Drive.
                if (!keepLocal) {
                    val stuck = candidates.count { it.exists() && !it.delete() }
                    if (stuck > 0) throw IllegalStateException("Drive copies are verified, but $stuck local file(s) could not be deleted. Torrent data was retained.")
                    if (folder.exists() && !folder.deleteRecursively()) throw IllegalStateException("Drive copies are verified, but temporary torrent metadata could not be fully removed.")
                }
                UploadReview.pending.remove(torrent.id)
                TorrentEngine.removeTorrent(torrent.id)
                val books = if (plan.size == 1) "1 book" else "${plan.size} books"
                TorrentEngine.setUploadNote(torrent.id, "Uploaded to Drive: $uploaded file(s) in $books (${plan.joinToString(", ") { it.title }.take(120)})")
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID, notification(if (keepLocal) "$uploaded file(s) uploaded to Drive as $books. Local copy kept." else "$uploaded file(s) uploaded to Drive as $books. Local torrent data removed.")
                )
                retryAfter.remove(torrent.id)
            } catch (e: Exception) {
                retryAfter[torrent.id] = System.currentTimeMillis() + 60_000L
                TorrentEngine.setUploadNote(torrent.id, "Upload waiting: ${e.message ?: "unknown problem"} (retrying every minute)")
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID, notification("Drive upload pending: ${e.message ?: "local files kept"}")
                )
            } finally {
                importing.remove(torrent.id)
            }
        }
    }

    /** Saves the chosen artwork into the book's Drive folder. A failure here never blocks the upload. */
    private suspend fun uploadCover(folderId: String, c: CoverPick) = withContext(Dispatchers.IO) {
        val bytes = c.bytes ?: c.url?.let { Covers.fetchBytes(Covers.Candidate("url", it, "")) } ?: return@withContext
        val existing = DriveApi.listChildren(folderId).any { !it.isFolder && it.mimeType.startsWith("image/") }
        if (existing && c.auto) return@withContext
        val mime = PubUtil.sniffImage(bytes) ?: "image/jpeg"
        val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
        DriveApi.uploadFile(folderId, "cover.$ext", bytes, mime)
    }

    /** Unpacks any zips first, so a series delivered as one zip is sorted like any other download. */
    private suspend fun collectCandidates(folder: File): List<File> = withContext(Dispatchers.IO) {
        Archives.extractAll(folder)
        folder.walkTopDown().filter { file ->
            DriveLibraryImporter.isSupportedBookFile(file) &&
                !file.name.contains("sample", ignoreCase = true) &&
                !file.parentFile?.name.orEmpty().contains("sample", ignoreCase = true)
        }.toList()
    }

    /** Sorts a finished torrent into books, looks each one up in the catalog, and parks the result for the person to confirm. */
    private suspend fun proposeReview(torrent: TorrentEngine.DownloadSnapshot, folder: File) {
        TorrentEngine.setUploadNote(torrent.id, "Sorting files into books…")
        val candidates = collectCandidates(folder)
        if (candidates.isEmpty()) throw IllegalStateException("No supported audiobook or ebook files were found.")
        val title = torrent.name.takeIf { it.isNotBlank() && it != "Fetching torrent metadata…" }
            ?: throw IllegalStateException("Torrent title is not available yet.")
        val plan = BookGrouper.plan(folder, candidates, title, Tags.readAll(candidates))
        // What the search listing said (title, author, page description) helps when the files themselves say little.
        val hint = TorrentHints.find(torrent.id, torrent.name)
        val described = hint?.let { DescriptionParser.titles(it.description) }.orEmpty()
        val single = plan.size == 1
        val books = plan.mapIndexed { i, b ->
            val author = b.author.ifBlank { if (single) hint?.author.orEmpty() else "" }
            val query = if (single && hint != null && hint.title.isNotBlank()) BookGrouper.cleanTitle(hint.title) else b.title
            val meta = if (Store.onlineCovers) runCatching { Covers.identify(query, author) }.getOrNull() else null
            val listed = described.map { it to Covers.similarity(it, b.title) }.filter { it.second >= 0.6f }.maxByOrNull { it.second }?.first
            val fallback = listed ?: if (single && hint != null && hint.title.isNotBlank()) BookGrouper.cleanTitle(hint.title) else null
            val notes = mutableListOf<String>()
            if (single && hint != null) notes += "From your search: ${hint.title}" + (if (hint.author.isNotEmpty()) " \u2014 ${hint.author}" else "") + (if (hint.year.isNotEmpty()) " (${hint.year})" else "")
            if (listed != null) notes += "Listed on the page as: $listed"
            ReviewBook(i, (meta?.title ?: fallback ?: b.title).replace('/', '-').trim().ifBlank { b.title }, author.ifBlank { meta?.author.orEmpty() }, b.title, meta, b.files, note = notes.joinToString("\n"))
        }
        UploadReview.pending[torrent.id] = Review(torrent.id, torrent.name, books)
        val n = books.size
        TorrentEngine.setUploadNote(torrent.id, "Ready for your review: $n book${if (n == 1) "" else "s"}. Open Downloads to confirm.")
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("${torrent.name} is ready to review before upload."))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification("Preparing authorized download…"))
        if (intent == null) {
            // The system restarted the service after the process was killed: bring back saved downloads.
            try {
                TorrentEngine.start(this)
            } catch (e: Exception) {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("Download error: ${e.message ?: "unknown error"}"))
            }
            if (!TorrentEngine.hasSavedDownloads()) stopSelf(startId)
            return START_STICKY
        }
        val command: Intent = intent
        try {
            when (command.action) {
                ACTION_START_MAGNET -> TorrentEngine.addMagnet(this, command.getStringExtra(EXTRA_MAGNET).orEmpty())
                ACTION_START_FILE -> {
                    val path = command.getStringExtra(EXTRA_FILE).orEmpty()
                    TorrentEngine.addTorrentFile(this, File(path))
                }
                ACTION_PAUSE -> TorrentEngine.pauseAll()
                ACTION_RESUME -> TorrentEngine.resumeAll()
                ACTION_UPLOAD_NOW -> { retryAfter.clear(); TorrentEngine.start(this) }
                else -> TorrentEngine.start(this)
            }
            val message = when (command.action) {
                ACTION_PAUSE -> "Downloads paused"
                ACTION_RESUME -> "Downloads resumed"
                else -> "Bookee+ torrent session is running"
            }
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message))
        } catch (e: Exception) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("Download error: ${e.message ?: "unknown error"}"))
            stopSelf(startId)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Android calls this when a foreground-service time limit is hit; stopping promptly avoids a crash. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        TorrentEngine.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        TorrentEngine.stop()
        super.onDestroy()
    }

    private fun notification(message: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Bookee+ downloads")
            .setContentText(message)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Bookee+ downloads", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
