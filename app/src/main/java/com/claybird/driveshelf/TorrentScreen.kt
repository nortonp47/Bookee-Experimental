@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.claybird.driveshelf

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private fun formatBytes(value: Long): String {
    if (value < 1024L) return "$value B"
    val units = listOf("KB", "MB", "GB", "TB")
    var amount = value.toDouble()
    var unit = -1
    while (amount >= 1024.0 && unit < units.lastIndex) { amount /= 1024.0; unit++ }
    return String.format(Locale.getDefault(), "%.1f %s", amount, units[unit])
}

private fun formatRate(value: Long): String = "${formatBytes(value)}/s"

@Composable
fun TorrentScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var magnet by remember { mutableStateOf("") }
    var bookTitle by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var downloads by remember { mutableStateOf<List<TorrentEngine.DownloadSnapshot>>(emptyList()) }
    LaunchedEffect(Unit) {
        ensureTorrentServiceRunning(context)
        while (true) {
            downloads = withContext(Dispatchers.IO) { TorrentEngine.snapshots() }
            delay(1000)
        }
    }

    var filesFor by remember { mutableStateOf<TorrentEngine.DownloadSnapshot?>(null) }
    var fileList by remember { mutableStateOf<List<TorrentEngine.FileEntry>>(emptyList()) }
    var chosen by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var removeFor by remember { mutableStateOf<TorrentEngine.DownloadSnapshot?>(null) }
    var reviewing by remember { mutableStateOf<String?>(null) }
    reviewing?.let { id -> UploadReview.pending[id]?.let { UploadReviewDialog(it) { reviewing = null } } }

    fun sendService(action: String, extraName: String? = null, extraValue: String? = null) {
        val intent = Intent(context, TorrentDownloadService::class.java).setAction(action)
        if (extraName != null && extraValue != null) intent.putExtra(extraName, extraValue)
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            message = "Torrent service command sent."
        } catch (e: Exception) {
            message = e.message ?: "Could not start download service."
        }
    }

    fun startAfterDriveAuthorization(action: String, extraName: String? = null, extraValue: String? = null) {
        if (Store.rootId.isNullOrBlank()) {
            message = "Choose your Google Drive library folder before starting automatic downloads."
            return
        }
        val request = AppModel.requestWriteAccess
        if (request == null) {
            message = "Drive authorization is unavailable. Reopen Bookee and try again."
            return
        }
        request { granted ->
            if (granted) sendService(action, extraName, extraValue)
            else message = "Drive write access was not granted. No download was started."
        }
    }


    val torrentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val target = File(context.cacheDir, "selected-${System.currentTimeMillis()}.torrent")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            target.outputStream().use { output -> input.copyTo(output) }
                        } ?: error("Could not read selected torrent file.")
                        target
                    }
                }
                result.fold(
                    onSuccess = { file -> startAfterDriveAuthorization(TorrentDownloadService.ACTION_START_FILE, TorrentDownloadService.EXTRA_FILE, file.absolutePath); message = "Adding torrent to Bookee…" },
                    onFailure = { message = it.message ?: "Could not read torrent file." },
                )
                busy = false
            }
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            if (bookTitle.isBlank()) {
                message = "Enter the book title before importing."
            } else {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            val name = (context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                                if (it.moveToFirst()) it.getString(0) else null
                            } ?: "download.bin").replace(Regex("[^A-Za-z0-9._ -]"), "_")
                            val target = File(TorrentEngine.downloadsFolder(context), name)
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                target.outputStream().use { output -> input.copyTo(output) }
                            } ?: error("Could not read selected file.")
                            target
                        }
                    }
                    result.fold(
                        onSuccess = { AppModel.importCompletedDownload(it, bookTitle.trim()); message = "Sending file to your Drive library…" },
                        onFailure = { message = it.message ?: "Could not import selected file." },
                    )
                    busy = false
                }
            }
        }
    }

    filesFor?.let { target ->
        AlertDialog(
            onDismissRequest = { filesFor = null },
            title = { Text("Choose files") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { chosen = fileList.map { it.index }.toSet() }) { Text("All") }
                        TextButton(onClick = { chosen = emptySet() }) { Text("None") }
                    }
                    fileList.forEach { file ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = file.index in chosen,
                                onCheckedChange = { on -> chosen = if (on) chosen + file.index else chosen - file.index },
                            )
                            Column(Modifier.weight(1f)) {
                                Text(file.path.substringAfterLast('/'), style = MaterialTheme.typography.bodyMedium)
                                Text(formatBytes(file.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val selection = chosen
                    filesFor = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { TorrentEngine.setSelectedFiles(target.id, selection) }
                        message = if (ok) "Downloading ${selection.size} of ${fileList.size} files." else "Could not change the file selection."
                    }
                }, enabled = chosen.isNotEmpty()) { Text("Download selected") }
            },
            dismissButton = { TextButton(onClick = { filesFor = null }) { Text("Cancel") } },
        )
    }

    removeFor?.let { target ->
        AlertDialog(
            onDismissRequest = { removeFor = null },
            title = { Text("Stop and remove?") },
            text = { Text("${target.name} will be stopped and its downloaded data deleted from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    removeFor = null
                    scope.launch {
                        withContext(Dispatchers.IO) { TorrentEngine.removeTorrentAndData(target.id) }
                        message = "Torrent removed."
                    }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removeFor = null }) { Text("Cancel") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val version = remember {
                        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
                    }
                    Text("Downloads · $version")
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Download authorized content", style = MaterialTheme.typography.titleLarge)
            Text("Add a magnet link or a .torrent file you have permission to download. Bookee stores downloads in its app folder on this device.", style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = magnet,
                onValueChange = { magnet = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Magnet link") },
                minLines = 2,
            )
            Button(
                onClick = {
                    startAfterDriveAuthorization(TorrentDownloadService.ACTION_START_MAGNET, TorrentDownloadService.EXTRA_MAGNET, magnet.trim())
                    magnet = ""
                },
                enabled = magnet.trim().startsWith("magnet:?", true) && !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Download, null)
                Text("  Add magnet download")
            }
            OutlinedButton(onClick = { torrentPicker.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Choose .torrent file")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { TorrentEngine.pauseAll() } }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Pause, null); Text(" Pause")
                }
                OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { TorrentEngine.resumeAll() } }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.PlayArrow, null); Text(" Resume")
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Download queue", style = MaterialTheme.typography.titleLarge)
            TorrentEngine.lastError?.let { error ->
                Text("Engine: $error", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (downloads.isEmpty()) {
                Text("No active or completed torrents in this session yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            } else {
                Text("${downloads.size} torrent${if (downloads.size == 1) "" else "s"} · updates every second", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                downloads.forEach { download ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(download.name, style = MaterialTheme.typography.titleSmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(download.status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                                Text(String.format(Locale.getDefault(), "%.1f%%", download.progress * 100f), style = MaterialTheme.typography.labelMedium)
                            }
                            download.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
                            LinearProgressIndicator(progress = { download.progress }, modifier = Modifier.fillMaxWidth())
                            val review = UploadReview.pending[download.id]
                            if (download.isComplete && review != null && review.decision != UploadReview.APPROVED) {
                                Button(onClick = { review.decision = UploadReview.PENDING; reviewing = download.id }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Review ${review.books.size} book${if (review.books.size == 1) "" else "s"} and upload")
                                }
                            } else if (download.isComplete) {
                                Button(onClick = { sendService(TorrentDownloadService.ACTION_UPLOAD_NOW) }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Upload to Drive now")
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            if (download.isPaused) TorrentEngine.resumeTorrent(download.id) else TorrentEngine.pauseTorrent(download.id)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(if (download.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause, null)
                                    Text(if (download.isPaused) " Resume" else " Pause")
                                }
                                OutlinedButton(
                                    enabled = download.hasMetadata,
                                    onClick = {
                                        scope.launch {
                                            val files = withContext(Dispatchers.IO) { TorrentEngine.listFiles(download.id) }
                                            if (files == null) {
                                                message = "File list is not available yet. Wait for the torrent metadata."
                                            } else {
                                                fileList = files
                                                chosen = files.filter { it.selected }.map { it.index }.toSet()
                                                filesFor = download
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text("Files") }
                                OutlinedButton(onClick = { removeFor = download }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Filled.Delete, null)
                                    Text(" Stop")
                                }
                            }
                            Text("${formatBytes(download.downloadedBytes)} / ${if (download.totalBytes > 0L) formatBytes(download.totalBytes) else "Size unknown"}", style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("↓ ${formatRate(download.downloadRate)}", style = MaterialTheme.typography.labelSmall)
                                Text("↑ ${formatRate(download.uploadRate)}", style = MaterialTheme.typography.labelSmall)
                                Text("${download.peers} peers", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Storage", style = MaterialTheme.typography.titleMedium)
                    Text("Files are saved to:", style = MaterialTheme.typography.bodySmall)
                    Text(TorrentEngine.downloadsFolder(context).absolutePath, style = MaterialTheme.typography.labelMedium)
                    if (!TorrentEngine.hasPublicStorage()) {
                        Text(
                            "That folder is private to Bookee. Allow file access to save into Download/Bookee instead, where any file manager can open it. Applies to the next download session.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedButton(onClick = {
                            val uri = Uri.parse("package:${context.packageName}")
                            try {
                                context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri))
                            } catch (e: Exception) {
                                context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Allow saving to Download/Bookee") }
                    }
                    var keep by remember { mutableStateOf(TorrentEngine.keepLocalCopy(context)) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = keep, onCheckedChange = { keep = it; TorrentEngine.setKeepLocalCopy(context, it) })
                        Text("Keep files on this device after the Drive upload", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Diagnostics", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Downloads are stored in Android/data/com.claybird.driveshelf/files/downloads/<id> and removed after a verified Drive upload.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    val crash = remember { mutableStateOf(CrashLog.last(context)) }
                    crash.value?.let { text ->
                        Text("Last crash:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                        Text(text.take(900), style = MaterialTheme.typography.labelSmall)
                        TextButton(onClick = { CrashLog.clear(context); crash.value = null }) { Text("Clear crash") }
                    }
                    Text(TorrentEngine.heartbeat, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    val log = TorrentEngine.recentLog()
                    if (log.isEmpty()) {
                        Text("No engine events yet.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Engine events:", style = MaterialTheme.typography.labelMedium)
                        log.takeLast(25).forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Import a completed file", style = MaterialTheme.typography.titleMedium)
                    Text("Choose an audiobook or ebook file on this device. Bookee will upload it to the matching Google Drive book folder and verify the upload before removing the temporary local copy.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = bookTitle, onValueChange = { bookTitle = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Book title / Drive folder") }, singleLine = true)
                    Button(onClick = { importPicker.launch(arrayOf("*/*")) }, enabled = bookTitle.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth()) {
                        Text("Choose completed file and import to Drive")
                    }
                }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
        }
    }
}
