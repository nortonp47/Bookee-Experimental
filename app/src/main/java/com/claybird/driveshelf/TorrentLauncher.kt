package com.claybird.driveshelf

import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Starts a torrent download through the foreground service, after making sure a Drive
 * library folder is chosen and write access has been granted (the service uploads the
 * finished files to Drive and removes the local copy).
 */
fun startTorrentDownload(
    context: Context,
    action: String,
    extraName: String,
    extraValue: String,
    startedMessage: String,
) {
    if (Store.rootId.isNullOrBlank()) {
        AppModel.setMessage("Choose your Google Drive library folder before starting automatic downloads.")
        return
    }
    val request = AppModel.requestWriteAccess
    if (request == null) {
        AppModel.setMessage("Drive authorization is unavailable. Reopen Bookee and try again.")
        return
    }
    request { granted ->
        if (granted) {
            val service = Intent(context, TorrentDownloadService::class.java)
                .setAction(action)
                .putExtra(extraName, extraValue)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service) else context.startService(service)
            AppModel.setMessage(startedMessage)
        } else {
            AppModel.setMessage("Drive write access was not granted. No download was started.")
        }
    }
}
