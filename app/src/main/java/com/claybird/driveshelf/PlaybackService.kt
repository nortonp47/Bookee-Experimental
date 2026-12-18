@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.claybird.driveshelf

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/**
 * Owns the player so playback survives the UI being closed, and owns progress saving so the
 * position is written even when the app is not on screen.
 */
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer
    private var errorRetries = 0
    private var pausedAt = 0L
    private var pausedIdx = -1
    private var pausedPos = -1L
    private var shownSkips = Triple(0, 0, 0f)
    private var enhancer: android.media.audiofx.LoudnessEnhancer? = null
    private var enhancerSession = -1
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        DriveApi.init(this)

        // Reads come from the offline cache when a book is pinned; otherwise they stream from Drive.
        // Streaming never writes to the cache (write sink is disabled).
        val dataSource = CacheDataSource.Factory()
            .setCache(Offline.cache(this))
            .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(DriveApi.client))
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        // Surround files (e.g. 5.1 Opus) are mixed down to stereo before they reach the phone's audio hardware,
        // which avoids the glitchy multichannel path on phone speakers and earbuds.
        val renderers = object : io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory(this@PlaybackService) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? =
                DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(if (Store.downmixStereo) arrayOf<AudioProcessor>(stereoMixer()) else emptyArray())
                    .build()
        }

        renderers.setExtensionRendererMode(
            if (Store.ffmpegDecoder) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
        )
        player = ExoPlayer.Builder(this, renderers)
            // Keep retrying a dropped connection for about a minute (the default gives up after a few seconds) while the
            // buffered audio keeps playing; playback only fails if the connection stays dead for the whole window.
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource).setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(RETRY_COUNT)))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(if (Store.systemAudioEffects) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_SPEECH)
                    .setUsage(C.USAGE_MEDIA)
                    .setSpatializationBehavior(C.SPATIALIZATION_BEHAVIOR_AUTO)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(Store.skipBackSec * 1000L)
            .setSeekForwardIncrementMs(Store.skipForwardSec * 1000L)
            .setLoadControl(
                // Big rolling buffer: top up whenever less than 4 minutes is queued, hold up to 20. Audiobooks are one steady,
                // low-bitrate stream, so this is only a few MB, and it carries playback through signal drops.
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(240_000, 1_200_000, 4_000, 15_000)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build(),
            )
            .build()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) errorRetries = 0
                save()
                if (!isPlaying) syncSoon()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = save()

            // Smart rewind: back up a little more the longer playback was paused (only if you haven't moved the position yourself).
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) {
                    pausedAt = System.currentTimeMillis()
                    pausedIdx = player.currentMediaItemIndex
                    pausedPos = player.currentPosition
                } else if (Store.smartRewind && pausedAt > 0L) {
                    val back = rewindFor(System.currentTimeMillis() - pausedAt)
                    if (back > 0 && player.currentMediaItemIndex == pausedIdx && kotlin.math.abs(player.currentPosition - pausedPos) < 2_000) {
                        player.seekTo((player.currentPosition - back).coerceAtLeast(0L))
                    }
                    pausedAt = 0L
                }
            }

            // A dropped stream (dead connection after a long pause, expired link) leaves the player idle, where
            // play() silently does nothing. Re-prepare it a couple of times so Resume just works.
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (errorRetries >= 2) return
                errorRetries++
                scope.launch {
                    delay(1_500L * errorRetries)
                    if (player.playerError != null || player.playbackState == Player.STATE_IDLE) {
                        player.prepare()
                        player.play()
                    }
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { recordDuration(); applyAudioPrefs() }
                if (state == Player.STATE_ENDED) save(finished = true)
            }
        })

        // Tapping the notification / quick-settings media tile opens the app.
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaLibrarySession.Builder(this, SafePlayer(player), LibraryCallback()).setSessionActivity(open).build()
        updateMediaButtons()

        scope.launch {
            var ticks = 0
            while (true) {
                delay(5_000)
                applyAudioPrefs()
                updateMediaButtons()
                if (player.isPlaying) {
                    save()
                    if (++ticks % 12 == 0) syncSoon()
                }
            }
        }
    }

    /**
     * What headsets, the notification, the lock screen and the car see as "previous" and "next".
     * They used to restart the current file, which for a one-file audiobook is the start of the book, so a
     * stray press on earbuds threw away your place. Now they just skip back and forward by your skip lengths.
     */
    private inner class SafePlayer(p: ExoPlayer) : ForwardingPlayer(p) {
        override fun getSeekBackIncrement(): Long = Store.skipBackSec * 1000L
        override fun getSeekForwardIncrement(): Long = Store.skipForwardSec * 1000L
        override fun seekBack() = skipBy(-Store.skipBackSec * 1000L)
        override fun seekForward() = skipBy(Store.skipForwardSec * 1000L)
        override fun seekToPrevious() = seekBack()

        // A deliberate play from a controller (the app, notification, lock screen) lifts the post-timer lock.
        override fun play() { SleepGuard.latched = false; super.play() }
        override fun setPlayWhenReady(playWhenReady: Boolean) { if (playWhenReady) SleepGuard.latched = false; super.setPlayWhenReady(playWhenReady) }
        override fun seekToNext() = seekForward()

        // Pixel's media tile and lock screen only draw previous/next and custom actions. With previous/next hidden,
        // the tile shows our back/forward custom actions in those slots (the way Pocket Casts does).
        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
            .removeAll(
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            ).build()
        override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

        private fun skipBy(delta: Long) {
            val d = duration
            val target = currentPosition + delta
            if (delta > 0 && d > 0 && target >= d && hasNextMediaItem()) seekToNextMediaItem()
            else seekTo(if (d > 0) target.coerceIn(0L, d) else target.coerceAtLeast(0L))
        }
    }

    /** Notification and lock screen show "back N seconds" and "forward N seconds" around play/pause, using your skip lengths. */
    private fun updateMediaButtons() {
        val back = Store.skipBackSec
        val fwd = Store.skipForwardSec
        val spd = player.playbackParameters.speed
        if (shownSkips == Triple(back, fwd, spd)) return
        shownSkips = Triple(back, fwd, spd)
        val backIcon = when (back) {
            5 -> CommandButton.ICON_SKIP_BACK_5
            10 -> CommandButton.ICON_SKIP_BACK_10
            15 -> CommandButton.ICON_SKIP_BACK_15
            30 -> CommandButton.ICON_SKIP_BACK_30
            else -> CommandButton.ICON_SKIP_BACK
        }
        val fwdIcon = when (fwd) {
            5 -> CommandButton.ICON_SKIP_FORWARD_5
            10 -> CommandButton.ICON_SKIP_FORWARD_10
            15 -> CommandButton.ICON_SKIP_FORWARD_15
            30 -> CommandButton.ICON_SKIP_FORWARD_30
            else -> CommandButton.ICON_SKIP_FORWARD
        }
        session?.setMediaButtonPreferences(
            ImmutableList.of(
                CommandButton.Builder(backIcon).setSessionCommand(CMD_BACK).setDisplayName("Back $back seconds").build(),
                CommandButton.Builder(fwdIcon).setSessionCommand(CMD_FORWARD).setDisplayName("Forward $fwd seconds").build(),
                CommandButton.Builder(CommandButton.ICON_PLAYBACK_SPEED).setSessionCommand(CMD_SPEED).setDisplayName("Speed ${"%.2f".format(spd).trimEnd('0').trimEnd('.')}x - tap to change").build(),
            ),
        )
    }

    /** Skips by the configured length; past the end of a file it moves on to the next one. */
    private fun skipBy(delta: Long) {
        val d = player.duration
        val target = player.currentPosition + delta
        if (delta > 0 && d > 0 && target >= d && player.hasNextMediaItem()) player.seekTo(player.currentMediaItemIndex + 1, 0L)
        else player.seekTo(if (d > 0) target.coerceIn(0L, d) else target.coerceAtLeast(0L))
    }

    /** Skip silence and the volume boost follow the settings; checked every few seconds and when playback starts. */
    private fun applyAudioPrefs() {
        if (player.skipSilenceEnabled != Store.skipSilence) player.skipSilenceEnabled = Store.skipSilence
        val gain = Store.boostDb * 100
        if (gain == 0) {
            enhancer?.release(); enhancer = null; enhancerSession = -1
            return
        }
        val sid = player.audioSessionId
        if (sid == C.AUDIO_SESSION_ID_UNSET) return
        if (enhancer == null || enhancerSession != sid) {
            enhancer?.release()
            enhancer = runCatching { android.media.audiofx.LoudnessEnhancer(sid).also { it.enabled = true } }.getOrNull()
            enhancerSession = sid
        }
        runCatching { enhancer?.setTargetGain(gain) }
    }

    /** Learn each file's length the first time it plays; powers whole-book progress and time left. */
    private fun recordDuration() {
        val item = player.currentMediaItem ?: return
        val parts = item.mediaId.split("|")
        if (parts.size < 3) return
        val d = player.duration
        if (d > 0) Store.setDuration(parts[2], d)
    }

    private fun save(finished: Boolean = false) {
        val item = player.currentMediaItem ?: return
        val parts = item.mediaId.split("|")
        if (parts.size < 3) return
        val idx = parts[1].toIntOrNull() ?: return
        val done = finished || player.playbackState == Player.STATE_ENDED
        val pos = if (done) 0L else player.currentPosition.coerceAtLeast(0L)
        Store.saveProgress(Progress(parts[0], idx, pos, System.currentTimeMillis(), done))
        if (done) Offline.onFinished(this, parts[0])
    }

    private fun syncSoon() {
        scope.launch(Dispatchers.IO) { Sync.run() }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    /** Swiping the app out of recents is a real close: save, stop, and remove the media tile. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        save()
        syncSoon()
        player.stop()
        player.clearMediaItems()
        stopSelf()
    }

    override fun onDestroy() {
        save()
        enhancer?.release(); enhancer = null
        session?.run {
            player.release()
            release()
        }
        session = null
        scope.cancel()
        super.onDestroy()
    }

    /** What Android Auto (and any other media browser) sees: a flat list of audiobooks, newest listening first. */
    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(CMD_BACK).add(CMD_FORWARD).add(CMD_SPEED).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: android.os.Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_BACK -> skipBy(-Store.skipBackSec * 1000L)
                ACTION_FORWARD -> skipBy(Store.skipForwardSec * 1000L)
                ACTION_SPEED -> {
                    val steps = floatArrayOf(1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
                    val cur = player.playbackParameters.speed
                    val next = steps.firstOrNull { it > cur + 0.01f } ?: steps.first()
                    player.setPlaybackSpeed(next)
                    Store.speed = next
                    player.currentMediaItem?.mediaId?.split("|")?.getOrNull(0)?.let { Store.setBookSpeed(it, next) }
                    updateMediaButtons()
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** Headset next/previous (and fast-forward/rewind) buttons skip by your skip lengths instead of restarting the book. */
        override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
            val ev = if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                     else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
            val key = ev?.keyCode ?: return false
            if (SleepGuard.locked && !player.playWhenReady && (key == android.view.KeyEvent.KEYCODE_MEDIA_PLAY ||
                    key == android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || key == android.view.KeyEvent.KEYCODE_HEADSETHOOK)) {
                if (ev.action == android.view.KeyEvent.ACTION_DOWN && ev.repeatCount == 0) AppModel.noteBlockedResume()
                return true
            }
            val back = key == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS || key == android.view.KeyEvent.KEYCODE_MEDIA_REWIND
            val fwd = key == android.view.KeyEvent.KEYCODE_MEDIA_NEXT || key == android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
            if (!back && !fwd) return false
            if (ev.action == android.view.KeyEvent.ACTION_DOWN && ev.repeatCount == 0) skipBy(if (back) -Store.skipBackSec * 1000L else Store.skipForwardSec * 1000L)
            return true
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = MediaItem.Builder().setMediaId(ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder().setTitle("Bookee+").setIsBrowsable(true).setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS).build(),
                ).build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String,
            page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val out = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
            if (parentId != ROOT_ID) {
                out.set(LibraryResult.ofItemList(ImmutableList.of(), params))
                return out
            }
            scope.launch {
                try {
                    val items = orderedBooks().drop(page * pageSize).take(pageSize).map { browseItem(this@PlaybackService, it) }
                    out.set(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
                } catch (e: Exception) {
                    out.set(LibraryResult.ofItemList(ImmutableList.of(), params))
                }
            }
            return out
        }

        override fun onGetItem(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val book = bookFor(mediaId) ?: return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
            val out = SettableFuture.create<LibraryResult<MediaItem>>()
            scope.launch { out.set(LibraryResult.ofItem(browseItem(this@PlaybackService, book), null)) }
            return out
        }

        /** Turns "play this book" (from the car screen, a voice search, or the last-played button) into the real track list. */
        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long,
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val first = mediaItems.firstOrNull()
            val wantsBook = first != null && (first.mediaId.startsWith(BOOK_PREFIX) || first.mediaId.isEmpty() ||
                first.requestMetadata.searchQuery != null) && first.localConfiguration == null
            if (!wantsBook) return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
            val book = bookFor(first!!.mediaId) ?: searchBook(first.requestMetadata.searchQuery)
                ?: return Futures.immediateFailedFuture(UnsupportedOperationException("No matching audiobook"))
            val out = SettableFuture.create<MediaItemsWithStartPosition>()
            scope.launch {
                val art = Covers.fileFor(this@PlaybackService, book)?.let { Uri.fromFile(it) }
                val saved = Store.progress()[book.id]
                val resume = saved != null && !saved.finished
                val idx = if (resume) saved!!.fileIndex.coerceIn(0, book.files.lastIndex) else 0
                val pos = if (resume) (saved!!.positionMs - REOPEN_REWIND_MS).coerceAtLeast(0L) else 0L
                player.setPlaybackSpeed(Store.bookSpeed(book.id) ?: Store.speed)
                out.set(MediaItemsWithStartPosition(buildItems(book, art), idx, pos))
            }
            return out
        }
    }

    private fun visibleBooks(): List<Book> {
        val hidden = Store.hiddenIds()
        return Store.library().filter { it.id !in hidden && it.files.isNotEmpty() }
    }

    private fun orderedBooks(): List<Book> {
        val prog = Store.progress()
        return visibleBooks().sortedWith(
            compareByDescending<Book> { prog[it.id]?.updatedAt ?: 0L }.thenBy { it.title.lowercase() },
        )
    }

    private fun bookFor(mediaId: String): Book? {
        if (!mediaId.startsWith(BOOK_PREFIX)) return null
        val id = mediaId.removePrefix(BOOK_PREFIX)
        return visibleBooks().firstOrNull { it.id == id }
    }

    /** Voice search ("play Dungeon Crawler Carl"); an empty query means "whatever I was last listening to". */
    private fun searchBook(query: String?): Book? {
        val books = orderedBooks()
        val q = query?.trim()?.lowercase().orEmpty()
        if (q.isEmpty()) return books.firstOrNull()
        return books.firstOrNull { it.title.lowercase().contains(q) }
            ?: books.firstOrNull { b -> q.split(' ').filter { it.length > 2 }.all { b.title.lowercase().contains(it) } }
    }

    /** Standard-ish downmixes to stereo. 6 channels are Android's 5.1 order: FL, FR, FC, LFE, BL, BR. */
    private fun stereoMixer(): ChannelMixingAudioProcessor {
        val m = ChannelMixingAudioProcessor()
        m.putChannelMixingMatrix(ChannelMixingMatrix.create(1, 2))
        m.putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2))
        // Each output side sums to 1.0 at most (front 0.4 + center 0.4 + rear 0.2), so a loud mix can never exceed full scale.
        // The old gains added up to 1.5, which clips and sounds distorted on 5.1 files where every channel carries the voice.
        m.putChannelMixingMatrix(ChannelMixingMatrix(6, 2, floatArrayOf(0.4f, 0f, 0f, 0.4f, 0.4f, 0.4f, 0f, 0f, 0.2f, 0f, 0f, 0.2f)))
        for (n in intArrayOf(3, 4, 5, 7, 8)) {
            val c = FloatArray(n * 2)
            val g = 1f / ((n + 1) / 2)
            for (i in 0 until n) c[i * 2 + (i % 2)] = g
            m.putChannelMixingMatrix(ChannelMixingMatrix(n, 2, c))
        }
        return m
    }

    companion object {
        const val ROOT_ID = "bookee_root"
        const val BOOK_PREFIX = "book:"

        /** How far to back up when a book is loaded fresh (app was closed): enough to recover the thread. */
        const val REOPEN_REWIND_MS = 30_000L
        const val ACTION_BACK = "com.claybird.driveshelf.SKIP_BACK"
        const val ACTION_SPEED = "com.claybird.driveshelf.SPEED"
        val CMD_SPEED = SessionCommand(ACTION_SPEED, android.os.Bundle.EMPTY)
        const val ACTION_FORWARD = "com.claybird.driveshelf.SKIP_FORWARD"
        val CMD_BACK = SessionCommand(ACTION_BACK, android.os.Bundle.EMPTY)
        val CMD_FORWARD = SessionCommand(ACTION_FORWARD, android.os.Bundle.EMPTY)

        /** How far to back up after being paused for [awayMs]. */
        fun rewindFor(awayMs: Long): Long = when {
            awayMs < 10_000 -> 0L
            awayMs < 60_000 -> 2_000L
            awayMs < 300_000 -> 5_000L
            awayMs < 1_800_000 -> 10_000L
            awayMs < 7_200_000 -> 20_000L
            else -> 30_000L
        }

        /** Attempts (with waits growing to 5 s) before a failed stream request is reported as an error. */
        const val RETRY_COUNT = 15

        /** The playable track list for a book. mediaId = bookId|index|fileId, which progress saving relies on. */
        fun buildItems(book: Book, art: Uri?): List<MediaItem> = book.files.mapIndexed { i, f ->
            MediaItem.Builder()
                .setMediaId("${book.id}|$i|${f.id}")
                .setUri(DriveApi.mediaUrl(f.id))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(f.name.substringBeforeLast('.'))
                        .setArtist(book.title)
                        .setAlbumTitle(book.title)
                        .apply { art?.let { setArtworkUri(it) } }
                        .build(),
                )
                .build()
        }

        /** One book as a row on the car screen. Art is embedded as a small JPEG because the car host can't read our files. */
        suspend fun browseItem(ctx: Context, book: Book): MediaItem {
            val bytes = runCatching {
                Covers.bitmap(ctx, book)?.let { b ->
                    val side = 320
                    val scale = side.toFloat() / maxOf(b.width, b.height)
                    val small = if (scale < 1f) Bitmap.createScaledBitmap(b, (b.width * scale).toInt().coerceAtLeast(1), (b.height * scale).toInt().coerceAtLeast(1), true) else b
                    ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
                }
            }.getOrNull()
            return MediaItem.Builder()
                .setMediaId(BOOK_PREFIX + book.id)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(book.title)
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                        .apply { bytes?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }
                        .build(),
                )
                .build()
        }
    }
}
