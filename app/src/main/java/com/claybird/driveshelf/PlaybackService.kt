@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.claybird.driveshelf

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Owns the player so playback survives the UI being closed, and owns progress saving so the
 * position is written even when the app is not on screen.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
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

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(Store.skipBackSec * 1000L)
            .setSeekForwardIncrementMs(Store.skipForwardSec * 1000L)
            .setLoadControl(
                // Bigger buffer than default: audiobooks are one steady stream and phones lose signal.
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(30_000, 180_000, 2_500, 5_000)
                    .build(),
            )
            .build()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                save()
                if (!isPlaying) syncSoon()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = save()

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) recordDuration()
                if (state == Player.STATE_ENDED) save(finished = true)
            }
        })

        session = MediaSession.Builder(this, player).build()

        scope.launch {
            var ticks = 0
            while (true) {
                delay(5_000)
                if (player.isPlaying) {
                    save()
                    if (++ticks % 12 == 0) syncSoon()
                }
            }
        }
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
    }

    private fun syncSoon() {
        scope.launch(Dispatchers.IO) { Sync.run() }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep playing when swiped away; only shut down if nothing is playing.
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        save()
        session?.run {
            player.release()
            release()
        }
        session = null
        scope.cancel()
        super.onDestroy()
    }
}
