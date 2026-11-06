@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.claybird.driveshelf

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun App(onSignIn: () -> Unit) {
    var screen by remember { mutableStateOf("library") }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var reading by remember { mutableStateOf<Ebook?>(null) }
    BackHandler(enabled = screen != "library") { screen = "library" }
    when (screen) {
        "reader" -> reading?.let { ReaderScreen(it, onBack = { screen = "library"; AppModel.refreshEbookState() }) }
        "player" -> PlayerScreen(onBack = { screen = "library" })
        "picker" -> PickerScreen(onDone = { screen = "library" })
        "manage" -> ManageScreen(onBack = { screen = "library" })
        else -> LibraryScreen(
            onSignIn = onSignIn,
            onPickFolder = { screen = "picker" },
            onOpenPlayer = { screen = "player" },
            onManage = { screen = "manage" },
            tab = tab,
            onTab = { tab = it },
            onOpenBook = { reading = it; screen = "reader" },
        )
    }
}

@Composable
private fun Cover(book: Book?, title: String, size: Dp, onLongPress: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val version by Covers.version.collectAsState()
    val bmp by produceState<Bitmap?>(null, book?.id, version) {
        value = book?.let { Covers.bitmap(ctx, it) }
    }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
            .then(if (onLongPress != null) Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text(title.take(1).uppercase(), style = MaterialTheme.typography.headlineMedium)
        }
    }
}

@Composable
private fun LibraryScreen(
    onSignIn: () -> Unit, onPickFolder: () -> Unit, onOpenPlayer: () -> Unit, onManage: () -> Unit,
    tab: Int, onTab: (Int) -> Unit, onOpenBook: (Ebook) -> Unit,
) {
    val s by AppModel.state.collectAsState()
    val p by AppModel.player.collectAsState()
    var settings by remember { mutableStateOf(false) }

    var grid by remember { mutableStateOf(Store.libraryGrid) }
    var sortMode by remember { mutableStateOf(Store.sortMode) }
    var order by remember { mutableStateOf(Store.bookOrder) }
    var reordering by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var flippedId by remember { mutableStateOf<String?>(null) }

    // Default: books you're in the middle of first (most recent on top), the rest alphabetically.
    val sorted = remember(s.books, s.progress, s.hidden, sortMode, order) {
        val vis = s.books.filter { it.id !in s.hidden }
        when (sortMode) {
            "title" -> vis.sortedBy { it.title.lowercase() }
            "custom" -> {
                val idx = order.withIndex().associate { it.value to it.index }
                vis.sortedWith(compareBy<Book> { idx[it.id] ?: Int.MAX_VALUE }.thenBy { it.title.lowercase() })
            }
            else -> vis.sortedWith(
                compareByDescending<Book> { s.progress[it.id]?.takeIf { pr -> !pr.finished && !pr.unplayed }?.updatedAt ?: 0L }
                    .thenBy { it.title.lowercase() },
            )
        }
    }

    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var pendingSlot by remember { mutableStateOf<androidx.compose.ui.unit.IntOffset?>(null) }

    fun setSort(m: String) { sortMode = m; Store.sortMode = m }
    fun startRearranging() {
        val ids = sorted.map { it.id }
        order = ids + order.filter { it !in ids }
        Store.bookOrder = order
        setSort("custom")
        flippedId = null
        reordering = true
    }
    /** Finger moved while holding a tile: follow it, and swap places whenever it crosses another tile. */
    fun dragBy(book: Book, delta: androidx.compose.ui.geometry.Offset) {
        if (sortMode != "custom") {
            val ids = sorted.map { it.id }
            order = ids + order.filter { it !in ids }
            Store.bookOrder = order
            setSort("custom")
        }
        flippedId = null
        dragId = book.id
        dragOffset += delta
        val infos = gridState.layoutInfo.visibleItemsInfo
        val me = infos.firstOrNull { it.key == book.id } ?: return
        pendingSlot?.let { if (me.offset != it) return else pendingSlot = null }
        val cx = me.offset.x + me.size.width / 2f + dragOffset.x
        val cy = me.offset.y + me.size.height / 2f + dragOffset.y
        val target = infos.firstOrNull {
            it.key != book.id && cx >= it.offset.x && cx <= it.offset.x + it.size.width && cy >= it.offset.y && cy <= it.offset.y + it.size.height
        } ?: return
        val ids = sorted.map { it.id }.toMutableList()
        val from = ids.indexOf(book.id)
        val to = ids.indexOf(target.key as? String)
        if (from < 0 || to < 0) return
        ids.removeAt(from); ids.add(to, book.id)
        order = ids + order.filter { it !in ids }
        Store.bookOrder = order
        dragOffset += androidx.compose.ui.geometry.Offset((me.offset.x - target.offset.x).toFloat(), (me.offset.y - target.offset.y).toFloat())
        pendingSlot = target.offset
    }

    fun move(book: Book, delta: Int) {
        val ids = sorted.map { it.id }.toMutableList()
        val i = ids.indexOf(book.id)
        val j = i + delta
        if (i < 0 || j !in ids.indices) return
        ids.removeAt(i); ids.add(j, book.id)
        order = ids + order.filter { it !in ids }
        Store.bookOrder = order
    }

    val iv by AppModel.indexVersion.collectAsState()
    val sortedEbooks = remember(s.ebooks, s.ebookPos, s.hidden, iv) {
        fun titleOf(b: Ebook) = EbookStore.meta(b.id)?.title?.takeIf { it.isNotBlank() } ?: b.fileTitle
        s.ebooks.filter { it.id !in s.hidden }.sortedWith(
            compareByDescending<Ebook> { s.ebookPos[it.id]?.takeIf { p -> !p.finished }?.updatedAt ?: 0L }
                .thenBy { titleOf(it).lowercase() },
        )
    }

    var pickFor by remember { mutableStateOf<Book?>(null) }
    var chooseArt by remember { mutableStateOf(false) }
    pickFor?.let { b -> CoverPicker(b) { pickFor = null } }
    if (chooseArt) {
        AlertDialog(
            onDismissRequest = { chooseArt = false },
            title = { Text("Change artwork for…") },
            text = {
                LazyColumn {
                    items(sorted, key = { it.id }) { b ->
                        ListItem(
                            modifier = Modifier.clickable { chooseArt = false; pickFor = b },
                            leadingContent = { Cover(b, b.title, 40.dp) },
                            headlineContent = { Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chooseArt = false }) { Text("Cancel") } },
        )
    }
    if (settings) SettingsDialog(onDismiss = { settings = false }, onChangeArt = { settings = false; chooseArt = true })

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Bookee") },
                actions = {
                    if (tab == 0 && s.signedIn && s.books.isNotEmpty()) {
                        if (reordering) {
                            TextButton(onClick = { reordering = false }) { Text("Done") }
                        } else {
                            IconButton(onClick = { grid = !grid; Store.libraryGrid = grid; flippedId = null }) {
                                Icon(if (grid) Icons.Filled.ViewAgenda else Icons.Filled.GridView, if (grid) "List view" else "Tile view")
                            }
                            Box {
                                IconButton(onClick = { sortMenu = true }) { Icon(Icons.Filled.SwapVert, "Sort and reorder") }
                                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                    DropdownMenuItem(text = { Text((if (sortMode == "recent") "✓ " else "") + "Recently played first") }, onClick = { sortMenu = false; setSort("recent") })
                                    DropdownMenuItem(text = { Text((if (sortMode == "title") "✓ " else "") + "Title A–Z") }, onClick = { sortMenu = false; setSort("title") })
                                    DropdownMenuItem(text = { Text((if (sortMode == "custom") "✓ " else "") + "My order") }, onClick = { sortMenu = false; setSort("custom") })
                                    HorizontalDivider()
                                    DropdownMenuItem(text = { Text("Rearrange…") }, onClick = { sortMenu = false; startRearranging() })
                                }
                            }
                        }
                    }
                    if (s.signedIn) {
                        IconButton(onClick = onManage) { Icon(Icons.Filled.VisibilityOff, "Choose which books show") }
                        IconButton(onClick = onPickFolder) { Icon(Icons.Filled.Folder, "Choose folder") }
                        IconButton(onClick = { AppModel.refreshLibrary() }, enabled = !s.busy) {
                            Icon(Icons.Filled.Refresh, "Rescan")
                        }
                    }
                    IconButton(onClick = { settings = true }) { Icon(Icons.Filled.Settings, "Settings") }
                },
            )
        },
    ) { pad ->
      Box(Modifier.fillMaxSize()) {
        Column(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) {
            if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            s.message?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }

            val noRoot = s.rootName == null
            if (s.signedIn && !noRoot && (s.books.isNotEmpty() || s.ebooks.isNotEmpty())) {
                TabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, { onTab(0) }, text = { Text("Audiobooks (${sorted.size})") })
                    Tab(tab == 1, { onTab(1) }, text = { Text("Books (${sortedEbooks.size})") })
                }
            }
            when {
                !s.signedIn -> Centered {
                    Text("Stream audiobooks and read ebooks straight from your Google Drive.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onSignIn) { Text("Connect Google Drive") }
                }
                noRoot -> Centered {
                    Text("Pick the Drive folder that holds your audiobooks and ebooks.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onPickFolder) { Text("Choose folder") }
                }
                s.books.isEmpty() && s.ebooks.isEmpty() && !s.busy -> Centered {
                    Text("Nothing here yet.")
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = { AppModel.refreshLibrary() }) { Text("Scan ${s.rootName}") }
                }
                tab == 0 && s.books.isEmpty() -> Centered { Text("No audiobooks in this folder.") }
                tab == 0 && sorted.isEmpty() -> Centered {
                    Text("All audiobooks are hidden.")
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = onManage) { Text("Choose which books show") }
                }
                tab == 0 && grid -> LazyVerticalGrid(
                    GridCells.Adaptive(112.dp), Modifier.fillMaxSize(), state = gridState,
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = if (p.hasMedia) 190.dp else 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    gridItems(sorted, key = { it.id }) { book ->
                        BookTile(
                            book, s.progress[book.id],
                            flipped = flippedId == book.id && !reordering,
                            reordering = reordering,
                            first = sorted.first().id == book.id, last = sorted.last().id == book.id,
                            onFlip = { flippedId = if (flippedId == book.id) null else book.id },
                            onMove = { d -> move(book, d) },
                            dragging = dragId == book.id, dragOffset = if (dragId == book.id) dragOffset else androidx.compose.ui.geometry.Offset.Zero,
                            onPlay = { AppModel.play(book); onOpenPlayer() },
                            onDrag = { d -> dragBy(book, d) },
                            onDragEnd = { dragId = null; dragOffset = androidx.compose.ui.geometry.Offset.Zero; pendingSlot = null },
                        )
                    }
                }
                tab == 0 -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = if (p.hasMedia) 190.dp else 0.dp)) {
                    items(sorted, key = { it.id }) { book ->
                        if (reordering) {
                            ReorderRow(book, sorted.first().id == book.id, sorted.last().id == book.id) { d -> move(book, d) }
                        } else {
                            BookRow(book, s.progress[book.id]) {
                                AppModel.play(book)
                                onOpenPlayer()
                            }
                        }
                        HorizontalDivider()
                    }
                }
                s.ebooks.isEmpty() -> Centered { Text("No ebooks in this folder.\nEPUB, PDF, MOBI/AZW3, FB2, CBZ/CBR, DOCX, TXT and more are supported.") }
                sortedEbooks.isEmpty() -> Centered {
                    Text("All books are hidden.")
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = onManage) { Text("Choose which books show") }
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = if (p.hasMedia) 190.dp else 0.dp)) {
                    items(sortedEbooks, key = { it.id }) { book ->
                        EbookRow(book, s.ebookPos[book.id], book.id in s.ebookPins) { onOpenBook(book) }
                        HorizontalDivider()
                    }
                }
            }
        }
        if (p.hasMedia) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                // Frosted wash: the list fades out behind the controls instead of ending in a hard edge.
                Box(
                    Modifier.matchParentSize().background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.45f to MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
                            1f to MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                        ),
                    ),
                )
                Surface(color = Color.Transparent, tonalElevation = 0.dp, modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 22.dp)) {
                        // On narrow screens the card shrinks to just the cover so it never touches the skip button.
                        val compact = maxWidth < 380.dp
                        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconButton(onClick = { AppModel.skipBack() }, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.Filled.FastRewind, "Back ${Store.skipBackSec} seconds", Modifier.size(30.dp))
                            }
                            FilledIconButton(
                                onClick = {
                                    val c = AppModel.controller ?: return@FilledIconButton
                                    if (c.isPlaying) c.pause() else c.play()
                                },
                                modifier = Modifier.size(72.dp),
                                shape = CircleShape,
                            ) {
                                Icon(if (p.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/pause", Modifier.size(42.dp))
                            }
                            IconButton(onClick = { AppModel.skipForward() }, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.Filled.FastForward, "Forward ${Store.skipForwardSec} seconds", Modifier.size(30.dp))
                            }
                        }
                        Surface(
                            modifier = Modifier.align(Alignment.BottomEnd).width(if (compact) 44.dp else 100.dp).clip(RoundedCornerShape(12.dp)).clickable {
                                AppModel.currentBook()?.let { AppModel.play(it) }
                                onOpenPlayer()
                            },
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = 8.dp,
                        ) {
                            Row(Modifier.padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Cover(AppModel.currentBook(), p.bookTitle, if (compact) 34.dp else 30.dp)
                                if (!compact) {
                                    Spacer(Modifier.width(5.dp))
                                    Text(p.bookTitle, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
      }
    }
}

@Composable
private fun ManageScreen(onBack: () -> Unit) {
    val s by AppModel.state.collectAsState()
    var query by remember { mutableStateOf("") }
    val iv by AppModel.indexVersion.collectAsState()
    class Row2(val id: String, val title: String, val kind: String, val book: Book?, val ebook: Ebook?)
    val all = remember(s.books, s.ebooks, iv) {
        (s.books.map { Row2(it.id, it.title, "Audiobook", it, null) } +
            s.ebooks.map { Row2(it.id, EbookStore.meta(it.id)?.title?.takeIf { t -> t.isNotBlank() } ?: it.fileTitle, "Book \u2022 " + it.format.uppercase(), null, it) })
            .sortedBy { it.title.lowercase() }
    }
    val shown = remember(all, query) {
        if (query.isBlank()) all else all.filter { it.title.contains(query.trim(), ignoreCase = true) }
    }
    val visibleCount = all.count { it.id !in s.hidden }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Choose your books") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text(
                "$visibleCount of ${all.size} books show in your library. This is saved to your own Google account, so it does not change anyone else's view of the shared folder.",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search titles") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { AppModel.setHidden(shown.map { it.id }, false) }) {
                    Text(if (query.isBlank()) "Show all" else "Show these")
                }
                OutlinedButton(onClick = { AppModel.setHidden(shown.map { it.id }, true) }) {
                    Text(if (query.isBlank()) "Hide all" else "Hide these")
                }
            }
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it.id }) { book ->
                    val visible = book.id !in s.hidden
                    ListItem(
                        modifier = Modifier.clickable { AppModel.setHidden(listOf(book.id), visible) },
                        leadingContent = { if (book.book != null) Cover(book.book, book.title, 44.dp) else EbookCover(book.ebook!!, 44.dp) },
                        headlineContent = { Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(book.kind, style = MaterialTheme.typography.bodySmall) },
                        trailingContent = { Checkbox(checked = visible, onCheckedChange = { AppModel.setHidden(listOf(book.id), !it) }) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun CoverThumb(c: Covers.Candidate, onPick: () -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, c.value) { value = Covers.previewBitmap(ctx, c) }
    Column(Modifier.clickable(onClick = onPick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            val b = bmp
            if (b != null) Image(b.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        Text(c.label, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private class PendingArt(val cand: Covers.Candidate?, val bytes: ByteArray?)

/** Pick artwork for one book: images in its Drive folder, Apple's audiobook catalog, audiobookcovers.com, or a photo from the phone. */
@Composable
private fun CoverPicker(book: Book, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(Covers.defaultQuery(book)) }
    var results by remember { mutableStateOf<List<Covers.Candidate>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var nonce by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<PendingArt?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var keepUrl by remember { mutableStateOf<String?>(null) }
    val latest by androidx.compose.runtime.rememberUpdatedState(results)
    val keep by androidx.compose.runtime.rememberUpdatedState(keepUrl)
    LaunchedEffect(nonce) {
        loading = true
        results = Covers.candidates(book, query)
        loading = false
    }
    // Preview images are temporary: remove them all when the picker closes, except one you kept for this phone.
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { latest.forEach { if (it.value != keep) Covers.forget(ctx, it) } }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes != null) withContext(Dispatchers.Main) { pending = PendingArt(null, bytes) }
        }
    }

    fun saveForEveryone(art: PendingArt) {
        scope.launch {
            saving = true; error = null
            try {
                val bytes = art.bytes ?: art.cand?.let { Covers.fetchBytes(it) } ?: throw java.io.IOException("Couldn't download that image.")
                val ok = kotlin.coroutines.suspendCoroutine<Boolean> { cont ->
                    val ask = AppModel.requestWriteAccess
                    if (ask == null) cont.resumeWith(Result.success(false)) else ask { cont.resumeWith(Result.success(it)) }
                }
                if (!ok) throw java.io.IOException("Google access for saving wasn't approved.")
                val mime = PubUtil.sniffImage(bytes) ?: "image/jpeg"
                val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                val loose = book.files.size == 1 && book.files[0].id == book.id
                val parent = if (loose) (Store.rootId ?: throw java.io.IOException("No library folder chosen.")) else book.id
                val name = if (loose) "${book.title}.$ext" else "cover.$ext"
                val id = withContext(Dispatchers.IO) { DriveApi.uploadFile(parent, name, bytes, mime) }
                AppModel.setBookCover(book, id)
                pending = null
                onDismiss()
            } catch (e: Exception) {
                error = e.message ?: "Couldn't save the artwork."
            } finally {
                saving = false
            }
        }
    }

    pending?.let { art ->
        AlertDialog(
            onDismissRequest = { if (!saving) pending = null },
            title = { Text("Use this artwork?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Save for everyone puts it in this book's Drive folder as a cover image, so every app reading the folder shows it. It isn't kept on this phone beyond the small cover thumbnail the app caches for every book.")
                    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = {
                        if (art.bytes != null) {
                            if (Covers.saveLocal(ctx, book.id, art.bytes)) Covers.choose(book, CoverChoice("local", book.id))
                        } else art.cand?.let { c -> keepUrl = c.value; Covers.choose(book, CoverChoice(c.kind, c.value)) }
                        pending = null; onDismiss()
                    }, enabled = !saving) { Text("Just this phone") }
                }
            },
            confirmButton = { TextButton(onClick = { saveForEveryone(art) }, enabled = !saving) { Text("Save for everyone") } },
            dismissButton = { TextButton(onClick = { pending = null; error = null }, enabled = !saving) { Text("Cancel") } },
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().height(620.dp).padding(horizontal = 16.dp)) {
            Text("Artwork for ${book.title}", style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    query, { query = it }, singleLine = true, label = { Text("Search title or series") }, modifier = Modifier.weight(1f),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { nonce++ }),
                )
                Button(onClick = { nonce++ }, modifier = Modifier.padding(start = 8.dp)) { Text("Search") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                OutlinedButton(onClick = { gallery.launch("image/*") }) { Text("From phone") }
                OutlinedButton(onClick = { Covers.choose(book, CoverChoice("none", "")); onDismiss() }) { Text("No artwork") }
                OutlinedButton(onClick = { Covers.choose(book, null); onDismiss() }) { Text("Automatic") }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (results.isEmpty()) Text("Nothing found. Try fewer words, or just the series name.", Modifier.padding(8.dp))
            LazyVerticalGrid(GridCells.Fixed(3), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                gridItems(results, key = { it.kind + it.value }) { c ->
                    CoverThumb(c) {
                        if (c.kind == "drive") { Covers.choose(book, CoverChoice(c.kind, c.value)); onDismiss() }
                        else pending = PendingArt(c, null)
                    }
                }
            }
        }
    }
}

@Composable
private fun EbookCover(book: Ebook, size: Dp) {
    val ctx = LocalContext.current
    val version by EbookCovers.version.collectAsState()
    val bmp by produceState<Bitmap?>(null, book.id, version) {
        value = withContext(Dispatchers.IO) { EbookCovers.bitmap(ctx, book.id) }
    }
    val title = EbookStore.meta(book.id)?.title ?: book.fileTitle
    Box(
        Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.tertiaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Text(title.take(1).uppercase(), style = MaterialTheme.typography.headlineMedium)
    }
}

@Composable
private fun EbookRow(book: Ebook, pos: EbookPos?, pinned: Boolean, onClick: () -> Unit) {
    val downloading by AppModel.ebookDownloading.collectAsState()
    val version by EbookCovers.version.collectAsState()
    val meta = remember(book.id, version) { EbookStore.meta(book.id) }
    val title = meta?.title?.takeIf { it.isNotBlank() } ?: book.fileTitle
    val sub = when {
        pos == null -> "Not started"
        pos.finished -> "Finished"
        else -> "${(pos.overall * 100).toInt()}% read"
    }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { EbookCover(book, 56.dp) },
        headlineContent = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(listOfNotNull(meta?.author, book.format.uppercase(), sub).joinToString(" \u2022 "), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (pos != null && !pos.finished) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(progress = { pos.overall.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        trailingContent = {
            IconButton(onClick = { AppModel.toggleEbookPin(book) }) {
                when {
                    book.id in downloading -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    pinned -> Icon(Icons.Filled.DownloadDone, "Saved offline. Tap to remove.")
                    else -> Icon(Icons.Filled.Download, "Save offline")
                }
            }
        },
    )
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
private fun ReorderRow(book: Book, first: Boolean, last: Boolean, onMove: (Int) -> Unit) {
    ListItem(
        leadingContent = { Cover(book, book.title, 56.dp) },
        headlineContent = { Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        trailingContent = {
            Row {
                IconButton(onClick = { onMove(-1) }, enabled = !first) { Icon(Icons.Filled.ArrowUpward, "Move up") }
                IconButton(onClick = { onMove(1) }, enabled = !last) { Icon(Icons.Filled.ArrowDownward, "Move down") }
            }
        },
    )
}

/** A book on the shelf. Tap the cover and it flips over to show the title and a Play / Resume button. */
@Composable
private fun BookTile(
    book: Book, prog: Progress?, flipped: Boolean, reordering: Boolean, first: Boolean, last: Boolean,
    dragging: Boolean, dragOffset: androidx.compose.ui.geometry.Offset,
    onFlip: () -> Unit, onMove: (Int) -> Unit, onPlay: () -> Unit,
    onDrag: (androidx.compose.ui.geometry.Offset) -> Unit, onDragEnd: () -> Unit,
) {
    val curDrag by androidx.compose.runtime.rememberUpdatedState(onDrag)
    val curEnd by androidx.compose.runtime.rememberUpdatedState(onDragEnd)
    var moved by remember { mutableStateOf(0f) }
    val ctx = LocalContext.current
    val version by Covers.version.collectAsState()
    val bmp by produceState<Bitmap?>(null, book.id, version) { value = Covers.bitmap(ctx, book) }
    val rot by androidx.compose.animation.core.animateFloatAsState(
        if (flipped) 180f else 0f, androidx.compose.animation.core.tween(450), label = "flip",
    )
    val offline by Offline.done.collectAsState()
    val iv by AppModel.indexVersion.collectAsState()
    val started = prog != null && !prog.finished && !prog.unplayed
    val stats = remember(book, prog, iv) { if (started) Store.bookStats(book, prog!!.fileIndex, prog.positionMs, null) else null }
    val status = when {
        prog == null || prog.unplayed -> "Not started"
        prog.finished -> "Finished"
        stats?.remainingMs != null -> "${(stats.fraction * 100).toInt()}% • ${fmtLeft(stats.remainingMs)} left"
        else -> "In progress"
    }
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier.zIndex(if (dragging) 1f else 0f).graphicsLayer {
            if (dragging) {
                translationX = dragOffset.x; translationY = dragOffset.y
                scaleX = 1.07f; scaleY = 1.07f; alpha = 0.92f
            }
        },
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f)
                .pointerInput(book.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { moved = 0f },
                        onDrag = { change, amount -> change.consume(); moved += amount.getDistance(); curDrag(androidx.compose.ui.geometry.Offset(amount.x, amount.y)) },
                        // Held without moving: show the quick menu. Moved: it was a drag-to-reorder.
                        onDragEnd = { if (moved < 12f) menu = true; curEnd() },
                        onDragCancel = { curEnd() },
                    )
                }
                .graphicsLayer { rotationY = rot; cameraDistance = 14f * density }
                .shadow(6.dp, shape).clip(shape)
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .clickable(enabled = !reordering, onClick = onFlip),
        ) {
            if (rot <= 90f) {
                val b = bmp
                if (b != null) Image(b.asImageBitmap(), book.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(book.title.take(1).uppercase(), style = MaterialTheme.typography.headlineMedium)
                }
                if (stats != null && !reordering) {
                    Text(
                        "${(stats.fraction * 100).toInt()}%",
                        color = Color.White, style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                            .background(Color(0xB3000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (reordering) {
                    Row(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { onMove(-1) }, enabled = !first) { Icon(Icons.Filled.ChevronLeft, "Move earlier", tint = Color.White) }
                        IconButton(onClick = { onMove(1) }, enabled = !last) { Icon(Icons.Filled.ChevronRight, "Move later", tint = Color.White) }
                    }
                }
            } else {
                val ink = MaterialTheme.colorScheme.onSecondaryContainer
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides ink) {
                    Box(Modifier.fillMaxSize().graphicsLayer { rotationY = 180f }.padding(8.dp)) {
                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(book.title, color = ink, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            Text(status, color = ink, style = MaterialTheme.typography.labelSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            Button(
                                onClick = onPlay,
                                modifier = Modifier.fillMaxWidth().height(36.dp),
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                contentPadding = PaddingValues(0.dp),
                            ) {
                                Text(
                                    if (started) "Resume" else if (prog?.finished == true) "Replay" else "Play",
                                    color = MaterialTheme.colorScheme.onPrimary, fontSize = 13.sp, maxLines = 1, softWrap = false,
                                )
                            }
                        }
                        var backMenu by remember { mutableStateOf(false) }
                        Box(Modifier.align(Alignment.TopEnd)) {
                            IconButton(onClick = { backMenu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.MoreVert, "More", Modifier.size(20.dp), tint = ink) }
                            DropdownMenu(expanded = backMenu, onDismissRequest = { backMenu = false }) {
                                DropdownMenuItem(text = { Text("Mark as finished") }, onClick = { menu = false; AppModel.markFinished(book) })
                                DropdownMenuItem(text = { Text("Mark as unplayed") }, onClick = { menu = false; AppModel.markUnplayed(book) })
                                DropdownMenuItem(
                                    text = { Text(if (book.id in offline) "Remove offline copy" else "Save offline") },
                                    onClick = { menu = false; AppModel.togglePin(book) },
                                )
                            }
                        }
                    }
                }
            }
        }
        // Hold a tile without dragging: quick actions.
        Box {
            DropdownMenu(expanded = menu && !flipped, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Mark as finished") }, onClick = { menu = false; AppModel.markFinished(book) })
                DropdownMenuItem(text = { Text("Mark as unplayed") }, onClick = { menu = false; AppModel.markUnplayed(book) })
                DropdownMenuItem(
                    text = { Text(if (book.id in offline) "Remove offline copy" else "Save offline") },
                    onClick = { menu = false; AppModel.togglePin(book) },
                )
            }
        }
    }
}

@Composable
private fun BookRow(book: Book, prog: Progress?, onClick: () -> Unit) {
    val downloads by Offline.progress.collectAsState()
    val offline by Offline.done.collectAsState()

    val iv by AppModel.indexVersion.collectAsState()
    val stats = remember(book, prog, iv) {
        if (prog != null && !prog.finished && !prog.unplayed) Store.bookStats(book, prog.fileIndex, prog.positionMs, null) else null
    }
    val sub = when {
        prog == null || prog.unplayed -> if (book.files.size == 1) "Not started" else "${book.files.size} parts"
        prog.finished -> "Finished"
        stats?.remainingMs != null -> "${(stats.fraction * 100).toInt()}% • ${if (stats.exact) "" else "~"}${fmtLeft(stats.remainingMs)} left"
        book.files.size == 1 -> fmt(prog.positionMs)
        else -> "Part ${prog.fileIndex + 1} of ${book.files.size} • ${fmt(prog.positionMs)}"
    }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Cover(book, book.title, 56.dp) },
        headlineContent = { Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(sub)
                if (stats != null) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(progress = { stats.fraction }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        trailingContent = {
            val dl = downloads[book.id]
            var menu by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Mark as finished") }, onClick = { menu = false; AppModel.markFinished(book) })
                        DropdownMenuItem(text = { Text("Mark as unplayed") }, onClick = { menu = false; AppModel.markUnplayed(book) })
                    }
                }
                IconButton(onClick = { AppModel.togglePin(book) }) {
                    when {
                        dl != null -> CircularProgressIndicator(progress = { dl }, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        book.id in offline -> Icon(Icons.Filled.DownloadDone, "Saved offline. Tap to remove.")
                        else -> Icon(Icons.Filled.Download, "Save offline")
                    }
                }
            }
        },
    )
}

@Composable
private fun SettingsDialog(onDismiss: () -> Unit, onChangeArt: () -> Unit) {
    var back by remember { mutableIntStateOf(Store.skipBackSec) }
    var fwd by remember { mutableIntStateOf(Store.skipForwardSec) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Skip buttons") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Back")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(10, 15, 30).forEach { v ->
                        FilterChip(selected = back == v, onClick = { back = v; Store.skipBackSec = v }, label = { Text("${v}s") })
                    }
                }
                Text("Forward")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60).forEach { v ->
                        FilterChip(selected = fwd == v, onClick = { fwd = v; Store.skipForwardSec = v }, label = { Text("${v}s") })
                    }
                }
                Text("Headset and notification buttons pick this up next time the app starts.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onChangeArt, modifier = Modifier.fillMaxWidth()) { Text("Change book artwork…") }
                var online by remember { mutableStateOf(Store.onlineCovers) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Find missing covers online")
                        Text("Sends only the book title to audiobookcovers.com", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = online, onCheckedChange = { online = it; Store.onlineCovers = it; Covers.bump() })
                }
                var bg by remember { mutableStateOf(EbookStore.indexInBackground) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Read ebook titles and covers")
                        Text("Downloads each ebook once, on Wi-Fi only, to pull out its cover", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = bg, onCheckedChange = { bg = it; EbookStore.indexInBackground = it })
                }
            }
        },
    )
}

@Composable
private fun SkipButton(back: Boolean, seconds: Int, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick, modifier = Modifier.size(60.dp)) {
            Icon(if (back) Icons.Filled.FastRewind else Icons.Filled.FastForward, if (back) "Back $seconds seconds" else "Forward $seconds seconds", Modifier.size(40.dp))
        }
        Text("${seconds}s", style = MaterialTheme.typography.labelMedium)
    }
}

/** Dark palette pulled from the cover: deep background tone from its darkest rich colour, accent from its most vivid. */
private fun artScheme(b: Bitmap): ColorScheme {
    val pal = androidx.palette.graphics.Palette.from(b).maximumColorCount(24).generate()
    val seed = pal.getDarkMutedColor(pal.getDarkVibrantColor(pal.getDominantColor(0xFF2A2A2A.toInt())))
    val acc = pal.getVibrantColor(pal.getLightVibrantColor(pal.getDominantColor(0xFFBBBBBB.toInt())))
    fun tone(c: Int, sMax: Float, l: Float, sMin: Float = 0f): Color {
        val h = FloatArray(3)
        androidx.core.graphics.ColorUtils.colorToHSL(c, h)
        h[1] = h[1].coerceIn(sMin, sMax)
        h[2] = l
        return Color(androidx.core.graphics.ColorUtils.HSLToColor(h))
    }
    val bg = tone(seed, 0.55f, 0.10f)
    val bg2 = tone(seed, 0.5f, 0.15f)
    val bg3 = tone(seed, 0.5f, 0.21f)
    val primary = tone(acc, 1f, 0.72f, 0.45f)
    return darkColorScheme(
        primary = primary, onPrimary = Color(0xFF111111),
        primaryContainer = tone(acc, 0.8f, 0.30f, 0.3f), onPrimaryContainer = Color.White,
        secondary = primary, secondaryContainer = bg3, onSecondaryContainer = Color.White,
        background = bg, onBackground = Color.White,
        surface = bg, onSurface = Color.White, onSurfaceVariant = Color(0xFFD6D6D6), surfaceVariant = bg3,
        surfaceContainerLow = bg2, surfaceContainer = bg2, surfaceContainerHigh = bg3, surfaceContainerHighest = bg3,
        outline = Color(0x99FFFFFF), outlineVariant = Color(0x33FFFFFF),
    )
}

@Composable
private fun PlayerScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val p by AppModel.player.collectAsState()
    val s by AppModel.state.collectAsState()
    val version by Covers.version.collectAsState()
    val book = s.books.firstOrNull { it.id == p.bookId }
    val art by produceState<Bitmap?>(null, book?.id, version) { value = book?.let { Covers.bitmap(ctx, it) } }
    val scheme by produceState<ColorScheme?>(null, art) {
        value = art?.let { b -> withContext(Dispatchers.Default) { runCatching { artScheme(b) }.getOrNull() } }
    }
    MaterialTheme(colorScheme = scheme ?: MaterialTheme.colorScheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
        PlayerContent(onBack, art)
    }
}

@Composable
private fun PlayerContent(onBack: () -> Unit, art: Bitmap?) {
    val p by AppModel.player.collectAsState()
    val s by AppModel.state.collectAsState()
    val c = AppModel.controller
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    var sleepMenu by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(false) }
    val book = s.books.firstOrNull { it.id == p.bookId }
    val iv by AppModel.indexVersion.collectAsState()
    val fileId = book?.files?.getOrNull(p.index)?.id
    val chapters = remember(fileId, iv) { fileId?.let { Store.chapters(it) } ?: emptyList() }
    val chapterIdx = if (chapters.size >= 2) Store.chapterAt(chapters, pos) else -1

    LaunchedEffect(c) {
        while (true) {
            if (c != null) {
                if (!dragging) pos = c.currentPosition
                dur = c.duration.coerceAtLeast(0L)
            }
            delay(500)
        }
    }

    if (sheet && book != null) {
        ModalBottomSheet(onDismissRequest = { sheet = false }) {
            val marks = s.bookmarks.filter { it.bookId == book.id }
            LazyColumn(Modifier.padding(bottom = 24.dp)) {
                if (chapters.size >= 2) {
                    item { Text("Chapters", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium) }
                    items(chapters.size) { i ->
                        ListItem(
                            modifier = Modifier.clickable { AppModel.seekInFile(chapters[i].startMs); sheet = false },
                            headlineContent = { Text(chapters[i].title.ifBlank { "Chapter ${i + 1}" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(fmt(chapters[i].startMs)) },
                            trailingContent = if (i == chapterIdx) ({ Text("Playing") }) else null,
                        )
                    }
                }
                item { Text("Bookmarks", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium) }
                if (marks.isEmpty()) item { Text("None yet. Tap the bookmark button while listening.", Modifier.padding(horizontal = 16.dp)) }
                items(marks, key = { it.id }) { m ->
                    ListItem(
                        modifier = Modifier.clickable { AppModel.jumpTo(m.fileIndex, m.positionMs); sheet = false },
                        headlineContent = { Text(m.label) },
                        trailingContent = {
                            IconButton(onClick = { AppModel.deleteBookmark(m.id) }) { Icon(Icons.Filled.Delete, "Delete bookmark") }
                        },
                    )
                }
                if (book.files.size > 1) {
                    item { Text("Parts", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium) }
                    items(book.files.size) { i ->
                        ListItem(
                            modifier = Modifier.clickable { AppModel.jumpTo(i, 0L); sheet = false },
                            headlineContent = { Text(book.files[i].name.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = if (i == p.index) ({ Text("Playing") }) else null,
                        )
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(horizontal = 18.dp).fillMaxSize(),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The cover takes whatever height is left after the controls, as large as it can be while staying square.
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val side = minOf(maxWidth, maxHeight)
                Box(
                    Modifier.size(side).shadow(18.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    val b = art
                    if (b != null) Image(b.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Text(p.bookTitle.take(1).uppercase(), style = MaterialTheme.typography.displayLarge)
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(p.bookTitle, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            Text(
                if (p.count > 1) "${p.title}  (${p.index + 1}/${p.count})" else p.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (book != null) {
                val st = Store.bookStats(book, p.index, pos, dur.takeIf { it > 0 })
                Spacer(Modifier.height(4.dp))
                Text(
                    if (st.remainingMs != null) "${(st.fraction * 100).toInt()}% • ${if (st.exact) "" else "~"}${fmtLeft(st.remainingMs)} left in book" else "${(st.fraction * 100).toInt()}% of book",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(Modifier.height(24.dp))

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
            Spacer(Modifier.height(12.dp))

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = { AppModel.previous() }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.SkipPrevious, "Previous chapter or file", Modifier.size(34.dp)) }
                SkipButton(back = true, seconds = Store.skipBackSec) { AppModel.skipBack() }
                FilledIconButton(
                    onClick = { if (c?.isPlaying == true) c.pause() else c?.play() },
                    modifier = Modifier.size(96.dp),
                    shape = CircleShape,
                ) {
                    if (p.isPlaying) Icon(Icons.Filled.Pause, "Pause", Modifier.size(56.dp))
                    else Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(56.dp))
                }
                SkipButton(back = false, seconds = Store.skipForwardSec) { AppModel.skipForward() }
                IconButton(onClick = { AppModel.next() }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.SkipNext, "Next chapter or file", Modifier.size(34.dp)) }
            }
            Spacer(Modifier.height(20.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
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
                IconButton(onClick = { AppModel.addBookmark() }, modifier = Modifier.size(48.dp)) { Icon(Icons.Filled.BookmarkAdd, "Add bookmark", Modifier.size(28.dp)) }
                IconButton(onClick = { sheet = true }, modifier = Modifier.size(48.dp)) { Icon(Icons.Filled.Bookmarks, "Bookmarks and parts", Modifier.size(28.dp)) }
            }
            Spacer(Modifier.height(12.dp))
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
