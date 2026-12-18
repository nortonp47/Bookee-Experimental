package com.claybird.driveshelf

import android.content.ComponentName
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class UiState(
    val signedIn: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    val rootName: String? = null,
    val books: List<Book> = emptyList(),
    val progress: Map<String, Progress> = emptyMap(),
    val bookmarks: List<Bookmark> = emptyList(),
    val hidden: Set<String> = emptySet(),
    val ebooks: List<Ebook> = emptyList(),
    val ebookPos: Map<String, EbookPos> = emptyMap(),
    val ebookPins: Set<String> = emptySet(),
)

data class PlayerUi(
    val hasMedia: Boolean = false,
    val isPlaying: Boolean = false,
    val bookId: String = "",
    val bookTitle: String = "",
    val title: String = "",
    val index: Int = 0,
    val count: Int = 0,
    val speed: Float = 1f,
    val sleepLabel: String? = null,
    val sleepNote: String? = null,
)

/** Process-wide state. The player itself lives in PlaybackService; this talks to it via MediaController. */
object AppModel {
    val state = MutableStateFlow(UiState())
    val player = MutableStateFlow(PlayerUi())

    /** True while an ebook is open for reading along with its audiobook (started from the audiobook screen). */
    val readAlong = MutableStateFlow(false)

    /** An ebook sitting in the same Drive folder as this audiobook, if any. Needs a library rescan after updating. */
    fun ebookFor(book: Book?): Ebook? {
        book ?: return null
        val folder = if (book.files.size == 1 && book.files[0].id == book.id) Store.rootId else book.id
        folder ?: return null
        return state.value.ebooks.firstOrNull { it.folderId == folder }
    }

    /** Bumps whenever the indexer learns a new duration or chapter list, so the UI recomputes. */
    val indexVersion = MutableStateFlow(0)
    private var indexJob: Job? = null
    private var ebookIndexJob: Job? = null

    /** Ebooks currently downloading for offline use. */
    val ebookDownloading = MutableStateFlow<Set<String>>(emptySet())

    var controller: MediaController? = null
        private set

    private lateinit var appCtx: Context

    fun appContext(): Context = appCtx
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var sleepJob: Job? = null
    private enum class SleepKind { OFF, TIMER, FILE, CHAPTER }
    private var sleepKind = SleepKind.OFF
    /** Listening time left on a minutes timer. It only counts down while audio is actually playing. */
    private var sleepLeftMs = 0L
    private var sleepTickAt = 0L
    private var shakeListener: SensorEventListener? = null
    private var started = false

    fun init(ctx: Context) {
        if (started) return
        started = true
        appCtx = ctx.applicationContext
        CrashLog.install(appCtx)
        Store.init(appCtx)
        EbookStore.init(appCtx)
        player.value = player.value.copy(sleepNote = Store.sleepNote)
        DriveApi.init(appCtx)
        val books = Store.library()
        state.value = UiState(
            rootName = Store.rootName,
            books = books,
            progress = Store.progress(),
            bookmarks = activeBookmarks(),
            hidden = Store.hiddenIds(),
            ebooks = EbookStore.library(),
            ebookPos = EbookStore.positions(),
            ebookPins = EbookStore.pinned(),
        )
        scope.launch(Dispatchers.IO) { Offline.refresh(appCtx, books) }

        val token = SessionToken(appCtx, ComponentName(appCtx, PlaybackService::class.java))
        val f = MediaController.Builder(appCtx, token).buildAsync()
        f.addListener({
            val c = f.get()
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = refreshPlayer()
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) {
                        // An "end of file / chapter" timer that is still armed means: stop here, don't start the next book.
                        if (sleepKind == SleepKind.FILE || sleepKind == SleepKind.CHAPTER) { finishSleep(pause = true); refreshPlayer() }
                        else playNextInStack()
                    }
                }
                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
                ) {
                    // Safety net: the sleep timer normally stops playback just before the end of the file or chapter.
                    if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && (sleepKind == SleepKind.FILE || sleepKind == SleepKind.CHAPTER)) {
                        finishSleep(pause = true)
                        refreshPlayer()
                    }
                }
            })
            refreshPlayer()
            if (foreground) restoreTile()
        }, ContextCompat.getMainExecutor(appCtx))

        // The service writes progress to Store; mirror it into UI state.
        scope.launch {
            while (true) {
                delay(2_000)
                val s = state.value
                val p = Store.progress()
                val b = activeBookmarks()
                val h = Store.hiddenIds()
                val pins = Store.pinned()
                Store.finishPrompts().filter { it !in pins }.forEach { Store.removeFinishPrompt(it) }
                val fp = Store.finishPrompts()
                if (fp != finishPrompts.value) finishPrompts.value = fp
                if (p != s.progress || b != s.bookmarks || h != s.hidden) state.value = s.copy(progress = p, bookmarks = b, hidden = h)
            }
        }
    }

    private fun activeBookmarks() = Store.allBookmarks().filter { !it.deleted }.sortedBy { it.createdAt }

    private fun refreshPlayer() {
        val c = controller ?: return
        val mediaId = c.currentMediaItem?.mediaId.orEmpty()
        player.value = PlayerUi(
            hasMedia = c.mediaItemCount > 0,
            isPlaying = c.isPlaying,
            bookId = mediaId.substringBefore('|', ""),
            bookTitle = c.mediaMetadata.albumTitle?.toString().orEmpty(),
            title = c.mediaMetadata.title?.toString().orEmpty(),
            index = c.currentMediaItemIndex,
            count = c.mediaItemCount,
            speed = c.playbackParameters.speed,
            sleepLabel = player.value.sleepLabel,
            sleepNote = player.value.sleepNote,
        )
    }

    fun setMessage(m: String?) {
        state.value = state.value.copy(message = m)
    }

    // ---- sign-in ----

    fun trySilentSignIn() {
        if (Store.signedOut) return
        Identity.getAuthorizationClient(appCtx).authorize(Auth.request())
            .addOnSuccessListener { r ->
                if (!r.hasResolution()) {
                    Auth.accept(r)
                    onSignedIn()
                }
            }
    }

    fun signOut() {
        Store.signedOut = true
        Auth.invalidate()
        controller?.run { stop(); clearMediaItems() }
        state.value = state.value.copy(signedIn = false, message = null)
    }

    fun onSignedIn() {
        Store.signedOut = false
        state.value = state.value.copy(signedIn = true, message = null)
        scope.launch {
            Sync.run()
            EbookSync.run()
            refreshEbookState()
            state.value = state.value.copy(progress = Store.progress(), bookmarks = activeBookmarks(), hidden = Store.hiddenIds())
            if (Store.rootId != null && state.value.books.isEmpty()) refreshLibrary() else startIndexing()
        }
    }

    /** Background pass that learns exact lengths and chapters. Safe to call repeatedly. */
    fun startIndexing() {
        if (indexJob?.isActive == true) return
        val prog = Store.progress()
        val hiddenNow = state.value.hidden
        val ordered = state.value.books.filter { it.id !in hiddenNow }.sortedByDescending { prog[it.id]?.takeIf { p -> !p.finished }?.updatedAt ?: 0L }
        if (ordered.isEmpty()) return
        indexJob = scope.launch(Dispatchers.IO) {
            Indexer.run(ordered) { indexVersion.value = indexVersion.value + 1 }
        }
    }

    // ---- library ----

    fun chooseRoot(id: String, name: String) {
        Store.rootId = id
        Store.rootName = name
        state.value = state.value.copy(rootName = name, books = emptyList())
        refreshLibrary()
    }

    fun refreshLibrary() {
        val id = Store.rootId ?: return
        val name = Store.rootName ?: "Audiobooks"
        if (state.value.busy) return
        state.value = state.value.copy(busy = true, message = null)
        scope.launch {
            try {
                val books = Library.scan(id, name)
                Store.saveLibrary(books)
                val ebooks = Library.lastEbooks
                EbookStore.saveLibrary(ebooks)
                state.value = state.value.copy(
                    books = books,
                    ebooks = ebooks,
                    message = if (books.isEmpty() && ebooks.isEmpty()) "No audiobooks or ebooks found in that folder." else null,
                )
                startEbookIndexing()
                withKotlinIo { Offline.refresh(appCtx, books) }
                startIndexing()
            } catch (e: Exception) {
                state.value = state.value.copy(message = "Could not read Drive: ${e.message}")
            } finally {
                state.value = state.value.copy(busy = false)
            }
        }
    }

    private suspend fun withKotlinIo(block: () -> Unit) =
        kotlinx.coroutines.withContext(Dispatchers.IO) { block() }

    // ---- playback ----

    fun isLoaded(book: Book): Boolean {
        val c = controller ?: return false
        return c.currentMediaItem?.mediaId?.startsWith(book.id + "|") == true
    }

    fun currentBook(): Book? {
        val id = player.value.bookId
        return state.value.books.firstOrNull { it.id == id }
    }

    /** Books whose offline copy we should ask about removing (they were just finished). */
    val finishPrompts = MutableStateFlow<List<String>>(emptyList())

    fun markFinished(book: Book) {
        markProgress(book) { Progress(book.id, book.files.lastIndex, 0L, System.currentTimeMillis(), true) }
        Offline.onFinished(appCtx, book.id)
        finishPrompts.value = Store.finishPrompts()
    }

    fun markUnplayed(book: Book) = markProgress(book) { Progress(book.id, 0, 0L, System.currentTimeMillis(), false) }

    private fun markProgress(book: Book, make: () -> Progress) {
        val c = controller
        val loaded = isLoaded(book)
        // If it's the book in the player, unload it first so the player can't write its old position back over this.
        if (loaded && c != null) {
            c.stop()
            c.clearMediaItems()
        }
        scope.launch {
            if (loaded) delay(600)
            Store.saveProgress(make())
            state.value = state.value.copy(progress = Store.progress())
            withContext(Dispatchers.IO) { Sync.run() }
        }
    }

    private var foreground = false

    /** Called when the app comes on screen / leaves it. Bringing it on screen puts the media tile back. */
    fun onAppVisible(visible: Boolean) {
        foreground = visible
        if (visible) restoreTile()
    }

    /** Re-creates the (paused) media tile if it was dismissed or the app was fully closed. */
    private fun restoreTile() {
        val c = controller ?: return
        if (c.mediaItemCount > 0) {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            return
        }
        val prog = Store.progress().values.filter { !it.finished && !it.unplayed }.maxByOrNull { it.updatedAt } ?: return
        val book = state.value.books.firstOrNull { it.id == prog.bookId && it.id !in state.value.hidden } ?: return
        play(book, autoPlay = false)
    }

    fun play(book: Book, autoPlay: Boolean = true) {
        val c = controller ?: return
        if (isLoaded(book)) {
            if (autoPlay) c.play()
            return
        }
        scope.launch {
            // Cover goes to the lock-screen/notification art as a file URI (nothing big crosses IPC).
            val art = Covers.fileFor(appCtx, book)?.let { Uri.fromFile(it) }
            val saved = Store.progress()[book.id]
            val resume = saved != null && !saved.finished
            val idx = if (resume) saved!!.fileIndex.coerceIn(0, book.files.lastIndex) else 0
            // The book isn't in the player (app was closed or another book was playing): back up so you hear what you missed.
            val pos = if (resume) (saved!!.positionMs - PlaybackService.REOPEN_REWIND_MS).coerceAtLeast(0L) else 0L
            val items = PlaybackService.buildItems(book, art)
            c.setMediaItems(items, idx, pos)
            c.setPlaybackSpeed(Store.bookSpeed(book.id) ?: Store.speed)
            c.prepare()
            if (autoPlay) c.play()
        }
    }

    /** Play/pause that also revives a player left idle by an error, or emptied when the service was closed. */
    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) { c.pause(); return }
        if (c.mediaItemCount == 0) {
            val id = player.value.bookId.ifEmpty { Store.progress().values.filter { !it.finished && !it.unplayed }.maxByOrNull { it.updatedAt }?.bookId.orEmpty() }
            state.value.books.firstOrNull { it.id == id }?.let { play(it) }
            return
        }
        if (c.playerError != null || c.playbackState == Player.STATE_IDLE) c.prepare()
        if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
        c.play()
    }

    fun setSpeed(s: Float) {
        Store.speed = s
        player.value.bookId.takeIf { it.isNotEmpty() }?.let { Store.setBookSpeed(it, s) }
        controller?.setPlaybackSpeed(s)
        refreshPlayer()
    }

    fun skipBack() {
        val c = controller ?: return
        c.seekTo((c.currentPosition - Store.skipBackSec * 1000L).coerceAtLeast(0L))
    }

    fun skipForward() {
        val c = controller ?: return
        val target = c.currentPosition + Store.skipForwardSec * 1000L
        val d = c.duration
        if (d > 0 && target >= d && c.hasNextMediaItem()) stepFile(c, 1) else c.seekTo(target)
    }

    fun jumpTo(fileIndex: Int, positionMs: Long) {
        val c = controller ?: return
        c.seekTo(fileIndex, positionMs)
        c.play()
    }

    private fun currentChapters(): List<Chapter> {
        val id = controller?.currentMediaItem?.mediaId?.split("|")?.getOrNull(2) ?: return emptyList()
        return Store.chapters(id) ?: emptyList()
    }

    /** Moves to the previous/next file by index; the session hides the plain previous/next commands from the system. */
    private fun stepFile(c: androidx.media3.session.MediaController, delta: Int) {
        val i = c.currentMediaItemIndex + delta
        if (i in 0 until c.mediaItemCount) c.seekTo(i, 0L)
    }

    /** Restarts the chapter, or goes to the previous chapter/file if already near the start. */
    fun previous() {
        val c = controller ?: return
        val chs = currentChapters()
        if (chs.size >= 2) {
            val pos = c.currentPosition
            val i = Store.chapterAt(chs, pos)
            when {
                pos - chs[i].startMs > 3_000 -> c.seekTo(chs[i].startMs)
                i > 0 -> c.seekTo(chs[i - 1].startMs)
                else -> stepFile(c, -1)
            }
        } else {
            stepFile(c, -1)
        }
    }

    fun next() {
        val c = controller ?: return
        val chs = currentChapters()
        if (chs.size >= 2) {
            val i = Store.chapterAt(chs, c.currentPosition)
            if (i + 1 < chs.size) c.seekTo(chs[i + 1].startMs) else stepFile(c, 1)
        } else {
            stepFile(c, 1)
        }
    }

    fun seekInFile(posMs: Long) {
        val c = controller ?: return
        c.seekTo(posMs)
        c.play()
    }

    fun setSleep(minutes: Int?, atEndOfFile: Boolean = false, atEndOfChapter: Boolean = false) {
        sleepJob?.cancel()
        stopShake()
        controller?.volume = 1f
        sleepKind = when {
            minutes != null -> SleepKind.TIMER
            atEndOfChapter -> SleepKind.CHAPTER
            atEndOfFile -> SleepKind.FILE
            else -> SleepKind.OFF
        }
        if (minutes != null) sleepLeftMs = minutes * 60_000L
        sleepTickAt = android.os.SystemClock.elapsedRealtime()
        SleepGuard.armed = sleepKind != SleepKind.OFF
        if (sleepKind == SleepKind.OFF) SleepGuard.latched = false
        player.value = player.value.copy(sleepLabel = sleepLabel())
        logSleep(
            when (sleepKind) {
                SleepKind.TIMER -> "Timer set: ${minutes} min (counts while playing)"
                SleepKind.CHAPTER -> "Timer set: end of chapter"
                SleepKind.FILE -> "Timer set: end of file"
                SleepKind.OFF -> "Timer turned off"
            },
        )
        if (sleepKind == SleepKind.OFF) return
        if (Store.sleepShake) startShake()
        sleepJob = scope.launch {
            while (true) {
                delay(250)
                val c = controller ?: continue
                val now = android.os.SystemClock.elapsedRealtime()
                if (c.isPlaying) sleepLeftMs -= (now - sleepTickAt)
                sleepTickAt = now
                val remaining = sleepRemainingMs(c) ?: continue
                val label = sleepLabel()
                if (player.value.sleepLabel != label) player.value = player.value.copy(sleepLabel = label)
                val fade = if (Store.sleepFade) 15_000L else 0L
                if (fade > 0 && remaining in 0..fade && c.isPlaying) c.volume = (remaining.toFloat() / fade).coerceIn(0f, 1f)
                else if (c.volume != 1f) c.volume = 1f
                if (remaining <= 300) {
                    finishSleep(pause = true)
                    return@launch
                }
            }
        }
    }

    /** A headphone play press was ignored because a sleep timer is armed or just stopped playback. */
    fun noteBlockedResume() {
        runCatching {
            val msg = "Ignored a play press from headphones (tap play in the app)"
            if (Store.sleepNote?.lines()?.lastOrNull { it.isNotBlank() }?.endsWith(msg) != true) logSleep(msg)
        }
    }

    private fun logSleep(msg: String) {
        val t = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())
        val lines = (Store.sleepNote.orEmpty().split('\n').filter { it.isNotBlank() } + "$t  $msg").takeLast(5)
        Store.sleepNote = lines.joinToString("\n")
        player.value = player.value.copy(sleepNote = Store.sleepNote)
    }

    private fun sleepLabel(): String? = when (sleepKind) {
        SleepKind.OFF -> null
        SleepKind.FILE -> "End of file"
        SleepKind.CHAPTER -> "End of chapter"
        SleepKind.TIMER -> "${(sleepLeftMs.coerceAtLeast(0L) + 59_999L) / 60_000L} min"
    }

    private fun finishSleep(pause: Boolean) {
        if (pause) controller?.let { logSleep("Stopped playback at ${fmt(it.currentPosition.coerceAtLeast(0L))}" + (if (it.mediaItemCount > 1) " (part ${it.currentMediaItemIndex + 1})" else "")) }
        sleepJob?.cancel()
        stopShake()
        sleepKind = SleepKind.OFF
        SleepGuard.armed = false
        controller?.let { if (pause) it.pause(); it.volume = 1f }
        if (pause) SleepGuard.latched = true
        player.value = player.value.copy(sleepLabel = null)
    }

    /** Wall-clock time until the timer should stop playback, or null when it can't be worked out yet. */
    private fun sleepRemainingMs(c: MediaController): Long? {
        val speed = c.playbackParameters.speed.coerceAtLeast(0.1f)
        return when (sleepKind) {
            SleepKind.OFF -> null
            SleepKind.TIMER -> sleepLeftMs
            SleepKind.FILE -> c.duration.takeIf { it > 0 }?.let { ((it - c.currentPosition) / speed).toLong() }
            SleepKind.CHAPTER -> {
                val dur = c.duration.takeIf { it > 0 } ?: return null
                val book = state.value.books.firstOrNull { it.id == player.value.bookId }
                val fileId = book?.files?.getOrNull(c.currentMediaItemIndex)?.id
                val chs = fileId?.let { Store.chapters(it) }
                val end = if (chs != null && chs.size >= 2) chs.getOrNull(Store.chapterAt(chs, c.currentPosition) + 1)?.startMs ?: dur else dur
                ((end - c.currentPosition) / speed).toLong()
            }
        }
    }

    /** Shake while the timer runs: ten more minutes. */
    private fun extendSleep() {
        if (sleepKind == SleepKind.OFF) return
        // Only a shake in the last minute counts: that is when you actually want more time. A bump any earlier is ignored.
        val rem = controller?.let { sleepRemainingMs(it) } ?: return
        if (rem > 60_000L) return
        logSleep("Extended +10 min (shake)")
        sleepLeftMs = (if (sleepKind == SleepKind.TIMER) sleepLeftMs.coerceAtLeast(0L) else 0L) + 10 * 60_000L
        sleepTickAt = android.os.SystemClock.elapsedRealtime()
        sleepKind = SleepKind.TIMER
        controller?.volume = 1f
        player.value = player.value.copy(sleepLabel = sleepLabel())
    }

    private fun startShake() {
        val sm = appCtx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        var last = 0L
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val g = kotlin.math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) / SensorManager.GRAVITY_EARTH
                val now = System.currentTimeMillis()
                if (g > 2.6f && now - last > 2_000) { last = now; extendSleep() }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        shakeListener = l
        sm.registerListener(l, acc, SensorManager.SENSOR_DELAY_UI)
    }

    private fun stopShake() {
        val l = shakeListener ?: return
        (appCtx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.unregisterListener(l)
        shakeListener = null
    }

    /** When a book in a stack ends, start the next one in the stack that you haven't finished. */
    private fun playNextInStack() {
        if (!Store.autoNextBook) return
        val id = player.value.bookId.takeIf { it.isNotEmpty() } ?: return
        val shelf = Store.shelves.firstOrNull { id in it.bookIds } ?: return
        val books = state.value.books
        val prog = Store.progress()
        val next = shelf.bookIds.drop(shelf.bookIds.indexOf(id) + 1)
            .mapNotNull { bid -> books.firstOrNull { it.id == bid } }
            .firstOrNull { it.id !in state.value.hidden && prog[it.id]?.finished != true } ?: return
        play(next)
    }

    // ---- bookmarks ----

    fun addBookmark() {
        val c = controller ?: return
        val bookId = player.value.bookId.takeIf { it.isNotEmpty() } ?: return
        val idx = c.currentMediaItemIndex
        val pos = c.currentPosition.coerceAtLeast(0L)
        val label = if (c.mediaItemCount > 1) "Part ${idx + 1} • ${fmt(pos)}" else fmt(pos)
        Store.addBookmark(Bookmark(UUID.randomUUID().toString(), bookId, idx, pos, label, System.currentTimeMillis()))
        state.value = state.value.copy(bookmarks = activeBookmarks())
        scope.launch(Dispatchers.IO) { Sync.run() }
    }

    fun deleteBookmark(id: String) {
        Store.deleteBookmark(id)
        state.value = state.value.copy(bookmarks = activeBookmarks())
        scope.launch(Dispatchers.IO) { Sync.run() }
    }

    /** Set by MainActivity: asks Google for permission to write files into Drive folders. */
    var requestWriteAccess: ((onResult: (Boolean) -> Unit) -> Unit)? = null

    /**
     * Called by a completed-download flow. Uploads into the matching book folder, verifies
     * the Drive copy, then deletes the local temporary download and refreshes the library.
     */
    /** Runs work that must outlive the screen that started it. */
    fun launchBackground(block: suspend () -> Unit) {
        scope.launch(Dispatchers.IO) {
            try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Throwable) { withContext(Dispatchers.Main) { setMessage(e.message ?: "Unexpected error") } }
        }
    }

    fun importCompletedDownload(localFile: java.io.File, bookTitle: String) {
        val rootId = Store.rootId
        if (rootId.isNullOrBlank()) {
            setMessage("Choose your Google Drive library folder before importing downloads.")
            return
        }
        val requestPermission = requestWriteAccess
        if (requestPermission == null) {
            setMessage("Google Drive upload permission is not available yet. Reopen Bookee and try again.")
            return
        }
        requestPermission { granted ->
            if (!granted) {
                setMessage("Drive upload permission was not granted. Your download was kept on this device.")
                return@requestPermission
            }
            scope.launch {
                val result = runCatching {
                    DriveLibraryImporter.uploadAndCleanup(rootId, bookTitle, localFile)
                }
                withContext(Dispatchers.Main) {
                    result.fold(
                        onSuccess = { imported ->
                            val cleanup = if (imported.localFileDeleted) " Local copy removed." else " Local copy kept because it could not be deleted."
                            setMessage("Uploaded to your Drive library.$cleanup")
                            refreshLibrary()
                        },
                        onFailure = { error ->
                            setMessage("Could not upload " + localFile.name + ": " + (error.message ?: "Unknown error") + ". The local copy was kept.")
                        },
                    )
                }
            }
        }
    }

    /** After a cover was uploaded into the book's folder, show it right away without a rescan. */
    fun setBookCover(book: Book, fileId: String) {
        val updated = state.value.books.map { if (it.id == book.id) it.copy(coverId = fileId) else it }
        Store.saveLibrary(updated)
        Store.setCoverOverride(book.id, null)
        Covers.removeLocal(appCtx, book.id)
        state.value = state.value.copy(books = updated)
        Covers.bump()
    }

    // ---- ebooks ----

    fun refreshEbookState() {
        state.value = state.value.copy(ebookPos = EbookStore.positions(), ebookPins = EbookStore.pinned())
    }

    fun syncEbooks() {
        scope.launch(Dispatchers.IO) { EbookSync.run() }
    }

    /** Reads titles and covers out of the ebook files, newest reads first. Safe to call repeatedly. */
    fun startEbookIndexing() {
        if (ebookIndexJob?.isActive == true) return
        val pos = EbookStore.positions()
        val hiddenNow = state.value.hidden
        val list = state.value.ebooks.filter { it.id !in hiddenNow }.sortedByDescending { pos[it.id]?.updatedAt ?: 0L }
        if (list.isEmpty()) return
        ebookIndexJob = scope.launch(Dispatchers.IO) {
            EbookIndexer.run(appCtx, list) { EbookCovers.version.value = EbookCovers.version.value + 1; indexVersion.value = indexVersion.value + 1 }
        }
    }

    fun toggleEbookPin(b: Ebook) {
        if (b.id in EbookStore.pinned()) {
            EbookFiles.unpin(appCtx, b)
            refreshEbookState()
            return
        }
        ebookDownloading.value = ebookDownloading.value + b.id
        refreshEbookStatePins(b.id)
        scope.launch(Dispatchers.IO) {
            try {
                EbookFiles.pin(appCtx, b)
            } catch (e: Exception) {
                EbookStore.setPinned(b.id, false)
                setMessage("Could not download ${b.fileTitle}: ${e.message}")
            } finally {
                ebookDownloading.value = ebookDownloading.value - b.id
                scope.launch { refreshEbookState() }
            }
        }
    }

    private fun refreshEbookStatePins(@Suppress("UNUSED_PARAMETER") id: String) = refreshEbookState()

    // ---- ebook housekeeping ----

    fun markEbookRead(book: Ebook, read: Boolean) {
        val old = EbookStore.positions()[book.id]
        EbookStore.savePos(EbookPos(book.id, old?.section ?: 0, 0f, if (read) 1f else 0f, read, System.currentTimeMillis()))
        refreshEbookState()
        scope.launch(Dispatchers.IO) { runCatching { EbookSync.run() } }
    }

    /** Drive refuses trashing until the write permission is granted; ask first, then run [block]. */
    fun withWriteAccess(block: () -> Unit) {
        val ask = requestWriteAccess
        if (ask == null) { block(); return }
        ask { granted -> if (granted) block() else setMessage("Drive permission was not granted, so nothing was changed.") }
    }

    /** Trashes the audiobook's folder (or file) in Drive and drops it from the shelf. */
    fun deleteBookFromDrive(book: Book) = withWriteAccess {
        if (isLoaded(book)) controller?.run { stop(); clearMediaItems() }
        scope.launch(Dispatchers.IO) {
            runCatching { DriveApi.trash(book.id) }
                .onSuccess {
                    withContext(Dispatchers.Main) {
                        val left = state.value.books.filter { it.id != book.id }
                        Store.saveLibrary(left)
                        state.value = state.value.copy(books = left)
                        setMessage("Moved to the Drive trash.")
                    }
                }
                .onFailure { e -> withContext(Dispatchers.Main) { setMessage(e.message ?: "Could not delete.") } }
        }
    }

    /** Trashes the ebook file in Drive and drops it from the list. */
    fun deleteEbookFromDrive(book: Ebook) = withWriteAccess {
        scope.launch(Dispatchers.IO) {
            runCatching { DriveApi.trash(book.id) }
                .onSuccess {
                    withContext(Dispatchers.Main) {
                        state.value = state.value.copy(ebooks = state.value.ebooks.filter { it.id != book.id })
                        setMessage("Moved to the Drive trash.")
                    }
                }
                .onFailure { e -> withContext(Dispatchers.Main) { setMessage(e.message ?: "Could not delete.") } }
        }
    }

    // ---- hidden books ----

    /** Hide or show many books at once. Syncs through this Google account's own Drive app data. */
    fun setHidden(ids: Collection<String>, hidden: Boolean) {
        if (ids.isEmpty()) return
        Store.setHidden(ids, hidden)
        state.value = state.value.copy(hidden = Store.hiddenIds())
        scope.launch(Dispatchers.IO) { Sync.run() }
        if (!hidden) { startIndexing(); startEbookIndexing() }
    }

    // ---- offline ----

    fun togglePin(book: Book) {
        val downloading = Offline.progress.value.containsKey(book.id)
        val isDone = book.id in Offline.done.value
        if (downloading || isDone) {
            scope.launch(Dispatchers.IO) { Offline.unpin(appCtx, book) }
        } else {
            Offline.pin(appCtx, book, scope)
        }
    }
}
