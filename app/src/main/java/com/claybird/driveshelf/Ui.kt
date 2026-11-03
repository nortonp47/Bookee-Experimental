@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.claybird.driveshelf

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
}

@Composable
fun App(onSignIn: () -> Unit) {
    var screen by remember { mutableStateOf("library") }
    BackHandler(enabled = screen != "library") { screen = "library" }
    when (screen) {
        "player" -> PlayerScreen(onBack = { screen = "library" })
        "picker" -> PickerScreen(onDone = { screen = "library" })
        else -> LibraryScreen(
            onSignIn = onSignIn,
            onPickFolder = { screen = "picker" },
            onOpenPlayer = { screen = "player" },
        )
    }
}

@Composable
private fun LibraryScreen(onSignIn: () -> Unit, onPickFolder: () -> Unit, onOpenPlayer: () -> Unit) {
    val s by AppModel.state.collectAsState()
    val p by AppModel.player.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("DriveShelf") },
                actions = {
                    if (s.signedIn) {
                        IconButton(onClick = onPickFolder) { Icon(Icons.Filled.Folder, "Choose folder") }
                        IconButton(onClick = { AppModel.refreshLibrary() }, enabled = !s.busy) {
                            Icon(Icons.Filled.Refresh, "Rescan")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (p.hasMedia) {
                Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenPlayer)) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.bookTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = {
                            val c = AppModel.controller ?: return@IconButton
                            if (c.isPlaying) c.pause() else c.play()
                        }) {
                            Icon(if (p.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/pause")
                        }
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            s.message?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }

            when {
                !s.signedIn -> Centered {
                    Text("Stream audiobooks straight from your Google Drive.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onSignIn) { Text("Connect Google Drive") }
                }
                s.rootName == null -> Centered {
                    Text("Pick the Drive folder that holds your audiobooks.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onPickFolder) { Text("Choose folder") }
                }
                s.books.isEmpty() && !s.busy -> Centered {
                    Text("Nothing here yet.")
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = { AppModel.refreshLibrary() }) { Text("Scan ${s.rootName}") }
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(s.books, key = { it.id }) { book ->
                        BookRow(book, s.progress[book.id]) {
                            AppModel.play(book)
                            onOpenPlayer()
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun BookRow(book: Book, prog: Progress?, onClick: () -> Unit) {
    val sub = when {
        prog == null -> if (book.files.size == 1) "Not started" else "${book.files.size} parts"
        prog.finished -> "Finished"
        book.files.size == 1 -> fmt(prog.positionMs)
        else -> "Part ${prog.fileIndex + 1} of ${book.files.size} • ${fmt(prog.positionMs)}"
    }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(sub)
                if (prog != null && !prog.finished && book.files.size > 1) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(progress = { prog.fileIndex.toFloat() / book.files.size }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
    )
}

@Composable
private fun PlayerScreen(onBack: () -> Unit) {
    val p by AppModel.player.collectAsState()
    val c = AppModel.controller
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    var sleepMenu by remember { mutableStateOf(false) }

    LaunchedEffect(c) {
        while (true) {
            if (c != null) {
                if (!dragging) pos = c.currentPosition
                dur = c.duration.coerceAtLeast(0L)
            }
            delay(500)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Now playing") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(24.dp).fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(p.bookTitle, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            Text(
                if (p.count > 1) "${p.title}  (${p.index + 1}/${p.count})" else p.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(32.dp))

            Slider(
                value = pos.toFloat().coerceAtMost(maxOf(dur, 1L).toFloat()),
                onValueChange = { dragging = true; pos = it.toLong() },
                onValueChangeFinished = { c?.seekTo(pos); dragging = false },
                valueRange = 0f..maxOf(dur, 1L).toFloat(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(fmt(pos), style = MaterialTheme.typography.bodySmall)
                Text(fmt(dur), style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(16.dp))

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = { c?.seekToPreviousMediaItem() }) { Icon(Icons.Filled.SkipPrevious, "Previous file") }
                IconButton(onClick = { c?.seekBack() }) { Icon(Icons.Filled.Replay10, "Back 10 seconds") }
                FilledIconButton(
                    onClick = { if (c?.isPlaying == true) c.pause() else c?.play() },
                    modifier = Modifier.size(72.dp),
                ) {
                    if (p.isPlaying) Icon(Icons.Filled.Pause, "Pause", Modifier.size(40.dp))
                    else Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(40.dp))
                }
                IconButton(onClick = { c?.seekForward() }) { Icon(Icons.Filled.Forward30, "Forward 30 seconds") }
                IconButton(onClick = { c?.seekToNextMediaItem() }) { Icon(Icons.Filled.SkipNext, "Next file") }
            }
            Spacer(Modifier.height(24.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column {
                    OutlinedButton(onClick = { speedMenu = true }) { Text("${p.speed}x") }
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f).forEach { sp ->
                            DropdownMenuItem(text = { Text("${sp}x") }, onClick = { AppModel.setSpeed(sp); speedMenu = false })
                        }
                    }
                }
                Column {
                    OutlinedButton(onClick = { sleepMenu = true }) {
                        Icon(Icons.Filled.Bedtime, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(p.sleepLabel ?: "Sleep")
                    }
                    DropdownMenu(expanded = sleepMenu, onDismissRequest = { sleepMenu = false }) {
                        listOf(15, 30, 45, 60).forEach { m ->
                            DropdownMenuItem(text = { Text("$m minutes") }, onClick = { AppModel.setSleep(m); sleepMenu = false })
                        }
                        DropdownMenuItem(text = { Text("End of this file") }, onClick = { AppModel.setSleep(null, true); sleepMenu = false })
                        DropdownMenuItem(text = { Text("Off") }, onClick = { AppModel.setSleep(null); sleepMenu = false })
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerScreen(onDone: () -> Unit) {
    // Stack of (id, name). Starts at the top with two entry points.
    var stack by remember { mutableStateOf(listOf("root" to "My Drive")) }
    var folders by remember { mutableStateOf<List<DriveItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val current = stack.last()

    BackHandler { if (stack.size > 1) stack = stack.dropLast(1) else onDone() }

    LaunchedEffect(current.first) {
        loading = true
        error = null
        try {
            folders = withContext(Dispatchers.IO) { DriveApi.listFolders(current.first) }
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(current.second, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { if (stack.size > 1) stack = stack.dropLast(1) else onDone() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
            )
        },
        bottomBar = {
            if (current.first != "sharedWithMe") {
                Surface(tonalElevation = 3.dp) {
                    Button(
                        onClick = { AppModel.chooseRoot(current.first, current.second); onDone() },
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    ) { Text("Use “${current.second}” as my audiobook folder") }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (loading) CircularProgressIndicator(Modifier.padding(24.dp))
            error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
            LazyColumn(Modifier.fillMaxSize()) {
                if (stack.size == 1) {
                    item {
                        ListItem(
                            modifier = Modifier.clickable { stack = stack + ("sharedWithMe" to "Shared with me") },
                            headlineContent = { Text("Shared with me") },
                            leadingContent = { Icon(Icons.Filled.Folder, null) },
                        )
                    }
                }
                items(folders, key = { it.id }) { f ->
                    ListItem(
                        modifier = Modifier.clickable { stack = stack + (f.id to f.name) },
                        headlineContent = { Text(f.name) },
                        leadingContent = { Icon(Icons.Filled.Folder, null) },
                    )
                }
            }
        }
    }
}
