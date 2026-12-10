@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.claybird.driveshelf

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One book the app plans to create in Drive, as the person sees and edits it. */
data class ReviewBook(
    val id: Int,
    val title: String,
    val author: String,
    val fromName: String,
    val match: Covers.Meta?,
    val files: List<File>,
    val include: Boolean = true,
    val note: String = "",
    /** Artwork the person picked in this review. Null means use the catalog match's cover, if any. */
    val pick: CoverPick? = null,
    val noCover: Boolean = false,
)

/** A finished torrent waiting for the person to confirm how it will be filed. */
class Review(val torrentId: String, val torrentName: String, initial: List<ReviewBook>) {
    val books = mutableStateListOf<ReviewBook>().apply { addAll(initial) }
    var decision by mutableIntStateOf(UploadReview.PENDING)
    private var nextId = (initial.maxOfOrNull { it.id } ?: 0) + 1
    fun newId() = nextId++

    fun approvedPlan(): List<PlannedBook> =
        books.filter { it.include && it.files.isNotEmpty() }
            .map {
                val autoCover = it.match?.cover
                val art = when {
                    it.noCover -> null
                    it.pick != null -> it.pick
                    autoCover != null -> CoverPick(autoCover, null, auto = true)
                    else -> null
                }
                PlannedBook(it.title.replace('/', '-').trim().ifBlank { it.fromName }, it.files, it.author, art)
            }
}

object UploadReview {
    const val PENDING = 0
    const val APPROVED = 1
    const val SKIPPED = 2

    val pending = mutableStateMapOf<String, Review>()

    fun update(r: Review, id: Int, change: (ReviewBook) -> ReviewBook) {
        val i = r.books.indexOfFirst { it.id == id }
        if (i >= 0) r.books[i] = change(r.books[i])
    }

    /** Moves one file to another book, or to a new book when [toId] is null. Empty books disappear. */
    fun move(r: Review, file: File, fromId: Int, toId: Int?) {
        val from = r.books.indexOfFirst { it.id == fromId }
        if (from < 0) return
        val src = r.books[from]
        r.books[from] = src.copy(files = src.files - file)
        if (toId == null) {
            val t = BookGrouper.cleanTitle(file.nameWithoutExtension)
            r.books.add(ReviewBook(r.newId(), t, src.author, t, null, listOf(file)))
        } else {
            update(r, toId) { it.copy(files = it.files + file) }
        }
        r.books.removeAll { it.files.isEmpty() }
    }
}

private fun size(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(java.util.Locale.US, "%.0f MB", bytes / (1L shl 20).toDouble())
    else -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
}

@Composable
fun UploadReviewDialog(review: Review, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Review before upload", style = MaterialTheme.typography.titleLarge)
                        Text(review.torrentName, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
                }
                val count = review.books.count { it.include && it.files.isNotEmpty() }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { review.decision = UploadReview.SKIPPED; onClose() }, modifier = Modifier.weight(1f)) { Text("Not now") }
                    Button(
                        onClick = { review.decision = UploadReview.APPROVED; onClose() },
                        enabled = count > 0,
                        modifier = Modifier.weight(1f),
                    ) { Text(if (count == 1) "Upload 1 book" else "Upload $count books") }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(review.books, key = { it.id }) { book -> ReviewCard(review, book) }
                }
            }
        }
    }
}

@Composable
private fun ReviewCard(review: Review, book: ReviewBook) {
    val ctx = LocalContext.current
    var showFiles by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val shown = if (book.noCover) null else book.pick?.url ?: book.match?.cover
    val cover by produceState<Bitmap?>(null, shown, book.pick?.bytes) {
        val bytes = if (book.noCover) null else book.pick?.bytes
        value = when {
            bytes != null -> withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
            shown != null -> Covers.webBitmap(ctx, shown)
            else -> null
        }
    }
    if (picking) ReviewArtPicker(book, onDismiss = { picking = false }) { pick, none ->
        UploadReview.update(review, book.id) { it.copy(pick = pick, noCover = none) }
        picking = false
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(72.dp).clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .clickable { picking = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        val c = cover
                        if (c != null) Image(c.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else Text(if (book.noCover) "None" else "No art", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { picking = true }) { Text("Artwork", style = MaterialTheme.typography.labelSmall) }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(book.include, { c -> UploadReview.update(review, book.id) { it.copy(include = c) } })
                        Text(if (book.include) "Upload" else "Skip this one", style = MaterialTheme.typography.labelLarge)
                    }
                    OutlinedTextField(
                        value = book.title,
                        onValueChange = { t -> UploadReview.update(review, book.id) { it.copy(title = t) } },
                        label = { Text("Folder name") },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = book.include,
                    )
                }
            }
            val m = book.match
            Text(
                if (m != null) "Matched: ${m.title}" + (if (m.author.isNotEmpty()) " — ${m.author}" else "") +
                    (if (m.narrator.isNotEmpty()) " · read by ${m.narrator}" else "") + (if (m.series.isNotEmpty()) " · ${m.series}" else "")
                else "No confident catalog match" + (if (book.author.isNotEmpty()) " (author in files: ${book.author})" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
            if (book.note.isNotEmpty()) {
                Text(book.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
            if (book.title != book.fromName) {
                TextButton(onClick = { UploadReview.update(review, book.id) { it.copy(title = it.fromName) } }) {
                    Text("Use the file name instead: ${book.fromName}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val total = book.files.sumOf { it.length() }
            TextButton(onClick = { showFiles = !showFiles }) {
                Text("${book.files.size} file${if (book.files.size == 1) "" else "s"} · ${size(total)}  ${if (showFiles) "▴" else "▾"}")
            }
            if (showFiles) {
                book.files.forEach { f ->
                    var menu by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(f.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Move file") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                review.books.filter { it.id != book.id }.forEach { other ->
                                    DropdownMenuItem(
                                        text = { Text("Move to: ${other.title}".take(60)) },
                                        onClick = { menu = false; UploadReview.move(review, f, book.id, other.id) },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Move to a new book") },
                                    onClick = { menu = false; UploadReview.move(review, f, book.id, null) },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(0.dp))
        }
    }
}

/** Pick artwork for a book that isn't in Drive yet: catalog search, a photo from the phone, or none. */
@Composable
private fun ReviewArtPicker(book: ReviewBook, onDismiss: () -> Unit, onChoose: (CoverPick?, Boolean) -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var query by remember { mutableStateOf(BookGrouper.cleanTitle(book.match?.title ?: book.title)) }
    var results by remember { mutableStateOf<List<Covers.Candidate>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var nonce by remember { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(nonce) {
        loading = true
        results = Covers.webCandidates(query)
        loading = false
    }
    val gallery = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes != null && bytes.size <= 12 * 1024 * 1024) withContext(Dispatchers.Main) { onChoose(CoverPick(null, bytes), false) }
        }
    }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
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
                OutlinedButton(onClick = { onChoose(null, true) }) { Text("No artwork") }
                OutlinedButton(onClick = { onChoose(null, false) }) { Text("Automatic") }
            }
            if (loading) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (results.isEmpty()) Text("Nothing found. Try fewer words, or just the series name.", Modifier.padding(8.dp))
            LazyVerticalGrid(
                GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                gridItems(results, key = { it.kind + it.value }) { c -> CoverThumb(c) { onChoose(CoverPick(c.value, null), false) } }
            }
        }
    }
}
