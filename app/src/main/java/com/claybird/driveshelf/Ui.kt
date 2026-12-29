@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.claybird.driveshelf

import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.lazy.grid.items as gridItems

@Composable
fun App(onSignIn: () -> Unit) {
    var screen by remember { mutableStateOf("library") }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var reading by remember { mutableStateOf<Ebook?>(null) }
    var alongFromPlayer by remember { mutableStateOf(false) }
    BackHandler(enabled = screen != "library") { screen = "library" }
    // The reader hides the system bars; make sure every other screen gets them (and their insets) back.
    val hostView = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(screen) {
        if (screen != "reader") {
            val w = (hostView.context as? android.app.Activity)?.window
            if (w != null) {
                androidx.core.view.WindowCompat.getInsetsController(w, hostView).show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                androidx.core.view.ViewCompat.requestApplyInsets(hostView)
                delay(350)
                androidx.core.view.ViewCompat.requestApplyInsets(hostView)
            }
        }
    }
    val prompts by AppModel.finishPrompts.collectAsState()
    val appState by AppModel.state.collectAsState()
    val promptBook = prompts.firstNotNullOfOrNull { id -> appState.books.firstOrNull { it.id == id } }
    if (promptBook != null) FinishedOfflineDialog(promptBook)
    when (screen) {
        "reader" -> reading?.let {
            ReaderScreen(it, onBack = {
                screen = if (alongFromPlayer) "player" else "library"
                alongFromPlayer = false
                AppModel.readAlong.value = false
                AppModel.refreshEbookState()
            })
        }
        "player" -> PlayerScreen(onBack = { screen = "library" }, onReadAlong = { e ->
            AppModel.readAlong.value = true
            alongFromPlayer = true
            reading = e
            screen = "reader"
        })
        "picker" -> PickerScreen(onDone = { screen = "library" })
        "manage" -> ManageScreen(onBack = { screen = "library" })
        "discover" -> DiscoveryScreen(onBack = { screen = "library" })
        "downloads" -> TorrentScreen(onBack = { screen = "library" })
        "tidy" -> TidyScreen(onBack = { screen = "library" })
        "fixart" -> FixArtworkScreen(onBack = { screen = "library" })
        else -> LibraryScreen(
            onSignIn = onSignIn,
            onPickFolder = { screen = "picker" },
            onOpenPlayer = { screen = "player" },
            onManage = { screen = "manage" },
            onDiscover = { screen = "discover" },
            onDownloads = { screen = "downloads" },
            onTidy = { screen = "tidy" },
            onFixArt = { screen = "fixart" },
            tab = tab,
            onTab = { tab = it },
            onOpenBook = { reading = it; screen = "reader" },
        )
    }
}

/** Shown after a book with an offline copy is finished: offer to free the space. */
@Composable
private fun FinishedOfflineDialog(book: Book) {
    val ctx = LocalContext.current
    var rememberChoice by remember { mutableStateOf(false) }
    fun answer(remove: Boolean, save: Boolean) {
        if (save) Store.finishedOffline = if (remove) "always" else "never"
        if (remove) Offline.unpin(ctx, book)
        Store.removeFinishPrompt(book.id)
        AppModel.finishPrompts.value = Store.finishPrompts()
    }
    AlertDialog(
        onDismissRequest = { answer(false, false) },
        title = { Text("Finished “${book.title}”") },
        text = {
            Column {
                Text("Remove the offline copy to free up space on your phone?")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { rememberChoice = !rememberChoice }) {
                    Checkbox(checked = rememberChoice, onCheckedChange = { rememberChoice = it })
                    Text("Do this automatically from now on")
                }
            }
        },
        confirmButton = { TextButton(onClick = { answer(true, rememberChoice) }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { answer(false, rememberChoice) }) { Text("Keep") } },
    )
}

@Composable
internal fun Cover(book: Book?, title: String, size: Dp, onLongPress: (() -> Unit)? = null) {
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
    onSignIn: () -> Unit, onPickFolder: () -> Unit, onOpenPlayer: () -> Unit, onManage: () -> Unit, onDiscover: () -> Unit, onDownloads: () -> Unit, onTidy: () -> Unit, onFixArt: () -> Unit,
    tab: Int, onTab: (Int) -> Unit, onOpenBook: (Ebook) -> Unit,
) {
    val s by AppModel.state.collectAsState()
    val p by AppModel.player.collectAsState()
    var settings by remember { mutableStateOf(false) }

    var grid by remember { mutableStateOf(Store.libraryGrid) }
    var sortMode by remember { mutableStateOf(Store.sortMode) }
    var order by remember { mutableStateOf(Store.bookOrder) }
    var shelves by remember { mutableStateOf(Store.shelves) }
    var sortMenu by remember { mutableStateOf(false) }
    var flippedId by remember { mutableStateOf<String?>(null) }
    var openStackId by remember { mutableStateOf<String?>(null) }
    var renameId by remember { mutableStateOf<String?>(null) }

    fun saveShelves(l: List<Shelf>) { shelves = l; Store.shelves = l }
    fun setSort(m: String) { sortMode = m; Store.sortMode = m }

    val visible = remember(s.books, s.hidden) { s.books.filter { it.id !in s.hidden } }

    // What's on the shelf: loose books and stacks (series folders), in the chosen order.
    val entries = remember(visible, shelves, s.progress, sortMode, order) {
        val byId = visible.associateBy { it.id }
        val stacked = shelves.flatMap { it.bookIds }.toSet()
        val list = mutableListOf<Entry>()
        visible.filter { it.id !in stacked }.forEach { list += Entry(it.id, it.title, it, null, listOf(it)) }
        shelves.forEach { sh ->
            val bs = sh.bookIds.mapNotNull { byId[it] }
            if (bs.isNotEmpty()) list += Entry(sh.id, sh.name, null, sh, bs)
        }
        fun recent(e: Entry) = e.books.maxOf { b -> s.progress[b.id]?.takeIf { pr -> !pr.finished && !pr.unplayed }?.updatedAt ?: 0L }
        when (sortMode) {
            "title" -> list.sortedBy { it.title.lowercase() }
            "custom" -> {
                val idx = order.withIndex().associate { it.value to it.index }
                list.sortedWith(compareBy<Entry> { idx[it.id] ?: Int.MAX_VALUE }.thenBy { it.title.lowercase() })
            }
            else -> list.sortedWith(compareByDescending<Entry> { recent(it) }.thenBy { it.title.lowercase() })
        }
    }

    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var hoverKey by remember { mutableStateOf<String?>(null) }
    var hoverZone by remember { mutableStateOf(0) } // 1 = stack onto it, 2 = place before it, 3 = place after it

    var dragCenter by remember { mutableStateOf(Offset.Zero) }

    // Move mode: "Move..." in a book's menu, then tap where it should go. (Holding no longer drags; a hold always opens the menu.)
    var movingId by remember { mutableStateOf<String?>(null) }
    var placeFor by remember { mutableStateOf<Entry?>(null) }
    BackHandler(enabled = movingId != null) { movingId = null }
    /** While moving, a tap on a shelf item picks the destination instead of its normal action. */
    fun tapTarget(e: Entry): Boolean {
        if (movingId == null) return false
        if (e.id == movingId) movingId = null else placeFor = e
        return true
    }

    /** Works out what the dragged item is over, from where the finger is (not from where the item's slot is). */
    fun updateHover(e: Entry) {
        val cx = dragCenter.x
        val cy = dragCenter.y
        var key: String? = null
        var frac = 0.5f
        if (grid) {
            val t = gridState.layoutInfo.visibleItemsInfo.firstOrNull {
                it.key != e.id && cx >= it.offset.x && cx < it.offset.x + it.size.width && cy >= it.offset.y && cy < it.offset.y + it.size.height
            }
            if (t != null) { key = t.key as? String; frac = (cx - t.offset.x) / t.size.width }
        } else {
            val t = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key != e.id && cy >= it.offset && cy < it.offset + it.size }
            if (t != null) { key = t.key as? String; frac = (cy - t.offset) / t.size }
        }
        val target = entries.firstOrNull { it.id == key }
        hoverKey = target?.id
        hoverZone = when {
            target == null -> 0
            e.book != null && frac >= 0.25f && frac <= 0.75f -> 1
            frac < 0.5f -> 2
            else -> 3
        }
    }

    /** Finger moved while holding an item: it follows the finger, and whatever it is over lights up. */
    fun dragBy(e: Entry, delta: Offset) {
        flippedId = null
        if (dragKey != e.id) {
            dragKey = e.id
            dragCenter = if (grid) {
                gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == e.id }
                    ?.let { Offset(it.offset.x + it.size.width / 2f, it.offset.y + it.size.height / 2f) }
            } else {
                listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == e.id }
                    ?.let { Offset(0f, it.offset + it.size / 2f) }
            } ?: Offset.Zero
        }
        dragOffset += delta
        dragCenter += delta
        updateHover(e)
    }

    // Holding an item near the top or bottom edge scrolls the shelf; the item keeps following the finger.
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(dragKey) {
        if (dragKey == null) return@LaunchedEffect
        while (true) {
            delay(16)
            val e = entries.firstOrNull { it.id == dragKey } ?: break
            val h = (if (grid) gridState.layoutInfo.viewportSize.height else listState.layoutInfo.viewportSize.height).toFloat()
            val zone = with(density) { 100.dp.toPx() }
            val top = zone
            val bottom = h - with(density) { (if (p.hasMedia) 230.dp else 100.dp).toPx() }
            val y = dragCenter.y
            val speed = when {
                y < top -> -((top - y) / zone).coerceIn(0.15f, 1f) * 28f
                y > bottom -> ((y - bottom) / zone).coerceIn(0.15f, 1f) * 28f
                else -> 0f
            }
            if (speed != 0f) {
                val used = if (grid) gridState.scrollBy(speed) else listState.scrollBy(speed)
                if (used != 0f) {
                    dragOffset += Offset(0f, used)
                    updateHover(e)
                }
            }
        }
    }

    fun endDrag(e: Entry, moved: Boolean) {
        val hk = hoverKey
        val hz = hoverZone
        dragKey = null; dragOffset = Offset.Zero; hoverKey = null; hoverZone = 0
        if (!moved || hk == null) return
        val target = entries.firstOrNull { it.id == hk } ?: return
        val dragged = e.book
        if (hz == 1 && dragged != null) {
            val ts = target.stack
            val tb = target.book
            if (ts != null) {
                saveShelves(shelves.map { if (it.id == ts.id) it.copy(bookIds = it.bookIds + dragged.id) else it })
            } else if (tb != null) {
                val id = "st_" + System.currentTimeMillis().toString(36)
                saveShelves(shelves + Shelf(id, suggestStackName(tb.title, dragged.title), listOf(tb.id, dragged.id)))
                order = order.map { if (it == tb.id) id else it }.filter { it != dragged.id }
                Store.bookOrder = order
                renameId = id
            }
            return
        }
        // Placed between items: reorder (this switches the sort to "My order").
        if (sortMode != "custom") { order = entries.map { it.id }; Store.bookOrder = order; setSort("custom") }
        val ids = entries.map { it.id }.toMutableList()
        ids.remove(e.id)
        val ti = ids.indexOf(target.id)
        if (ti < 0) return
        ids.add(if (hz == 3) ti + 1 else ti, e.id)
        order = ids + order.filter { it !in ids }
        Store.bookOrder = order
    }

    /** Puts one shelf entry first or last (this switches the sort to "My order"). */
    fun moveEntry(id: String, toTop: Boolean) {
        if (sortMode != "custom") { order = entries.map { it.id }; Store.bookOrder = order; setSort("custom") }
        val ids = entries.map { it.id }.toMutableList()
        if (!ids.remove(id)) return
        if (toTop) ids.add(0, id) else ids.add(id)
        order = ids + order.filter { it !in ids }
        Store.bookOrder = order
    }

    fun ungroup(id: String) {
        saveShelves(shelves.filter { it.id != id })
        if (openStackId == id) openStackId = null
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
    var actionBook by remember { mutableStateOf<Book?>(null) }
    var actionStack by remember { mutableStateOf<String?>(null) }
    var chooseArt by remember { mutableStateOf(false) }
    pickFor?.let { b -> CoverPicker(b) { pickFor = null } }
    if (chooseArt) {
        AlertDialog(
            onDismissRequest = { chooseArt = false },
            title = { Text("Change artwork for…") },
            text = {
                LazyColumn {
                    items(visible, key = { it.id }) { b ->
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
    if (settings) SettingsDialog(onDismiss = { settings = false }, onChangeArt = { settings = false; chooseArt = true }, onSignIn = onSignIn, onPickFolder = onPickFolder, onManage = onManage, onTidy = onTidy, onFixArt = onFixArt)
    shelves.firstOrNull { it.id == openStackId }?.let { st ->
        val byId = visible.associateBy { it.id }
        StackSheet(
            stack = st, books = st.bookIds.mapNotNull { byId[it] }, progress = s.progress, grid = grid,
            onDismiss = { openStackId = null },
            onPlay = { b -> openStackId = null; AppModel.play(b); onOpenPlayer() },
            onChange = { n -> saveShelves(shelves.map { if (it.id == n.id) n else it }) },
            onMenu = { b -> actionBook = b; actionStack = st.id },
            onRename = { renameId = st.id },
        )
    }
    val offlineNow by Offline.done.collectAsState()
    actionBook?.let { b ->
        val st = shelves.firstOrNull { it.id == actionStack }
        val idx = st?.bookIds?.indexOf(b.id) ?: -1
        fun swapIn(delta: Int) {
            if (st == null) return
            val ids = st.bookIds.toMutableList(); val j = idx + delta
            if (idx < 0 || j !in ids.indices) return
            val t = ids[idx]; ids[idx] = ids[j]; ids[j] = t
            saveShelves(shelves.map { if (it.id == st.id) st.copy(bookIds = ids) else it })
        }
        BookActionsSheet(
            book = b, prog = s.progress[b.id], offline = b.id in offlineNow, stack = st,
            otherStacks = shelves.filter { it.id != st?.id },
            onDismiss = { actionBook = null },
            onArt = { actionBook = null; pickFor = b },
            onToggleRead = { if (s.progress[b.id]?.finished == true) AppModel.markUnplayed(b) else AppModel.markFinished(b) },
            onToggleOffline = { AppModel.togglePin(b) },
            onMoveTop = { moveEntry(b.id, true) },
            onMoveEnd = { moveEntry(b.id, false) },
            onEarlier = if (st != null && idx > 0) ({ swapIn(-1) }) else null,
            onLater = if (st != null && idx in 0 until (st.bookIds.size - 1)) ({ swapIn(1) }) else null,
            onAddToStack = { target ->
                saveShelves(
                    shelves.map {
                        when (it.id) {
                            target.id -> it.copy(bookIds = it.bookIds + b.id)
                            st?.id -> it.copy(bookIds = it.bookIds - b.id)
                            else -> it
                        }
                    }.filter { it.id != st?.id || it.bookIds.size >= 2 },
                )
            },
            onRemoveFromStack = {
                if (st != null) {
                    val left = st.bookIds.filter { it != b.id }
                    if (left.size < 2) ungroup(st.id) else saveShelves(shelves.map { if (it.id == st.id) it.copy(bookIds = left) else it })
                }
            },
            onHide = { AppModel.setHidden(listOf(b.id), true) },
            onDelete = { AppModel.deleteBookFromDrive(b) },
            onMove = if (st == null) ({ movingId = b.id }) else null,
        )
    }
    placeFor?.let { t ->
        val mv = entries.firstOrNull { it.id == movingId }
        if (mv == null) { placeFor = null } else {
            fun place(zone: Int) { hoverKey = t.id; hoverZone = zone; endDrag(mv, true); movingId = null; placeFor = null }
            AlertDialog(
                onDismissRequest = { placeFor = null },
                title = { Text("Move \u201c${mv.title}\u201d", maxLines = 2, overflow = TextOverflow.Ellipsis) },
                text = {
                    Column {
                        TextButton(onClick = { place(2) }) { Text("Before \u201c${t.title}\u201d", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        TextButton(onClick = { place(3) }) { Text("After \u201c${t.title}\u201d", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        if (mv.book != null) {
                            TextButton(onClick = { place(1) }) { Text(if (t.stack != null) "Add to the stack \u201c${t.title}\u201d" else "Stack together with \u201c${t.title}\u201d", maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = { placeFor = null }) { Text("Cancel") } },
            )
        }
    }
    renameId?.let { rid ->
        val st = shelves.firstOrNull { it.id == rid }
        if (st == null) renameId = null else {
            var text by remember(rid) { mutableStateOf(st.name) }
            AlertDialog(
                onDismissRequest = { renameId = null },
                title = { Text("Name this stack") },
                text = { OutlinedTextField(text, { text = it }, singleLine = true) },
                confirmButton = {
                    TextButton(onClick = {
                        saveShelves(shelves.map { if (it.id == rid) it.copy(name = text.trim().ifEmpty { it.name }) else it })
                        renameId = null
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { renameId = null }) { Text("Cancel") } },
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = RoundedCornerShape(9.dp), color = Color.White, modifier = Modifier.size(36.dp)) {
                            Image(painterResource(R.drawable.bookee_logo), "Bookee+", Modifier.padding(2.dp), contentScale = ContentScale.Fit)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text("Bookee+", maxLines = 1, style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    }
                },
                actions = {
                    IconButton(onClick = onDiscover) { Icon(Icons.Filled.Search, "Discover books and audiobooks") }
                    IconButton(onClick = onDownloads) { Icon(Icons.Filled.Download, "Downloads") }
                    var moreMenu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { moreMenu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                            if (tab == 0 && s.signedIn && s.books.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text(if (grid) "Show as list" else "Show as tiles") },
                                    leadingIcon = { Icon(if (grid) Icons.Filled.ViewAgenda else Icons.Filled.GridView, null) },
                                    onClick = { moreMenu = false; grid = !grid; Store.libraryGrid = grid; flippedId = null },
                                )
                                DropdownMenuItem(text = { Text((if (sortMode == "recent") "✓ " else "    ") + "Sort: recently played") }, leadingIcon = { Icon(Icons.Filled.SwapVert, null) }, onClick = { moreMenu = false; setSort("recent") })
                                DropdownMenuItem(text = { Text((if (sortMode == "title") "✓ " else "    ") + "Sort: title A–Z") }, onClick = { moreMenu = false; setSort("title") })
                                DropdownMenuItem(text = { Text((if (sortMode == "custom") "✓ " else "    ") + "Sort: my order") }, onClick = { moreMenu = false; setSort("custom") })
                                HorizontalDivider()
                            }
                            if (s.signedIn) {
                                DropdownMenuItem(text = { Text("Choose which books show") }, leadingIcon = { Icon(Icons.Filled.VisibilityOff, null) }, onClick = { moreMenu = false; onManage() })
                                DropdownMenuItem(text = { Text("Choose Drive folder") }, leadingIcon = { Icon(Icons.Filled.Folder, null) }, onClick = { moreMenu = false; onPickFolder() })
                                DropdownMenuItem(text = { Text("Rescan library") }, leadingIcon = { Icon(Icons.Filled.Refresh, null) }, enabled = !s.busy, onClick = { moreMenu = false; AppModel.refreshLibrary() })
                                HorizontalDivider()
                            }
                            DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Filled.Settings, null) }, onClick = { moreMenu = false; settings = true })
                        }
                    }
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
                    Tab(tab == 0, { onTab(0) }, text = { Text("Audiobooks (${visible.size})") })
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
                tab == 0 && visible.isEmpty() -> Centered {
                    Text("All audiobooks are hidden.")
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = onManage) { Text("Choose which books show") }
                }
                tab == 0 && grid -> LazyVerticalGrid(
                    GridCells.Adaptive(112.dp), Modifier.fillMaxSize(), state = gridState,
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = if (p.hasMedia) 108.dp else 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    gridItems(entries, key = { it.id }) { e ->
                        val isDrag = dragKey == e.id
                        val off = if (isDrag) dragOffset else Offset.Zero
                        val hint = if (hoverKey == e.id) hoverZone else 0
                        val bk = e.book
                        if (bk != null) {
                            BookTile(
                                bk, s.progress[bk.id], flipped = flippedId == e.id, dragging = isDrag, dragOffset = off, hint = hint,
                                onFlip = { if (!tapTarget(e)) flippedId = if (flippedId == e.id) null else e.id },
                                onPlay = { AppModel.play(bk); onOpenPlayer() },
                                onDrag = { d -> dragBy(e, d) }, onDragEnd = { m -> endDrag(e, m) },
                                onMenu = { actionBook = bk; actionStack = null },
                            )
                        } else {
                            StackTile(
                                e, isDrag, off, hint, onOpen = { if (!tapTarget(e)) openStackId = e.id },
                                onDrag = { d -> dragBy(e, d) }, onDragEnd = { m -> endDrag(e, m) },
                                onRename = { renameId = e.id }, onUngroup = { ungroup(e.id) },
                            )
                        }
                    }
                }
                tab == 0 -> LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = if (p.hasMedia) 108.dp else 0.dp)) {
                    items(entries, key = { it.id }) { e ->
                        val isDrag = dragKey == e.id
                        val off = if (isDrag) dragOffset else Offset.Zero
                        val hint = if (hoverKey == e.id) hoverZone else 0
                        val bk = e.book
                        Column {
                            if (bk != null) {
                                BookRow(
                                    bk, s.progress[bk.id], isDrag, off, hint,
                                    onDrag = { d -> dragBy(e, d) }, onDragEnd = { m -> endDrag(e, m) },
                                    onMenu = { actionBook = bk; actionStack = null },
                                ) { if (!tapTarget(e)) { AppModel.play(bk); onOpenPlayer() } }
                            } else {
                                StackRow(
                                    e, isDrag, off, hint, onOpen = { if (!tapTarget(e)) openStackId = e.id },
                                    onDrag = { d -> dragBy(e, d) }, onDragEnd = { m -> endDrag(e, m) },
                                    onRename = { renameId = e.id }, onUngroup = { ungroup(e.id) },
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                }
                s.ebooks.isEmpty() -> Centered { Text("No ebooks in this folder.\nEPUB, PDF, MOBI/AZW3, FB2, CBZ/CBR, DOCX, TXT and more are supported.") }
                sortedEbooks.isEmpty() -> Centered {
                    Text("All books are hidden.")
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = onManage) { Text("Choose which books show") }
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = if (p.hasMedia) 108.dp else 0.dp)) {
                    items(sortedEbooks, key = { it.id }) { book ->
                        EbookRow(book, s.ebookPos[book.id], book.id in s.ebookPins) { onOpenBook(book) }
                        HorizontalDivider()
                    }
                }
            }
        }
        if (movingId != null) {
            val mv = entries.firstOrNull { it.id == movingId }
            Surface(
                modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 12.dp, vertical = 8.dp),
                shape = RoundedCornerShape(24.dp), tonalElevation = 8.dp, shadowElevation = 8.dp,
            ) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Tap where \u201c${mv?.title ?: "this book"}\u201d should go", Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { movingId = null }) { Text("Cancel") }
                }
            }
        }
        if (p.hasMedia) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp).clip(RoundedCornerShape(22.dp))
                    .clickable {
                        AppModel.currentBook()?.let { AppModel.play(it) }
                        onOpenPlayer()
                    },
                shape = RoundedCornerShape(22.dp),
                tonalElevation = 6.dp,
                shadowElevation = 10.dp,
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(AppModel.currentBook(), p.bookTitle, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(p.bookTitle, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = { AppModel.skipBack() }) {
                        Icon(Icons.Filled.FastRewind, "Back ${Store.skipBackSec} seconds")
                    }
                    FilledIconButton(
                        onClick = { AppModel.togglePlay() },
                        modifier = Modifier.size(48.dp),
                        shape = CircleShape,
                    ) {
                        Icon(if (p.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/pause", Modifier.size(28.dp))
                    }
                    IconButton(onClick = { AppModel.skipForward() }) {
                        Icon(Icons.Filled.FastForward, "Forward ${Store.skipForwardSec} seconds")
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
                        headlineContent = { Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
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
internal fun CoverThumb(c: Covers.Candidate, onPick: () -> Unit) {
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
internal fun CoverPicker(book: Book, onDismiss: () -> Unit) {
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
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete from Drive?") },
            text = { Text("\"$title\" moves to the Drive trash for everyone using this folder. You can restore it from Drive's trash for 30 days.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; AppModel.deleteEbookFromDrive(book) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    ListItem(
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = { menu = true }),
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { AppModel.toggleEbookPin(book) }) {
                    when {
                        book.id in downloading -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        pinned -> Icon(Icons.Filled.DownloadDone, "Saved offline. Tap to remove.")
                        else -> Icon(Icons.Filled.Download, "Save offline")
                    }
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (pos?.finished == true) {
                            DropdownMenuItem(text = { Text("Mark as unread") }, onClick = { menu = false; AppModel.markEbookRead(book, false) })
                        } else {
                            DropdownMenuItem(text = { Text("Mark as read") }, onClick = { menu = false; AppModel.markEbookRead(book, true) })
                        }
                        DropdownMenuItem(text = { Text("Send to Kindle") }, onClick = {
                            menu = false
                            AppModel.setMessage("Preparing \"$title\"\u2026")
                            AppModel.launchBackground { Kindle.send(ctx, book, title)?.let { AppModel.setMessage(it) } }
                        })
                        DropdownMenuItem(text = { Text("Remove from library") }, onClick = { menu = false; AppModel.setHidden(listOf(book.id), true) })
                        DropdownMenuItem(text = { Text("Delete from Drive\u2026") }, onClick = { menu = false; confirmDelete = true })
                    }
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

private class Entry(val id: String, val title: String, val book: Book?, val stack: Shelf?, val books: List<Book>)

/** "Harry Potter and the Order…" + "Harry Potter and the Chamber…" -> "Harry Potter". */
private fun suggestStackName(a: String, b: String): String {
    val common = a.split(' ').zip(b.split(' ')).takeWhile { it.first.equals(it.second, ignoreCase = true) }.map { it.first }.toMutableList()
    val filler = setOf("and", "the", "of", "a", "an", "book", "season", "vol", "volume", "part", "-", ":")
    while (common.isNotEmpty() && common.last().lowercase().trim(',', ':', '-') in filler) common.removeAt(common.lastIndex)
    val name = common.joinToString(" ").trim(' ', ',', ':', '-')
    return if (name.length >= 3) name else "New stack"
}

private fun statusText(book: Book, prog: Progress?): String = when {
    prog == null || prog.unplayed -> "Not started"
    prog.finished -> "Finished"
    else -> "${(Store.bookStats(book, prog.fileIndex, prog.positionMs, null).fraction * 100).toInt()}% played"
}

/** Hold, then drag. [onEnd] gets true if the finger actually moved (a drag), false for a plain long press. */
private fun Modifier.longPressDrag(key: Any, onDrag: (Offset) -> Unit, immediate: Boolean = true, onEnd: (Boolean) -> Unit): Modifier = composed {
    val d by androidx.compose.runtime.rememberUpdatedState(onDrag)
    val e by androidx.compose.runtime.rememberUpdatedState(onEnd)
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    pointerInput(key) {
        // Watches touches on the Initial pass, before the tap handler on the cover or row (a child) sees them, so that
        // handler can no longer swallow the hold. A hold that stays put for the long-press time opens the menu;
        // only about 18dp of real movement after that counts as a drag (a held finger always drifts a little).
        val slop = 18.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val cancelled = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                    if (!ch.pressed) return@withTimeoutOrNull true
                    if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull true
                }
                @Suppress("UNREACHABLE_CODE")
                false
            }
            if (cancelled != null) return@awaitEachGesture // a tap or a scroll: not ours
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            if (immediate) {
                // Nothing here can be dragged (inside a stack): open the menu as soon as the hold registers.
                e(false)
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id }
                    ch?.consume()
                    if (ch == null || !ch.pressed) break
                }
                return@awaitEachGesture
            }
            var dx = 0f
            var dy = 0f
            var dragging = false
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val ch = ev.changes.firstOrNull { it.id == down.id }
                if (ch == null || !ch.pressed) {
                    ch?.consume()
                    e(dragging)
                    break
                }
                val delta = ch.positionChange()
                ch.consume()
                dx += delta.x; dy += delta.y
                if (!dragging && kotlin.math.hypot(dx, dy) >= slop) { dragging = true; d(Offset(dx, dy)) }
                else if (dragging) d(Offset(delta.x, delta.y))
            }
        }
    }
}

/** Highlights where a dragged item would land: a ring = stack onto this, a bar = place before/after. */
private fun Modifier.dropHint(hint: Int, horizontal: Boolean, color: Color): Modifier =
    if (hint == 0) this else drawWithContent {
        drawContent()
        val t = 4.dp.toPx()
        when (hint) {
            1 -> drawRoundRect(color, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.dp.toPx()), cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()))
            2 -> if (horizontal) drawRect(color, Offset(-9.dp.toPx(), 0f), androidx.compose.ui.geometry.Size(t, size.height)) else drawRect(color, Offset(0f, 0f), androidx.compose.ui.geometry.Size(size.width, t))
            3 -> if (horizontal) drawRect(color, Offset(size.width + 5.dp.toPx(), 0f), androidx.compose.ui.geometry.Size(t, size.height)) else drawRect(color, Offset(0f, size.height - t), androidx.compose.ui.geometry.Size(size.width, t))
        }
    }

@Composable
private fun CoverFill(book: Book, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val version by Covers.version.collectAsState()
    val bmp by produceState<Bitmap?>(null, book.id, version) { value = Covers.bitmap(ctx, book) }
    Box(modifier.background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Text(book.title.take(1).uppercase(), style = MaterialTheme.typography.titleLarge)
    }
}

/** The 2x2 collage that stands for a stack. */
@Composable
private fun StackIcon(books: List<Book>, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (r in 0..1) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (c in 0..1) {
                    val b = books.getOrNull(r * 2 + c)
                    if (b != null) CoverFill(b, Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(4.dp)))
                    else Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun StackTile(
    e: Entry, dragging: Boolean, dragOffset: Offset, hint: Int,
    onOpen: () -> Unit, onDrag: (Offset) -> Unit, onDragEnd: (Boolean) -> Unit, onRename: () -> Unit, onUngroup: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    Box(
        Modifier.zIndex(if (dragging) 1f else 0f).dropHint(hint, true, accent)
            .longPressDrag(e.id, onDrag) { moved -> if (!moved) menu = true; onDragEnd(moved) },
    ) {
        Column(
            Modifier.graphicsLayer {
                if (dragging) { translationX = dragOffset.x; translationY = dragOffset.y; scaleX = 1.07f; scaleY = 1.07f; alpha = 0.92f }
            },
        ) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).shadow(6.dp, RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpen)) {
                StackIcon(e.books, Modifier.fillMaxSize())
                Text(
                    "${e.books.size}", color = Color.White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                        .background(Color(0xB3000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
            Box {
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename stack") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Ungroup") }, onClick = { menu = false; onUngroup() })
                }
            }
        }
    }
}

@Composable
private fun StackRow(
    e: Entry, dragging: Boolean, dragOffset: Offset, hint: Int,
    onOpen: () -> Unit, onDrag: (Offset) -> Unit, onDragEnd: (Boolean) -> Unit, onRename: () -> Unit, onUngroup: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    Box(Modifier.zIndex(if (dragging) 1f else 0f).dropHint(hint, false, accent).longPressDrag(e.id, onDrag) { moved -> onDragEnd(moved) }) {
        ListItem(
            modifier = Modifier.graphicsLayer {
                if (dragging) { translationX = dragOffset.x; translationY = dragOffset.y; alpha = 0.92f }
            }.clickable(onClick = onOpen),
            leadingContent = { StackIcon(e.books, Modifier.size(56.dp)) },
            headlineContent = { Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            supportingContent = { Text("${e.books.size} books") },
            trailingContent = {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Rename stack") }, onClick = { menu = false; onRename() })
                        DropdownMenuItem(text = { Text("Ungroup") }, onClick = { menu = false; onUngroup() })
                    }
                }
            },
        )
    }
}

/** The books inside a stack, in series order. */
@Composable
private fun StackSheet(
    stack: Shelf, books: List<Book>, progress: Map<String, Progress>, grid: Boolean,
    onDismiss: () -> Unit, onPlay: (Book) -> Unit, onChange: (Shelf) -> Unit, onMenu: (Book) -> Unit, onRename: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stack.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = onRename) { Icon(Icons.Filled.Edit, "Rename stack") }
            }
            fun swapAt(i: Int, delta: Int) {
                val ids = stack.bookIds.toMutableList()
                val j = i + delta
                if (i < 0 || j !in ids.indices) return
                val t = ids[i]; ids[i] = ids[j]; ids[j] = t
                onChange(stack.copy(bookIds = ids))
            }
            if (grid) {
                // Same flip-card tiles as the shelf. Hold a tile for the same options as on the shelf.
                var flipped by remember { mutableStateOf<String?>(null) }
                LazyVerticalGrid(
                    GridCells.Adaptive(112.dp),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    gridItems(books, key = { it.id }) { b ->
                        val i = stack.bookIds.indexOf(b.id)
                        BookTile(
                            b, progress[b.id], flipped = flipped == b.id, dragging = false, dragOffset = Offset.Zero, hint = 0,
                            onFlip = { flipped = if (flipped == b.id) null else b.id },
                            onPlay = { onPlay(b) },
                            onDrag = {}, onDragEnd = {},
                            onMenu = { onMenu(b) }, movable = false,
                        )
                    }
                }
            } else LazyColumn {
                items(books, key = { it.id }) { b ->
                    val i = stack.bookIds.indexOf(b.id)
                    fun swap(delta: Int) {
                        val ids = stack.bookIds.toMutableList()
                        val j = i + delta
                        if (i < 0 || j !in ids.indices) return
                        val t = ids[i]; ids[i] = ids[j]; ids[j] = t
                        onChange(stack.copy(bookIds = ids))
                    }
                    ListItem(
                        modifier = Modifier.combinedClickable(onClick = { onPlay(b) }, onLongClick = { onMenu(b) }),
                        leadingContent = { Cover(b, b.title, 48.dp) },
                        headlineContent = { Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(statusText(b, progress[b.id])) },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { swap(-1) }, enabled = i > 0) { Icon(Icons.Filled.ArrowUpward, "Move up") }
                                IconButton(onClick = { swap(1) }, enabled = i in 0 until stack.bookIds.lastIndex) { Icon(Icons.Filled.ArrowDownward, "Move down") }
                                IconButton(onClick = { onMenu(b) }) { Icon(Icons.Filled.MoreVert, "More") }
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Everything you can do to a book, from a long press in tile view, list view, or inside a stack. */
@Composable
private fun BookActionsSheet(
    book: Book, prog: Progress?, offline: Boolean, stack: Shelf?, otherStacks: List<Shelf>,
    onDismiss: () -> Unit, onArt: () -> Unit, onToggleRead: () -> Unit, onToggleOffline: () -> Unit,
    onMoveTop: () -> Unit, onMoveEnd: () -> Unit, onEarlier: (() -> Unit)?, onLater: (() -> Unit)?,
    onAddToStack: (Shelf) -> Unit, onRemoveFromStack: () -> Unit, onHide: () -> Unit, onDelete: () -> Unit,
    onMove: (() -> Unit)? = null,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    var pickStack by remember { mutableStateOf(false) }
    val finished = prog?.finished == true
    fun act(f: () -> Unit) { onDismiss(); f() }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete from Drive?") },
            text = { Text("\"${book.title}\" moves to the Drive trash for everyone using this folder. You can restore it from Drive's trash for 30 days.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; act(onDelete) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    if (pickStack) {
        AlertDialog(
            onDismissRequest = { pickStack = false },
            title = { Text("Add to which stack?") },
            text = {
                Column {
                    if (otherStacks.isEmpty()) Text("No stacks yet. Hold a book and drag it onto another book to make one.")
                    otherStacks.forEach { st ->
                        ListItem(
                            modifier = Modifier.clickable { pickStack = false; act { onAddToStack(st) } },
                            leadingContent = { Icon(Icons.Filled.Layers, null) },
                            headlineContent = { Text(st.name) },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickStack = false }) { Text("Cancel") } },
        )
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(book, book.title, 48.dp)
                Spacer(Modifier.width(12.dp))
                Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            HorizontalDivider(Modifier.padding(top = 8.dp))
            @Composable fun item(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
                ListItem(
                    modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
                    leadingContent = { Icon(icon, null) },
                    headlineContent = { Text(label) },
                    colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                )
            }
            item(Icons.Filled.Image, "Change artwork\u2026") { onArt() }
            item(if (finished) Icons.Filled.RestartAlt else Icons.Filled.CheckCircle, if (finished) "Mark as unplayed" else "Mark as finished") { act(onToggleRead) }
            item(if (offline) Icons.Filled.DownloadDone else Icons.Filled.Download, if (offline) "Remove offline copy" else "Save offline") { act(onToggleOffline) }
            HorizontalDivider()
            if (stack != null) {
                if (onEarlier != null) item(Icons.Filled.ArrowUpward, "Move earlier in stack") { act(onEarlier) }
                if (onLater != null) item(Icons.Filled.ArrowDownward, "Move later in stack") { act(onLater) }
                item(Icons.Filled.RemoveCircleOutline, "Remove from stack (${stack.name})") { act(onRemoveFromStack) }
            } else {
                if (onMove != null) item(Icons.Filled.OpenWith, "Move\u2026 (then tap where it goes)") { act(onMove) }
                item(Icons.Filled.VerticalAlignTop, "Move to top of shelf") { act(onMoveTop) }
                item(Icons.Filled.VerticalAlignBottom, "Move to end of shelf") { act(onMoveEnd) }
            }
            item(Icons.Filled.Layers, if (stack != null) "Move to another stack\u2026" else "Add to a stack\u2026") { pickStack = true }
            HorizontalDivider()
            item(Icons.Filled.VisibilityOff, "Remove from library") { act(onHide) }
            item(Icons.Filled.Delete, "Delete from Drive\u2026") { confirmDelete = true }
        }
    }
}

/** A book on the shelf. Tap to flip it; hold and drag to reorder, or drop it on another book to stack them. */
@Composable
private fun BookTile(
    book: Book, prog: Progress?, flipped: Boolean, dragging: Boolean, dragOffset: Offset, hint: Int,
    onFlip: () -> Unit, onPlay: () -> Unit, onDrag: (Offset) -> Unit, onDragEnd: (Boolean) -> Unit,
    onMenu: () -> Unit, movable: Boolean = true,
) {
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
    val shape = RoundedCornerShape(8.dp)
    val accent = MaterialTheme.colorScheme.primary
    Box(
        Modifier.zIndex(if (dragging) 1f else 0f).dropHint(hint, true, accent)
            .longPressDrag(book.id, onDrag, immediate = !movable) { moved -> if (!moved) onMenu(); onDragEnd(moved) },
    ) {
        Column(
            Modifier.graphicsLayer {
                if (dragging) { translationX = dragOffset.x; translationY = dragOffset.y; scaleX = 1.07f; scaleY = 1.07f; alpha = 0.92f }
            },
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f)
                    .graphicsLayer { rotationY = rot; cameraDistance = 14f * density }
                    .shadow(6.dp, shape).clip(shape)
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .clickable(onClick = onFlip),
            ) {
                if (rot <= 90f) {
                    val b = bmp
                    if (b != null) Image(b.asImageBitmap(), book.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(book.title.take(1).uppercase(), style = MaterialTheme.typography.headlineMedium)
                    }
                    if (stats != null) {
                        Text(
                            "${(stats.fraction * 100).toInt()}%",
                            color = Color.White, style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                                .background(Color(0xB3000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                        )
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
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BookRow(
    book: Book, prog: Progress?, dragging: Boolean, dragOffset: Offset, hint: Int,
    onDrag: (Offset) -> Unit, onDragEnd: (Boolean) -> Unit, onMenu: () -> Unit, onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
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
    Box(Modifier.zIndex(if (dragging) 1f else 0f).dropHint(hint, false, accent).longPressDrag(book.id, onDrag) { moved -> if (!moved) onMenu(); onDragEnd(moved) }) {
    ListItem(
        modifier = Modifier.graphicsLayer {
            if (dragging) { translationX = dragOffset.x; translationY = dragOffset.y; alpha = 0.92f }
        }.clickable(onClick = onClick),
        leadingContent = { Cover(book, book.title, 64.dp) },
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onMenu) { Icon(Icons.Filled.MoreVert, "More") }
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
}

@Composable
private fun SettingsDialog(onDismiss: () -> Unit, onChangeArt: () -> Unit, onSignIn: () -> Unit, onPickFolder: () -> Unit, onManage: () -> Unit, onTidy: () -> Unit, onFixArt: () -> Unit) {
    var back by remember { mutableIntStateOf(Store.skipBackSec) }
    var fwd by remember { mutableIntStateOf(Store.skipForwardSec) }
    val context = LocalContext.current
    val discoveryPrefs = remember { context.getSharedPreferences("discovery_providers", android.content.Context.MODE_PRIVATE) }
    var abbHost by remember { mutableStateOf(discoveryPrefs.getString("abb_hostname", null).orEmpty().ifBlank { DEFAULT_ABB_HOST }) }
    var zLibraryHost by remember { mutableStateOf(ZLibraryClient.savedDomain(discoveryPrefs.getString("z_library_domain", null))) }
    var zLibraryDomainError by remember { mutableStateOf<String?>(null) }
    val zLibrary = remember(zLibraryHost) { ZLibraryClient(context.applicationContext, zLibraryHost) }
    val settingsScope = rememberCoroutineScope()
    var showZLogin by remember { mutableStateOf(false) }
    var zEmail by remember { mutableStateOf("") }
    var zPassword by remember { mutableStateOf("") }
    var zBusy by remember { mutableStateOf(false) }
    var zMessage by remember { mutableStateOf<String?>(null) }
    var showAbbLogin by remember { mutableStateOf(false) }
    var showGrLogin by remember { mutableStateOf(false) }
    var grUser by remember { mutableStateOf(Wishlist.listUrl(discoveryPrefs)) }
    var grMsg by remember { mutableStateOf<String?>(null) }
    var grWebView by remember { mutableStateOf<WebView?>(null) }
    var abbUser by remember { mutableStateOf("") }
    var abbPass by remember { mutableStateOf("") }
    var abbBusy by remember { mutableStateOf(false) }
    var abbMsg by remember { mutableStateOf<String?>(null) }
    var abbSaved by remember { mutableStateOf(runCatching { AbbSession.savedUser() }.getOrNull()) }
    var zUseTokens by remember { mutableStateOf(false) }
    var showZWebLogin by remember { mutableStateOf(false) }
    var zWebView by remember { mutableStateOf<WebView?>(null) }
    var zWebBusy by remember { mutableStateOf(false) }
    var zWebMessage by remember { mutableStateOf<String?>(null) }
    var zUserId by remember { mutableStateOf("") }
    var zUserKey by remember { mutableStateOf("") }
    val torznab = remember { TorznabSettings(context.applicationContext) }
    var torznabEndpoint by remember { mutableStateOf(torznab.endpoint) }
    var torznabKey by remember { mutableStateOf(torznab.apiKey) }
    var torznabError by remember { mutableStateOf<String?>(null) }
    var providerEnabled by remember { mutableStateOf(mapOf("z_library" to discoveryPrefs.getBoolean("z_library", true), "audiobook_bay" to discoveryPrefs.getBoolean("audiobook_bay", true), "open_library" to discoveryPrefs.getBoolean("open_library", true), "gutenberg" to discoveryPrefs.getBoolean("gutenberg", true), "librivox" to discoveryPrefs.getBoolean("librivox", true), "internet_archive" to discoveryPrefs.getBoolean("internet_archive", true), "torznab" to discoveryPrefs.getBoolean("torznab", true))) }
    var tab by remember { mutableIntStateOf(0) }
    val appState by AppModel.state.collectAsState()
    fun finish() {
        val normalized = ZLibraryClient.normalizeDomain(zLibraryHost.ifBlank { ZLibraryClient.DEFAULT_DOMAIN })
        val torznabUrl = TorznabSettings.normalizeEndpoint(torznabEndpoint)
        if (normalized == null) {
            tab = 1
            zLibraryDomainError = "Enter a valid domain, such as https://z-library.sk."
        } else if (torznabEndpoint.isNotBlank() && torznabUrl == null) {
            tab = 1
            torznabError = "Enter a valid indexer URL, such as http://192.168.1.20:9117/api/v2.0/indexers/all/results/torznab/."
        } else {
            zLibraryHost = normalized
            discoveryPrefs.edit().putString("z_library_domain", normalized).apply()
            torznab.endpoint = torznabUrl.orEmpty()
            torznab.apiKey = torznabKey.trim()
            onDismiss()
        }
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { finish() },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text("Settings") },
                        navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    )
                },
            ) { pad ->
                Column(Modifier.padding(pad).fillMaxSize()) {
                    val tabs = listOf("Account", "Connections", "Artwork & library", "Playback", "Appearance")
                    androidx.compose.material3.ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                        tabs.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t, maxLines = 1) }) }
                    }
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        when (tab) {
                            0 -> {
                                Text("Google Drive", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (appState.signedIn) "Connected" + (appState.rootName?.let { " \u2022 Library folder: $it" } ?: " \u2022 No library folder chosen yet")
                                    else "Not connected",
                                )
                                if (appState.signedIn) {
                                    OutlinedButton(onClick = { onDismiss(); onPickFolder() }, modifier = Modifier.fillMaxWidth()) { Text("Choose Drive folder") }
                                    OutlinedButton(onClick = { onDismiss(); AppModel.refreshLibrary() }, enabled = !appState.busy, modifier = Modifier.fillMaxWidth()) { Text("Rescan library") }
                                    OutlinedButton(onClick = { onDismiss(); onManage() }, modifier = Modifier.fillMaxWidth()) { Text("Choose which books show") }
                                    Button(onClick = { AppModel.signOut() }, modifier = Modifier.fillMaxWidth()) { Text("Sign out") }
                                    Text("Signing out disconnects this device from Drive. Your listening positions stay in your Drive and come back when you sign in again.", style = MaterialTheme.typography.bodySmall)
                                } else {
                                    Button(onClick = { onDismiss(); onSignIn() }, modifier = Modifier.fillMaxWidth()) { Text("Connect Google Drive") }
                                }
                            }
                            1 -> {
                Text("Search providers", style = MaterialTheme.typography.titleSmall)
                listOf("z_library" to "Z-Library", "audiobook_bay" to "AudiobookBay", "open_library" to "Open Library", "gutenberg" to "Project Gutenberg", "librivox" to "LibriVox", "internet_archive" to "Internet Archive", "torznab" to "Torznab indexer").forEach { (key, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(label, Modifier.weight(1f))
                        Switch(checked = providerEnabled[key] == true, onCheckedChange = { enabled -> providerEnabled = providerEnabled + (key to enabled); discoveryPrefs.edit().putBoolean(key, enabled).apply() })
                    }
                }
                Text("Choose which catalogs appear in unified search.", style = MaterialTheme.typography.bodySmall)
                Text("Accounts", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Z-Library"); Text(if (zLibrary.isLoggedIn) "Connected" else "Not connected", style = MaterialTheme.typography.bodySmall) }
                    TextButton(onClick = { showZLogin = true }) { Text(if (zLibrary.isLoggedIn) "Account" else "Sign in") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("AudiobookBay"); Text("Main site account", style = MaterialTheme.typography.bodySmall) }
                    TextButton(onClick = { showAbbLogin = true }) { Text("Sign in") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Goodreads")
                        Text(if (grUser != null) "Connected: your to-read shelf shows in Discover" else "Not connected", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { grMsg = null; showGrLogin = true }) { Text(if (grUser != null) "Account" else "Sign in") }
                }
                OutlinedTextField(value = zLibraryHost, onValueChange = { zLibraryHost = it; zLibraryDomainError = null }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Z-Library domain") }, supportingText = { Text(zLibraryDomainError ?: "Main domains: z-lib.sk, z-library.sk, z-library.im, z-lib.fm. A personal domain from your account page also works.") }, isError = zLibraryDomainError != null)
                OutlinedTextField(value = abbHost, onValueChange = { abbHost = it; discoveryPrefs.edit().putString("abb_hostname", it).apply() }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("AudiobookBay website") })
                OutlinedTextField(value = torznabEndpoint, onValueChange = { torznabEndpoint = it; torznabError = null }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Torznab indexer URL") }, supportingText = { Text(torznabError ?: "Your own Jackett or Prowlarr Torznab feed. Leave blank to turn it off.") }, isError = torznabError != null)
                OutlinedTextField(value = torznabKey, onValueChange = { torznabKey = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Torznab API key") }, visualTransformation = PasswordVisualTransformation())
                            }
                            2 -> {
                OutlinedButton(onClick = onChangeArt, modifier = Modifier.fillMaxWidth()) { Text("Change book artwork…") }
                OutlinedButton(onClick = { onDismiss(); onFixArt() }, modifier = Modifier.fillMaxWidth()) { Text("Fix missing artwork\u2026") }
                OutlinedButton(onClick = { onDismiss(); onTidy() }, modifier = Modifier.fillMaxWidth()) { Text("Tidy a Drive folder\u2026") }
                var online by remember { mutableStateOf(Store.onlineCovers) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Find missing covers online")
                        Text("Sends only the title (and author, if known) to Audible, Apple and audiobookcovers.com", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = online, onCheckedChange = { online = it; Store.onlineCovers = it; Covers.bump() })
                }
                var kindle by remember { mutableStateOf(Store.kindleEmail) }
                OutlinedTextField(
                    value = kindle, onValueChange = { kindle = it; Store.kindleEmail = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Send-to-Kindle email") },
                    supportingText = { Text("Optional. Find it in Amazon under Content & Devices. Add the address you send from to Amazon's approved senders.") },
                )
                var review by remember { mutableStateOf(Store.reviewUploads) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Review torrents before uploading")
                        Text("Shows how a download will be split into books, with names and covers you can edit", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = review, onCheckedChange = { review = it; Store.reviewUploads = it })
                }
                var bg by remember { mutableStateOf(EbookStore.indexInBackground) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Read ebook titles and covers")
                        Text("Downloads each ebook once, on Wi-Fi only, to pull out its cover", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = bg, onCheckedChange = { bg = it; EbookStore.indexInBackground = it })
                }
                var fin by remember { mutableStateOf(Store.finishedOffline) }
                Text("When a book finishes, its offline copy:")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ask" to "Ask me", "always" to "Remove", "never" to "Keep").forEach { (k, label) ->
                        FilterChip(selected = fin == k, onClick = { fin = k; Store.finishedOffline = k }, label = { Text(label) })
                    }
                }
                            }
                            3 -> {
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
                var smart by remember { mutableStateOf(Store.smartRewind) }
                SettingSwitch("Smart rewind", "Backs up a little when you press play after a pause: a few seconds after a minute, up to 30 after a couple of hours.", smart) { smart = it; Store.smartRewind = it }
                var fade by remember { mutableStateOf(Store.sleepFade) }
                SettingSwitch("Fade out before the sleep timer stops", "Lowers the volume over the last 15 seconds.", fade) { fade = it; Store.sleepFade = it }
                var shake by remember { mutableStateOf(Store.sleepShake) }
                SettingSwitch("Shake to add 10 minutes", "While the sleep timer runs. May not work with the screen off on some phones.", shake) { shake = it; Store.sleepShake = it }
                var strict by remember { mutableStateOf(Store.sleepStrictResume) }
                SettingSwitch("After a sleep timer, only the app resumes", "While a timer is set or has stopped playback, earbud and headset play presses are ignored. Tap play on the phone to resume.", strict) { strict = it; Store.sleepStrictResume = it }
                var nextBook by remember { mutableStateOf(Store.autoNextBook) }
                SettingSwitch("Play the next book in a stack", "When a book in a stack finishes, the next one you haven't finished starts.", nextBook) { nextBook = it; Store.autoNextBook = it }
                var silence by remember { mutableStateOf(Store.skipSilence) }
                SettingSwitch("Skip silence", "Shortens long pauses in the recording. Takes a few seconds to apply.", silence) { silence = it; Store.skipSilence = it }
                var boost by remember { mutableIntStateOf(Store.boostDb) }
                Text("Volume boost for quiet recordings")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Off", 3 to "+3 dB", 6 to "+6 dB", 9 to "+9 dB").forEach { (v, label) ->
                        FilterChip(selected = boost == v, onClick = { boost = v; Store.boostDb = v }, label = { Text(label) })
                    }
                }
                var mix by remember { mutableStateOf(Store.downmixStereo) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Mix surround to stereo")
                        Text("For 5.1 files (like surround Opus) on phone speakers or earbuds. Turn off for a surround system. Applies next time the app starts.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = mix, onCheckedChange = { mix = it; Store.downmixStereo = it })
                }
                var ff by remember { mutableStateOf(Store.ffmpegDecoder) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Use FFmpeg decoder")
                        Text("Decodes audio in software instead of the phone's decoder. Fixes stutter or distortion on some files (like 5.1 Opus). Applies next time the app starts.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = ff, onCheckedChange = { ff = it; Store.ffmpegDecoder = it })
                }
                var fx by remember { mutableStateOf(Store.systemAudioEffects) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Let system audio effects apply")
                        Text("Lets Dolby / equalizer / spatial audio treat this like music instead of speech. Applies next time the app starts.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = fx, onCheckedChange = { fx = it; Store.systemAudioEffects = it })
                }
                            }
                            else -> {
                Text("Appearance", style = MaterialTheme.typography.titleSmall)
                val appMode by AppTheme.mode.collectAsState()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (k, l) ->
                        FilterChip(selected = appMode == k, onClick = { AppTheme.set(k) }, label = { Text(l) })
                    }
                }
                Text("Reader page colors, including the paper-style Book theme, are in the reader's settings.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showZLogin) {
        val signedIn = zLibrary.isLoggedIn
        AlertDialog(onDismissRequest = { if (!zBusy) showZLogin = false }, title = { Text(if (signedIn) "Z-Library account" else "Connect Z-Library") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (signedIn) {
                    Text("This device is signed in to Z-Library.")
                } else if (zUseTokens) {
                    Text("Paste the remix_userid and remix_userkey values from a Z-Library session.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = zUserId, onValueChange = { zUserId = it }, label = { Text("remix_userid") }, singleLine = true)
                    OutlinedTextField(value = zUserKey, onValueChange = { zUserKey = it }, label = { Text("remix_userkey") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                } else {
                    OutlinedTextField(value = zEmail, onValueChange = { zEmail = it }, label = { Text("Email") }, singleLine = true)
                    OutlinedTextField(value = zPassword, onValueChange = { zPassword = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
                if (!signedIn) {
                    TextButton(onClick = { zMessage = null; zWebMessage = null; showZLogin = false; showZWebLogin = true }, enabled = !zBusy) {
                        Text("Sign in with browser (recommended)")
                    }
                    TextButton(onClick = { zUseTokens = !zUseTokens; zMessage = null }, enabled = !zBusy) {
                        Text(if (zUseTokens) "Use email and password instead" else "Use account tokens instead")
                    }
                }
                zMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (zBusy) CircularProgressIndicator()
            } },
            confirmButton = {
                if (signedIn) {
                    TextButton(onClick = { zLibrary.logout(); zMessage = null; showZLogin = false }) { Text("Sign out") }
                } else {
                    TextButton(
                        enabled = !zBusy && (if (zUseTokens) zUserId.isNotBlank() && zUserKey.isNotBlank() else zEmail.isNotBlank() && zPassword.isNotBlank()),
                        onClick = {
                            zBusy = true; zMessage = null
                            settingsScope.launch {
                                runCatching {
                                    if (zUseTokens) zLibrary.loginWithTokens(zUserId.trim(), zUserKey.trim())
                                    else zLibrary.login(zEmail.trim(), zPassword)
                                }
                                    .onSuccess { zPassword = ""; zUserKey = ""; showZLogin = false }
                                    .onFailure { zMessage = it.message ?: "Sign-in failed." }
                                zBusy = false
                            }
                        },
                    ) { Text("Sign in") }
                }
            },
            dismissButton = { TextButton(onClick = { showZLogin = false }, enabled = !zBusy) { Text("Cancel") } })
    }
    if (showZWebLogin) {
        val loginBase = ZLibraryClient.normalizeDomain(zLibraryHost.ifBlank { ZLibraryClient.DEFAULT_DOMAIN }) ?: ZLibraryClient.DEFAULT_DOMAIN
        AlertDialog(onDismissRequest = { if (!zWebBusy) showZWebLogin = false }, title = { Text("Z-Library sign-in") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Sign in on the page below, then tap \"I'm signed in\". If you land on a personal domain, Bookee will use it.", style = MaterialTheme.typography.bodySmall)
                zWebMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (zWebBusy) CircularProgressIndicator()
                AndroidView(factory = { ctx -> WebView(ctx).apply {
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    // Match the desktop browser profile used by Bookee's Z-Library fetch WebView.
                    // The mobile WebView profile can receive a different/unsupported challenge page.
                    settings.userAgentString = ZLibraryWebFetch.DESKTOP_UA
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webChromeClient = object : android.webkit.WebChromeClient() {
                        override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                            android.util.Log.w("BookeeZLoginWebView", "${message.message()} -- line ${message.lineNumber()} of ${message.sourceId()}")
                            return true
                        }
                    }
                    webViewClient = HttpsUpgradeWebViewClient()
                    loadUrl("$loginBase/login")
                    zWebView = this
                } }, modifier = Modifier.fillMaxWidth().height(420.dp))
            } },
            confirmButton = { TextButton(enabled = !zWebBusy, onClick = {
                val page = zWebView?.url
                val cookies = page?.let { CookieManager.getInstance().getCookie(it) }.orEmpty()
                val jar = cookies.split(";").mapNotNull { part ->
                    val pieces = part.trim().split("=", limit = 2)
                    if (pieces.size == 2) pieces[0] to pieces[1] else null
                }.toMap()
                val id = jar["remix_userid"].orEmpty()
                val key = jar["remix_userkey"].orEmpty()
                val origin = runCatching { java.net.URI(page!!).let { it.scheme + "://" + it.host } }.getOrNull()
                if (id.isBlank() || key.isBlank() || origin == null) {
                    zWebMessage = "No Z-Library sign-in found on this page yet. Finish signing in first."
                } else {
                    zWebBusy = true; zWebMessage = null
                    settingsScope.launch {
                        val client = ZLibraryClient(context.applicationContext, origin)
                        val check = runCatching { client.loginWithTokens(id, key) }
                        // The website session is valid even if the API check fails, so keep it either way.
                        if (check.isFailure) client.saveTokens(id, key)
                        discoveryPrefs.edit().putString("z_library_domain", origin).apply()
                        zLibraryHost = origin
                        CookieManager.getInstance().flush()
                        zWebBusy = false
                        if (check.isSuccess) showZWebLogin = false
                        else zWebMessage = "Signed in and saved, but Z-Library's API check failed: " + (check.exceptionOrNull()?.message ?: "unknown error")
                    }
                }
            }) { Text("I'm signed in") } },
            dismissButton = { TextButton(onClick = { showZWebLogin = false }, enabled = !zWebBusy) { Text("Cancel") } })
    }
    if (showGrLogin) {
        AlertDialog(onDismissRequest = { showGrLogin = false }, title = { Text("Goodreads") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (grUser != null) "Your list is set. To change it, open a different page below and tap \"Use this page as my list\"."
                    else "1) Sign in to Goodreads below. 2) Open the page with the books you want (for example My Books > Want to Read). 3) Tap \"Use this page as my list\". Bookee remembers the page and re-reads it later, so new books you add show up.",
                    style = MaterialTheme.typography.bodySmall,
                )
                AndroidView(factory = { ctx -> WebView(ctx).apply {
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    settings.userAgentString = ZLibraryWebFetch.DESKTOP_UA
                    settings.useWideViewPort = true; settings.loadWithOverviewMode = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = HttpsUpgradeWebViewClient()
                    loadUrl(grUser ?: "https://www.goodreads.com/user/sign_in")
                    grWebView = this
                } }, modifier = Modifier.fillMaxWidth().height(380.dp))
                grMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (grUser != null) TextButton(onClick = { Wishlist.forget(discoveryPrefs); grUser = null; grMsg = "Disconnected, and signed out of Goodreads in Bookee." }) { Text("Disconnect Goodreads") }
            } },
            confirmButton = {
                TextButton(onClick = {
                    val wv = grWebView
                    val pageUrl = wv?.url.orEmpty()
                    if (wv == null || !pageUrl.startsWith("http")) { grMsg = "Open a page first." }
                    else wv.evaluateJavascript(Wishlist.EXTRACT_EXPR) { raw ->
                        val text = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull()
                        val n = runCatching { Wishlist.adoptNow(discoveryPrefs, org.json.JSONObject(text.orEmpty()), pageUrl) }.getOrDefault(0)
                        if (n == 0) grMsg = "I didn't find any books on this page. Open your shelf (for example My Books > Want to Read) and try again."
                        else {
                            grUser = pageUrl; grMsg = "Found $n books on this page. Saved. Bookee will also follow the page's \"next\" links to get the rest."
                            CookieManager.getInstance().flush()
                            settingsScope.launch { Wishlist.sync(context.applicationContext, discoveryPrefs) }
                        }
                    }
                }) { Text("Use this page as my list") }
            },
            dismissButton = { TextButton(onClick = { showGrLogin = false }) { Text("Close") } })
    }
    if (showAbbLogin) {
        AlertDialog(onDismissRequest = { showAbbLogin = false }, title = { Text("AudiobookBay sign-in") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Sign in to the main AudiobookBay site. The community forum uses a separate account.")
                if (abbSaved != null) {
                    Text("Saved login: $abbSaved. Bookee signs in again by itself when the session runs out.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { AbbSession.forgetLogin(); abbSaved = null; abbMsg = "Saved login removed from this phone." }) { Text("Forget saved login") }
                } else {
                    Text("Or enter your login once. It is kept encrypted on this phone only, and used just to sign in to AudiobookBay again when needed.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(abbUser, { abbUser = it }, singleLine = true, label = { Text("Username") }, modifier = Modifier.fillMaxWidth(), enabled = !abbBusy)
                    OutlinedTextField(abbPass, { abbPass = it }, singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), enabled = !abbBusy)
                    Button(enabled = !abbBusy && abbUser.isNotBlank() && abbPass.isNotEmpty(), onClick = {
                        abbBusy = true; abbMsg = null
                        settingsScope.launch {
                            AbbSession.saveLogin(abbUser.trim(), abbPass)
                            val ok = runCatching { AbbSession.relogin(normalizeAbbHost(abbHost)) }.getOrDefault(false)
                            if (ok) { abbSaved = abbUser.trim(); abbPass = ""; abbMsg = "Signed in and remembered." }
                            else { AbbSession.forgetLogin(); abbMsg = "Couldn't sign in automatically (wrong login, or the site wants a check). Nothing was saved. Sign in on the page below instead." }
                            abbBusy = false
                        }
                    }) { Text(if (abbBusy) "Signing in…" else "Sign in & remember") }
                }
                abbMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
                AndroidView(factory = { ctx -> WebView(ctx).apply {
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptCookie(true); webViewClient = HttpsUpgradeWebViewClient()
                    loadUrl(normalizeAbbHost(abbHost) + "/member/login.php?r=%2F")
                } }, modifier = Modifier.fillMaxWidth().height(340.dp))
            } },
            confirmButton = { TextButton(onClick = { CookieManager.getInstance().flush(); AbbSession.snapshot(normalizeAbbHost(abbHost)); showAbbLogin = false }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { showAbbLogin = false }) { Text("Close") } })
    }

}

@Composable
private fun SettingSwitch(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(sub, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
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
private fun PlayerScreen(onBack: () -> Unit, onReadAlong: (Ebook) -> Unit) {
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
        PlayerContent(onBack, art, onReadAlong)
    }
}

@Composable
private fun PlayerContent(onBack: () -> Unit, art: Bitmap?, onReadAlong: (Ebook) -> Unit) {
    val p by AppModel.player.collectAsState()
    val s by AppModel.state.collectAsState()
    val c = AppModel.controller
    var full by rememberSaveable { mutableStateOf(false) }
    val fullOn = full && art != null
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
    var numbering by remember { mutableIntStateOf(0) }
    var numberFor by remember { mutableStateOf<Int?>(null) }
    val sections = remember(book, iv) { if (book != null) Sections.of(book) else emptyList() }
    val labels = remember(sections, numbering) { if (book != null) Sections.labels(book.id, sections) else emptyList() }
    val sectionIdx = if (sections.size >= 2) Sections.indexAt(sections, p.index, pos) else -1
    numberFor?.let { i ->
        AlertDialog(
            onDismissRequest = { numberFor = null },
            title = { Text(labels.getOrNull(i).orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { Text("Make this entry Chapter 1? Everything before it becomes front matter (intro, acknowledgements) and the rest is numbered from here.") },
            confirmButton = { TextButton(onClick = { book?.let { Store.setChapterStart(it.id, i) }; numbering++; numberFor = null }) { Text("Make this Chapter 1") } },
            dismissButton = { TextButton(onClick = { book?.let { Store.setChapterStart(it.id, null) }; numbering++; numberFor = null }) { Text("Reset numbering") } },
        )
    }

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
                if (sections.size >= 2) {
                    item { Text("Chapters", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium) }
                    item { Text("Hold an entry and choose \u201cMake this Chapter 1\u201d if the numbering is off.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall) }
                    items(sections.size) { i ->
                        ListItem(
                            modifier = Modifier.combinedClickable(
                                onClick = { AppModel.jumpTo(sections[i].fileIndex, sections[i].startMs); sheet = false },
                                onLongClick = { numberFor = i },
                            ),
                            headlineContent = { Text(labels[i], maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(fmt(sections[i].startMs) + if (book.files.size > 1) "  \u2022  part ${sections[i].fileIndex + 1}" else "") },
                            trailingContent = if (i == sectionIdx) ({ Text("Playing") }) else null,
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
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    if (fullOn) {
        // Full-page artwork behind the controls.
        Image(art!!.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
    }
    Scaffold(
        containerColor = if (fullOn) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (art != null) {
                        IconButton(onClick = { full = !full }) {
                            Icon(if (full) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, if (full) "Show artwork as a card" else "Artwork full screen")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(horizontal = 18.dp).fillMaxSize(),
            verticalArrangement = if (fullOn) Arrangement.Center else Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The cover takes whatever height is left after the controls, as large as it can be while staying square.
            if (!fullOn) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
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
                (if (sectionIdx >= 0) labels.getOrNull(sectionIdx) ?: p.title else p.title) + (if (p.count > 1) "  (${p.index + 1}/${p.count})" else ""),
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
                    onClick = { AppModel.togglePlay() },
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
                        DropdownMenuItem(text = { Text("End of this chapter") }, onClick = { AppModel.setSleep(null, atEndOfChapter = true); sleepMenu = false })
                        DropdownMenuItem(text = { Text("End of this file") }, onClick = { AppModel.setSleep(null, atEndOfFile = true); sleepMenu = false })
                        DropdownMenuItem(text = { Text("Off") }, onClick = { AppModel.setSleep(null); sleepMenu = false })
                        p.sleepNote?.let { note ->
                            Text("Recent:\n$note", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }
                }
                IconButton(onClick = { AppModel.addBookmark() }, modifier = Modifier.size(48.dp)) { Icon(Icons.Filled.BookmarkAdd, "Add bookmark", Modifier.size(28.dp)) }
                IconButton(onClick = { sheet = true }, modifier = Modifier.size(48.dp)) { Icon(Icons.Filled.Bookmarks, "Bookmarks and parts", Modifier.size(28.dp)) }
                val along = remember(book?.id, s.ebooks) { AppModel.ebookFor(book) }
                if (along != null) {
                    IconButton(onClick = { onReadAlong(along) }, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.MenuBook, "Read along in the ebook", Modifier.size(28.dp)) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    }
}

@Composable
internal fun PickerScreen(onDone: () -> Unit, onChoose: ((String, String) -> Unit)? = null) {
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
                        onClick = { if (onChoose != null) onChoose(current.first, current.second) else { AppModel.chooseRoot(current.first, current.second); onDone() } },
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    ) { Text(if (onChoose != null) "Tidy “${current.second}”" else "Use “${current.second}” as my audiobook folder") }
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
