@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.claybird.driveshelf

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.collectAsState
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

@Composable
private fun PdfViewer(book: Ebook, doc: PdfDoc, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val saved = remember(book.id) { EbookStore.positions()[book.id] }
    val start = (saved?.section ?: 0).coerceIn(0, doc.count - 1)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = start)
    var chrome by remember { mutableStateOf(false) }
    var night by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var jump by remember { mutableStateOf(false) }
    var marksDialog by remember { mutableStateOf(false) }
    var marks by remember { mutableStateOf(EbookStore.allMarks().filter { it.bookId == book.id && !it.deleted }.sortedBy { it.section }) }
    var drag by remember { mutableFloatStateOf(-1f) }
    val hScroll = rememberScrollState()
    val widthDp = LocalConfiguration.current.screenWidthDp
    val density = LocalDensity.current
    val pxWidth = with(density) { (widthDp.dp * zoom).toPx() }.toInt().coerceAtLeast(200)
    val page = listState.firstVisibleItemIndex

    // Save the position as pages go by; sync on the way out.
    LaunchedEffect(Unit) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { p ->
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

    Box(Modifier.fillMaxSize().background(if (night) Color.Black else Color(0xFFE6E6E6))) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                // Two-finger pinch zooms; one-finger scrolling is left alone.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.changes.size >= 2) {
                            val z = ev.calculateZoom()
                            if (z != 1f) { zoom = (zoom * z).coerceIn(1f, 4f); ev.changes.forEach { it.consume() } }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(List(doc.count) { it }) { i, _ ->
                val bmp by produceState<Bitmap?>(null, i, pxWidth) { value = runCatching { doc.render(i, pxWidth) }.getOrNull() }
                Box(Modifier.fillMaxWidth().horizontalScroll(hScroll)) {
                    val b = bmp
                    if (b != null) {
                        Image(
                            b.asImageBitmap(), "Page ${i + 1}",
                            modifier = Modifier.width(widthDp.dp * zoom).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { chrome = !chrome },
                            contentScale = ContentScale.FillWidth,
                            colorFilter = if (night) ColorFilter.colorMatrix(INVERT) else null,
                        )
                    } else {
                        Box(Modifier.width(widthDp.dp * zoom).aspectRatio(1f / doc.ratio).background(if (night) Color.DarkGray else Color.White))
                    }
                }
            }
        }

        if (!chrome) {
            Text(
                "${page + 1} / ${doc.count}", style = MaterialTheme.typography.labelSmall,
                color = if (night) Color.LightGray else Color.DarkGray,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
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
                    IconButton(onClick = { night = !night }) { Icon(Icons.Filled.DarkMode, "Night mode") }
                },
                modifier = Modifier.align(Alignment.TopCenter),
            )
            Surface(Modifier.align(Alignment.BottomCenter), tonalElevation = 3.dp) {
                Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    val shown = if (drag >= 0f) (drag * (doc.count - 1)).toInt() else page
                    Text("Page ${shown + 1} of ${doc.count}" + if (zoom > 1.05f) " • ${(zoom * 100).toInt()}%" else "", style = MaterialTheme.typography.bodySmall)
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    Slider(
                        value = if (drag >= 0f) drag else if (doc.count <= 1) 0f else page.toFloat() / (doc.count - 1),
                        onValueChange = { drag = it },
                        onValueChangeFinished = {
                            val target = (drag * (doc.count - 1)).toInt()
                            drag = -1f
                            scope.launch { listState.scrollToItem(target) }
                        },
                    )
                    Row {
                        TextButton(onClick = { zoom = 1f }) { Text("Fit width") }
                        TextButton(onClick = { zoom = (zoom + 0.5f).coerceAtMost(4f) }) { Text("Zoom in") }
                        TextButton(onClick = { zoom = (zoom - 0.5f).coerceAtLeast(1f) }) { Text("Zoom out") }
                    }
                    AudioMini()
                }
            }
        }
    }

    if (jump) {
        var text by remember { mutableStateOf("") }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        AlertDialog(
            onDismissRequest = { jump = false },
            title = { Text("Go to page") },
            text = { OutlinedTextField(text, { text = it.filter(Char::isDigit) }, singleLine = true, label = { Text("1 – ${doc.count}") }, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(onClick = { text.toIntOrNull()?.let { n -> scope.launch { listState.scrollToItem((n - 1).coerceIn(0, doc.count - 1)) } }; jump = false }) { Text("Go") } },
            dismissButton = { TextButton(onClick = { jump = false }) { Text("Cancel") } },
        )
    }
    if (marksDialog) {
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        AlertDialog(
            onDismissRequest = { marksDialog = false },
            title = { Text("Bookmarks") },
            text = {
                if (marks.isEmpty()) Text("No bookmarks yet.") else Column {
                    marks.forEach { m ->
                        ListItem(
                            modifier = Modifier.clickable { scope.launch { listState.scrollToItem(m.section) }; marksDialog = false },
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
