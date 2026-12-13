@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.claybird.driveshelf

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import android.graphics.Color as AColor

private class PdfDoc(file: File) {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(pfd)
    private val lock = Mutex()
    val count = renderer.pageCount
    val ratio: Float = renderer.openPage(0).use { it.height.toFloat() / it.width }
    private val cache = object : LruCache<String, Bitmap>(72 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    suspend fun render(i: Int, width: Int): Bitmap {
        val key = "$i@$width"
        cache.get(key)?.let { return it }
        return lock.withLock {
            cache.get(key)?.let { return@withLock it }
            withContext(Dispatchers.Default) {
                renderer.openPage(i).use { page ->
                    val h = (width.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(AColor.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    cache.put(key, bmp)
                    bmp
                }
            }
        }
    }

    suspend fun cover(): Bitmap = render(0, 500)

    fun close() = runCatching { renderer.close(); pfd.close() }
}

private val INVERT = ColorMatrix(floatArrayOf(
    -1f, 0f, 0f, 0f, 255f,
    0f, -1f, 0f, 0f, 255f,
    0f, 0f, -1f, 0f, 255f,
    0f, 0f, 0f, 1f, 0f,
))

@Composable
fun PdfScreen(book: Ebook, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var file by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var dl by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(book.id) {
        try {
            withTimeoutOrNull(4_000) { EbookSync.run() }
            file = withContext(Dispatchers.IO) { EbookFiles.get(ctx, book) { d, t -> if (t > 0) dl = d.toFloat() / t } }
        } catch (e: Exception) {
            error = e.message ?: "Could not download this PDF."
        }
    }
    val doc = remember(file) { file?.let { runCatching { PdfDoc(it) }.onFailure { e -> error = "Could not open this PDF: ${e.message}" }.getOrNull() } }
    DisposableEffect(doc) { onDispose { doc?.close() } }

    BackHandler(onBack = onBack)

    when {
        error != null -> Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(error!!)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onBack) { Text("Back") }
        }
        doc == null -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            val d = dl
            if (d != null) CircularProgressIndicator(progress = { d }) else CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text("Downloading from Drive…")
        }
        else -> PdfViewer(book, doc, onBack)
    }
}

private val SEPIA = ColorMatrix(floatArrayOf(
    0.97f, 0f, 0f, 0f, 0f,
    0f, 0.92f, 0f, 0f, 0f,
    0f, 0f, 0.78f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
))

@Composable
private fun PdfViewer(book: Ebook, doc: PdfDoc, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val saved = remember(book.id) { EbookStore.positions()[book.id] }
    var page by remember { mutableIntStateOf((saved?.section ?: 0).coerceIn(0, doc.count - 1)) }
    var rp by remember { mutableStateOf(EbookStore.prefs()) }
    fun setPrefs(p: ReaderPrefs) { rp = p; EbookStore.savePrefs(p) }
    val colors = ReaderTheme.colors(rp, appDark())
    val night = colors.dark
    val sepia = !night && (rp.theme == "sepia" || rp.theme == "book")
    val bg = when {
        night -> Color(android.graphics.Color.parseColor(colors.bg))
        sepia -> Color(0xFFD8CCB4)
        else -> Color(0xFFE6E6E6)
    }
    val tint = when {
        night -> ColorFilter.colorMatrix(INVERT)
        sepia -> ColorFilter.colorMatrix(SEPIA)
        else -> null
    }
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val spread = rp.twoPage && landscape && doc.count > 1
    // With spreads the cover sits alone, then pages pair up: [0] [1 2] [3 4] ...
    fun spreadOf(p: Int) = if (!spread) p else if (p == 0) 0 else (p + 1) / 2
    fun firstOf(sp: Int) = if (!spread) sp else if (sp == 0) 0 else 2 * sp - 1
    val spreadCount = if (!spread) doc.count else 1 + doc.count / 2
    val pager = key(spread) { rememberPagerState(initialPage = spreadOf(page).coerceIn(0, spreadCount - 1)) { spreadCount } }

    var chrome by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    var jump by remember { mutableStateOf(false) }
    var marksDialog by remember { mutableStateOf(false) }
    var marks by remember { mutableStateOf(EbookStore.allMarks().filter { it.bookId == book.id && !it.deleted }.sortedBy { it.section }) }
    var drag by remember { mutableFloatStateOf(-1f) }
    val density = LocalDensity.current

    fun goTo(n: Int) {
        val t = spreadOf(n.coerceIn(0, doc.count - 1))
        scope.launch { if (rp.animate) pager.animateScrollToPage(t) else pager.scrollToPage(t) }
    }
    fun step(delta: Int) {
        val t = (pager.currentPage + delta).coerceIn(0, spreadCount - 1)
        scope.launch { if (rp.animate) pager.animateScrollToPage(t) else pager.scrollToPage(t) }
    }

    val volumeKeysOn by androidx.compose.runtime.rememberUpdatedState(rp.volumeKeys)
    DisposableEffect(Unit) {
        VolumeKeys.handler = { forward -> if (!volumeKeysOn || jump || marksDialog) false else { step(if (forward) 1 else -1); true } }
        onDispose { VolumeKeys.handler = null }
    }

    // Save the position as pages turn; sync on the way out.
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.collect { sp ->
            val p = firstOf(sp).coerceIn(0, doc.count - 1)
            page = p
            zoom = 1f; off = Offset.Zero
            val overall = if (doc.count <= 1) 0f else p.toFloat() / (doc.count - 1)
            EbookStore.savePos(EbookPos(book.id, p, 0f, overall, p >= doc.count - 1, System.currentTimeMillis()))
            AppModel.refreshEbookState()
        }
    }
    LaunchedEffect(Unit) { while (true) { delay(60_000); EbookSync.run() } }
    DisposableEffect(Unit) { onDispose { AppModel.syncEbooks() } }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            if (!EbookCovers.file(ctx, book.id).exists()) runCatching { EbookCovers.saveBitmap(ctx, book.id, doc.cover()) }
        }
    }

    Box(Modifier.fillMaxSize().background(bg)) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val boxW = constraints.maxWidth.toFloat()
            val boxH = constraints.maxHeight.toFloat()
            val slotsPerScreen = if (spread) 2 else 1
            val slotWidthDp = with(density) { (boxW / slotsPerScreen).toDp() }
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = zoom <= 1.02f, beyondViewportPageCount = 1) { sp ->
                val first = firstOf(sp)
                val pages = if (!spread) listOf(first) else listOfNotNull(first, (first + 1).takeIf { sp != 0 && it < doc.count })
                Row(
                    Modifier.fillMaxSize()
                        .pointerInput(rp.swapTaps) {
                            detectTapGestures(onTap = { o ->
                                val w = size.width
                                val left = o.x < w * 0.3f
                                val right = o.x > w * 0.7f
                                when {
                                    zoom > 1.02f -> chrome = !chrome
                                    left -> step(if (rp.swapTaps) 1 else -1)
                                    right -> step(if (rp.swapTaps) -1 else 1)
                                    else -> chrome = !chrome
                                }
                            })
                        }
                        .pointerInput(Unit) {
                            // Two-finger pinch zooms; one finger pans only while zoomed, otherwise the pager gets the swipe.
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val multi = ev.changes.size >= 2
                                    if (multi || zoom > 1.02f) {
                                        val z = if (multi) ev.calculateZoom() else 1f
                                        val pan = ev.calculatePan()
                                        if (z != 1f || pan != Offset.Zero) {
                                            zoom = (zoom * z).coerceIn(1f, 4f)
                                            val mx = (zoom - 1f) * boxW / 2f
                                            val my = (zoom - 1f) * boxH / 2f
                                            off = if (zoom <= 1.02f) Offset.Zero else Offset((off.x + pan.x).coerceIn(-mx, mx), (off.y + pan.y).coerceIn(-my, my))
                                            ev.changes.forEach { it.consume() }
                                        }
                                    }
                                } while (ev.changes.any { it.pressed })
                            }
                        }
                        .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = off.x; translationY = off.y },
                    horizontalArrangement = Arrangement.Center,
                ) {
                    pages.forEach { i ->
                        val pxW = (boxW / slotsPerScreen * zoom).toInt().coerceIn(300, 2600)
                        val bmp by produceState<Bitmap?>(null, i, pxW) { value = runCatching { doc.render(i, pxW) }.getOrNull() }
                        Box(Modifier.width(slotWidthDp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            val b = bmp
                            if (b != null) {
                                Image(b.asImageBitmap(), "Page ${i + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit, colorFilter = tint)
                            } else {
                                Box(Modifier.fillMaxHeight().aspectRatio(1f / doc.ratio).background(if (night) Color.DarkGray else Color.White))
                            }
                        }
                    }
                }
            }
        }

        if (!chrome) {
            val label = if (spread && page > 0 && page + 1 < doc.count) "${page + 1}–${page + 2} / ${doc.count}" else "${page + 1} / ${doc.count}"
            Text(
                label, style = MaterialTheme.typography.labelSmall,
                color = if (night) Color.LightGray else Color.DarkGray,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
            )
        }

        if (chrome) {
            val here = marks.any { it.section == page }
            TopAppBar(
                title = { Text(EbookStore.meta(book.id)?.title ?: book.fileTitle, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { jump = true }) { Icon(Icons.Filled.FormatListNumbered, "Go to page") }
                    IconButton(onClick = {
                        val now = System.currentTimeMillis()
                        val existing = marks.firstOrNull { it.section == page }
                        if (existing != null) EbookStore.putMark(existing.copy(deleted = true, updatedAt = now))
                        else EbookStore.putMark(EbookMark(EbookStore.newId(), book.id, page, 0f, "Page ${page + 1}", now, now))
                        marks = EbookStore.allMarks().filter { it.bookId == book.id && !it.deleted }.sortedBy { it.section }
                    }) { Icon(if (here) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, "Bookmark this page") }
                    IconButton(onClick = { marksDialog = true }) { Icon(Icons.Filled.Bookmarks, "Bookmarks") }
                },
                modifier = Modifier.align(Alignment.TopCenter),
            )
            Surface(Modifier.align(Alignment.BottomCenter), tonalElevation = 3.dp) {
                Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    val shown = if (drag >= 0f) (drag * (doc.count - 1)).toInt() else page
                    Text("Page ${shown + 1} of ${doc.count}" + if (zoom > 1.05f) " • ${(zoom * 100).toInt()}%" else "", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = if (drag >= 0f) drag else if (doc.count <= 1) 0f else page.toFloat() / (doc.count - 1),
                        onValueChange = { drag = it },
                        onValueChangeFinished = {
                            val target = (drag * (doc.count - 1)).toInt()
                            drag = -1f
                            goTo(target)
                        },
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf("auto" to "Auto", "paper" to "Paper", "sepia" to "Sepia", "book" to "Book", "gray" to "Gray", "dark" to "Dark", "black" to "Black").forEach { (k, l) ->
                            FilterChip(rp.theme == k, { setPrefs(rp.copy(theme = k)) }, label = { Text(l) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (landscape) FilterChip(rp.twoPage, { setPrefs(rp.copy(twoPage = !rp.twoPage)) }, label = { Text("Two pages") })
                        TextButton(onClick = { zoom = 1f; off = Offset.Zero }) { Text("Reset zoom") }
                    }
                    AudioMini()
                }
            }
        }
    }

    if (jump) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { jump = false },
            title = { Text("Go to page") },
            text = { OutlinedTextField(text, { text = it.filter(Char::isDigit) }, singleLine = true, label = { Text("1 – ${doc.count}") }, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(onClick = { text.toIntOrNull()?.let { n -> goTo(n - 1) }; jump = false }) { Text("Go") } },
            dismissButton = { TextButton(onClick = { jump = false }) { Text("Cancel") } },
        )
    }
    if (marksDialog) {
        AlertDialog(
            onDismissRequest = { marksDialog = false },
            title = { Text("Bookmarks") },
            text = {
                if (marks.isEmpty()) Text("No bookmarks yet.") else Column {
                    marks.forEach { m ->
                        ListItem(
                            modifier = Modifier.clickable { goTo(m.section); marksDialog = false },
                            headlineContent = { Text(m.label) },
                            trailingContent = {
                                IconButton(onClick = {
                                    EbookStore.putMark(m.copy(deleted = true, updatedAt = System.currentTimeMillis()))
                                    marks = EbookStore.allMarks().filter { it.bookId == book.id && !it.deleted }.sortedBy { it.section }
                                }) { Icon(Icons.Filled.Delete, "Delete") }
                            },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { marksDialog = false }) { Text("Close") } },
        )
    }
    BackHandler(enabled = chrome) { chrome = false }
}
