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
import java.io.File

class TorrentDownloadService : Service() {
    companion object {
        const val ACTION_START_MAGNET = "com.claybird.driveshelf.torrent.START_MAGNET"
        const val ACTION_START_FILE = "com.claybird.driveshelf.torrent.START_FILE"
        const val ACTION_PAUSE = "com.claybird.driveshelf.torrent.PAUSE"
        const val ACTION_RESUME = "com.claybird.driveshelf.torrent.RESUME"
        const val EXTRA_MAGNET = "magnet"
        const val EXTRA_FILE = "torrent_file"
        private const val CHANNEL = "bookee_downloads"
        private const val NOTIFICATION_ID = 4102
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val command = intent ?: return START_NOT_STICKY
        startForeground(NOTIFICATION_ID, notification("Preparing authorized download…"))
        try {
            when (command.action) {
                ACTION_START_MAGNET -> TorrentEngine.addMagnet(this, command.getStringExtra(EXTRA_MAGNET).orEmpty())
                ACTION_START_FILE -> {
                    val path = command.getStringExtra(EXTRA_FILE).orEmpty()
                    TorrentEngine.addTorrentFile(this, File(path))
                }
                ACTION_PAUSE -> TorrentEngine.pauseAll()
                ACTION_RESUME -> TorrentEngine.resumeAll()
                else -> TorrentEngine.start(this)
            }
            val message = when (command.action) {
                ACTION_PAUSE -> "Downloads paused"
                ACTION_RESUME -> "Downloads resumed"
                else -> "Bookee torrent session is running"
            }
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message))
        } catch (e: Exception) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("Download error: ${e.message ?: "unknown error"}"))
            stopSelf(startId)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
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
            .setContentTitle("Bookee downloads")
            .setContentText(message)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Bookee downloads", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
