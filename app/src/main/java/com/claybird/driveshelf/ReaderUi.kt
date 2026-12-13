@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.claybird.driveshelf

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Toc
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun ReaderScreen(book: Ebook, onBack: () -> Unit) {
    if (book.format == "pdf") { PdfScreen(book, onBack); return }

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = appDark()
    val s = remember(book.id) { ReaderSession(ctx, book, scope) }
    s.systemDark = dark
    val view = LocalView.current
    val activity = ctx.findActivity()

    LaunchedEffect(book.id) { s.open() }
    DisposableEffect(book.id) { onDispose { s.close() } }

    // Volume buttons turn pages (volume down = forward) unless a panel is open or the person turned this off.
    DisposableEffect(s) {
        VolumeKeys.handler = { forward ->
            if (!s.prefs.volumeKeys || s.sheet != null) false
            else { if (forward) s.next() else s.prev(); true }
        }
        onDispose { VolumeKeys.handler = null }
    }

    // Draw behind the camera cutout while reading; the text is pushed below it and the header sits either side of it.
    DisposableEffect(Unit) {
        val w = activity?.window
        val oldMode = w?.attributes?.layoutInDisplayCutoutMode ?: 0
        if (w != null) {
            val a = w.attributes
            a.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            w.attributes = a
            WindowCompat.setDecorFitsSystemWindows(w, false)
        }
        onDispose {
            if (w != null) {
                val a = w.attributes
                a.layoutInDisplayCutoutMode = oldMode
                w.attributes = a
                WindowCompat.setDecorFitsSystemWindows(w, true)
            }
        }
    }

    // Immersive while reading, bars back when the controls are up.
    LaunchedEffect(s.chrome, s.status) {
        val w = activity?.window ?: return@LaunchedEffect
        val c = WindowCompat.getInsetsController(w, view)
        if (s.chrome || s.status != "ready") c.show(WindowInsetsCompat.Type.systemBars())
        else {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(s.prefs.brightness) {
        val w = activity?.window ?: return@LaunchedEffect
        val a = w.attributes
        a.screenBrightness = if (s.prefs.brightness < 0f) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else s.prefs.brightness.coerceIn(0.02f, 1f)
        w.attributes = a
    }
    SideEffect { view.keepScreenOn = s.prefs.keepOn }
    DisposableEffect(Unit) {
        onDispose {
            activity?.window?.let { w ->
                WindowCompat.getInsetsController(w, view).show(WindowInsetsCompat.Type.systemBars())
                val a = w.attributes
                a.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                w.attributes = a
            }
            view.keepScreenOn = false
        }
    }
    LaunchedEffect(s.toast) { if (s.toast != null) { delay(1600); s.toast = null } }

    BackHandler {
        when {
            s.editHl != null -> s.editHl = null
            s.sheet != null -> s.sheet = null
            s.selStart >= 0 -> s.clearSelection()
            s.chrome -> s.chrome = false
            else -> onBack()
        }
    }

    val colors = s.colors
    val bg = Color(android.graphics.Color.parseColor(colors.bg))
    val fg = Color(android.graphics.Color.parseColor(colors.fg))

    // The top band: as tall as the camera cutout (at least a slim strip), so the text never starts under it.
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val cutout = remember(view, config.orientation, config.screenWidthDp, s.status, s.chrome) { ViewCompat.getRootWindowInsets(view)?.displayCutout }
    val band = with(density) { maxOf((cutout?.safeInsetTop ?: 0).toDp(), 26.dp) }
    val sidePad = with(density) { 16.dp + maxOf(cutout?.safeInsetLeft ?: 0, 0).toDp() } to with(density) { 16.dp + maxOf(cutout?.safeInsetRight ?: 0, 0).toDp() }
    val camera = cutout?.boundingRects?.firstOrNull { it.top <= 0 && it.width() < with(density) { config.screenWidthDp.dp.roundToPx() } }
    val half = config.screenWidthDp.dp / 2
    val leftRoom = ((camera?.let { with(density) { it.left.toDp() } } ?: half) - sidePad.first - 10.dp).coerceAtLeast(40.dp)
    val rightRoom = (config.screenWidthDp.dp - (camera?.let { with(density) { it.right.toDp() } } ?: half) - sidePad.second - 10.dp).coerceAtLeast(40.dp)

    Box(Modifier.fillMaxSize().background(bg)) {
        if (s.status != "error") {
            AndroidView(factory = { s.createWebView(it) }, modifier = Modifier.fillMaxSize().padding(top = band))
        }
        when (s.status) {
            "loading" -> Column(Modifier.fillMaxSize().background(bg), Arrangement.Center, Alignment.CenterHorizontally) {
                val d = s.downloadFrac
                if (d != null) CircularProgressIndicator(progress = { d }, color = fg) else CircularProgressIndicator(color = fg)
                Spacer(Modifier.height(16.dp))
                Text(if (d != null) "Downloading from Drive…" else "Opening…", color = fg)
            }
            "error" -> Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Text(s.error ?: "Could not open this book.", color = fg)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onBack) { Text("Back") }
            }
        }

        // Chapter on the left of the camera, progress on the right, while reading.
        if (s.status == "ready" && !s.chrome) {
            val left = s.leftMs?.let { " \u2022 ${fmtLeft(it)} left" } ?: ""
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth().height(band).padding(start = sidePad.first, end = sidePad.second),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    s.chapterTitle.ifBlank { s.title }, Modifier.width(leftRoom),
                    color = fg.copy(alpha = 0.55f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${(s.overall * 100).toInt()}%$left" + if (s.pageLabel.isNotEmpty()) " \u2022 ${s.pageLabel}" else "",
                    Modifier.width(rightRoom), color = fg.copy(alpha = 0.55f), fontSize = 11.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                )
            }
        }

        AnimatedVisibility(s.chrome && s.status == "ready", Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            TopAppBar(
                title = { Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (!s.comic) IconButton(onClick = { s.sheet = "search" }) { Icon(Icons.Filled.Search, "Search in book") }
                    IconButton(onClick = { s.toggleBookmark() }) {
                        Icon(if (s.bookmarkHere()) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, "Bookmark this page")
                    }
                    IconButton(onClick = { s.sheet = "contents" }) { Icon(Icons.Filled.Toc, "Contents, bookmarks and highlights") }
                    IconButton(onClick = { s.sheet = "settings" }) { Icon(Icons.Filled.TextFields, "Reading settings") }
                },
            )
        }

        AnimatedVisibility(s.chrome && s.status == "ready", Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            ReaderBottomBar(s)
        }

        // Selection actions
        if (s.selStart >= 0 && !s.comic) {
            SelectionBar(s, Modifier.align(Alignment.BottomCenter))
        }

        s.toast?.let {
            Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = 90.dp), shape = CircleShape, tonalElevation = 6.dp) {
                Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
    }

    s.editHl?.let { h -> HighlightDialog(s, h) }

    when (s.sheet) {
        "contents" -> ReaderSheet(s) { ContentsSheet(s) }
        "search" -> ReaderSheet(s) { SearchSheet(s) }
        "settings" -> ReaderSheet(s) { ReaderSettings(s) }
    }
}

@Composable
private fun ReaderSheet(s: ReaderSession, content: @Composable () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = { s.sheet = null }, sheetState = state) { content() }
}

@Composable
private fun ReaderBottomBar(s: ReaderSession) {
    var drag by remember { mutableFloatStateOf(-1f) }
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                s.chapterTitle.ifBlank { "Section ${s.section + 1}" },
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge,
            )
            Slider(
                value = if (drag >= 0f) drag else s.overall,
                onValueChange = { drag = it },
                onValueChangeFinished = { if (drag >= 0f) { s.seekOverall(drag); drag = -1f } },
            )
            val shown = if (drag >= 0f) drag else s.overall
            val left = s.leftMs?.let { " • ${fmtLeft(it)} left" } ?: ""
            Text(
                "${(shown * 100).toInt()}%$left" + if (s.pageLabel.isNotEmpty()) " • page ${s.pageLabel}" else "",
                style = MaterialTheme.typography.bodySmall,
            )
            AudioMini()
        }
    }
}

/** Audiobook controls, so you can read along without leaving the book. */
@Composable
fun AudioMini() {
    val p by AppModel.player.collectAsState()
    val along by AppModel.readAlong.collectAsState()
    if (!along || !p.hasMedia) return
    Column {
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.bookTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = { AppModel.skipBack() }) { Icon(Icons.Filled.FastRewind, "Back") }
            IconButton(onClick = {
                val c = AppModel.controller ?: return@IconButton
                if (c.isPlaying) c.pause() else c.play()
            }) { Icon(if (p.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or pause audiobook") }
            IconButton(onClick = { AppModel.skipForward() }) { Icon(Icons.Filled.FastForward, "Forward") }
        }
    }
}

@Composable
private fun SelectionBar(s: ReaderSession, modifier: Modifier) {
    var noteDialog by remember { mutableStateOf(false) }
    Surface(modifier.navigationBarsPadding().padding(12.dp), shape = MaterialTheme.shapes.large, tonalElevation = 8.dp, shadowElevation = 6.dp) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HL_COLORS.forEachIndexed { i, c ->
                    Box(Modifier.size(34.dp).clip(CircleShape).background(Color(c)).clickable { s.addHighlight(i) })
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { noteDialog = true }) { Icon(Icons.Filled.Edit, "Highlight with a note") }
                IconButton(onClick = { s.copy(s.selText); s.clearSelection() }) { Icon(Icons.Filled.ContentCopy, "Copy") }
                IconButton(onClick = { s.define(s.selText) }) { Icon(Icons.Filled.TravelExplore, "Look up") }
                IconButton(onClick = { s.share(s.selText) }) { Icon(Icons.Filled.Share, "Share") }
            }
        }
    }
    if (noteDialog) {
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { noteDialog = false },
            title = { Text("Add a note") },
            text = {
                Column {
                    Text("“${s.selText.take(160)}”", style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(note, { note = it }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = { s.addHighlight(0, note.trim()); noteDialog = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { noteDialog = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HighlightDialog(s: ReaderSession, h: EbookHl) {
    var note by remember(h.id) { mutableStateOf(h.note) }
    var color by remember(h.id) { mutableIntStateOf(h.color) }
    AlertDialog(
        onDismissRequest = { s.editHl = null },
        title = { Text("Highlight") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("“${h.text.take(300)}”", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HL_COLORS.forEachIndexed { i, c ->
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(Color(c))
                                .then(if (i == color) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                                .clickable { color = i },
                        )
                    }
                }
                OutlinedTextField(note, { note = it }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
                Row {
                    TextButton(onClick = { s.copy(h.text) }) { Text("Copy") }
                    TextButton(onClick = { s.share(h.text) }) { Text("Share") }
                    TextButton(onClick = { s.deleteHl(h); s.editHl = null }) { Text("Delete") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { s.saveHl(h.copy(note = note.trim(), color = color)); s.editHl = null }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { s.editHl = null }) { Text("Close") } },
    )
}

@Composable
private fun ContentsSheet(s: ReaderSession) {
    var tab by remember { mutableIntStateOf(0) }
    val p = s.pub
    Column(Modifier.fillMaxWidth().height(560.dp)) {
        TabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Contents") })
            Tab(tab == 1, { tab = 1 }, text = { Text("Bookmarks (${s.marks.size})") })
            Tab(tab == 2, { tab = 2 }, text = { Text("Highlights (${s.hls.size})") })
        }
        when (tab) {
            0 -> {
                val items = p?.toc?.takeIf { it.isNotEmpty() }
                LazyColumn(Modifier.fillMaxSize()) {
                    if (items != null) {
                        items(items) { t ->
                            val here = p.sectionIndex(t.path) == s.section
                            ListItem(
                                modifier = Modifier.clickable { s.openToc(t) },
                                headlineContent = {
                                    Text(t.title, Modifier.padding(start = (t.depth * 16).dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        color = if (here) MaterialTheme.colorScheme.primary else Color.Unspecified)
                                },
                            )
                            HorizontalDivider()
                        }
                    } else if (p != null) {
                        items(p.sections.indices.toList()) { i ->
                            ListItem(
                                modifier = Modifier.clickable { s.sheet = null; s.chrome = false; s.goSection(i, org.json.JSONObject().put("frac", 0.0)) },
                                headlineContent = { Text(p.titleOf(i)) },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
            1 -> {
                if (s.marks.isEmpty()) Text("No bookmarks yet. Tap the bookmark icon while reading.", Modifier.padding(24.dp))
                LazyColumn(Modifier.fillMaxSize()) {
                    items(s.marks.toList(), key = { it.id }) { m ->
                        ListItem(
                            modifier = Modifier.clickable { s.gotoMark(m) },
                            headlineContent = { Text(m.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            trailingContent = { IconButton(onClick = { s.deleteMark(m) }) { Icon(Icons.Filled.Delete, "Delete bookmark") } },
                        )
                        HorizontalDivider()
                    }
                }
            }
            else -> {
                if (s.hls.isEmpty()) Text("Press and hold a word, drag to select, then pick a colour.", Modifier.padding(24.dp))
                LazyColumn(Modifier.fillMaxSize()) {
                    items(s.hls.toList(), key = { it.id }) { h ->
                        ListItem(
                            modifier = Modifier.clickable { s.gotoHl(h) },
                            leadingContent = { Box(Modifier.size(16.dp).clip(CircleShape).background(Color(HL_COLORS[h.color.coerceIn(0, HL_COLORS.size - 1)]))) },
                            headlineContent = { Text(h.text, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { if (h.note.isNotBlank()) Text(h.note, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                            trailingContent = { IconButton(onClick = { s.sheet = null; s.editHl = h }) { Icon(Icons.Filled.Edit, "Edit highlight") } },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSheet(s: ReaderSession) {
    var q by remember { mutableStateOf(s.query) }
    Column(Modifier.fillMaxWidth().height(560.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                q, { q = it }, singleLine = true, label = { Text("Search in this book") },
                modifier = Modifier.weight(1f),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { s.search(q) }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            )
            IconButton(onClick = { s.search(q) }) { Icon(Icons.Filled.Search, "Search") }
        }
        if (s.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        if (!s.searching && s.query.isNotBlank() && s.hits.isEmpty()) Text("No matches.", Modifier.padding(24.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(s.hits.toList()) { h ->
                ListItem(
                    modifier = Modifier.clickable { s.openHit(h) },
                    headlineContent = { Text(h.snippet, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(h.chapter, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun PrefSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, show: (Float) -> String, onCommit: (Float) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value) }
    Column {
        Row { Text(label, Modifier.weight(1f)); Text(show(v), style = MaterialTheme.typography.bodySmall) }
        Slider(v, { v = it }, valueRange = range, onValueChangeFinished = { onCommit(v) })
    }
}

@Composable
private fun SwitchRow(label: String, sub: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onChange)
    }
}

@Composable
private fun ReaderSettings(s: ReaderSession) {
    val p = s.prefs
    Column(Modifier.fillMaxWidth().height(620.dp).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Theme")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("auto" to "Auto", "paper" to "Paper", "sepia" to "Sepia", "book" to "Book", "gray" to "Gray", "dark" to "Dark", "black" to "Black").forEach { (k, l) ->
                FilterChip(p.theme == k, { s.updatePrefs(p.copy(theme = k)) }, label = { Text(l) })
            }
        }
        if (!s.comic) {
            Text("Font")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("publisher" to "Book's own", "serif" to "Serif", "sans" to "Sans", "mono" to "Mono").forEach { (k, l) ->
                    FilterChip(p.font == k, { s.updatePrefs(p.copy(font = k)) }, label = { Text(l) })
                }
            }
            PrefSlider("Text size", p.fontPct.toFloat(), 60f..260f, { "${it.toInt()}%" }) { s.updatePrefs(p.copy(fontPct = it.toInt())) }
            PrefSlider("Line spacing", p.lineHeight, 1.0f..2.4f, { String.format(java.util.Locale.US, "%.2f", it) }) { s.updatePrefs(p.copy(lineHeight = it)) }
            PrefSlider("Margins", p.marginDp.toFloat(), 0f..64f, { "${it.toInt()} dp" }) { s.updatePrefs(p.copy(marginDp = it.toInt())) }
            if (p.overrideStyles) PrefSlider("Paragraph spacing", p.paraSpacing, 0f..2f, { String.format(java.util.Locale.US, "%.1f em", it) }) { s.updatePrefs(p.copy(paraSpacing = it)) }
            Text("Alignment")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("publisher" to "Book's own", "left" to "Left", "justify" to "Justified").forEach { (k, l) ->
                    FilterChip(p.align == k, { s.updatePrefs(p.copy(align = k)) }, label = { Text(l) })
                }
            }
            SwitchRow("Hyphenation", null, p.hyphenate) { s.updatePrefs(p.copy(hyphenate = it)) }
            SwitchRow("Override the book's styles", "Use your fonts, colours and paragraph spacing everywhere", p.overrideStyles) { s.updatePrefs(p.copy(overrideStyles = it)) }
            SwitchRow("Scroll instead of pages", null, p.scrollMode) { s.updatePrefs(p.copy(scrollMode = it)) }
        }
        if (!p.scrollMode && !s.comic) SwitchRow("Two pages side by side when rotated", "Shows a two-page spread in landscape", p.twoPage) { s.updatePrefs(p.copy(twoPage = it)) }
        if (!p.scrollMode || s.comic) SwitchRow("Animate page turns", null, p.animate) { s.updatePrefs(p.copy(animate = it)) }
        SwitchRow("Turn pages with the volume buttons", "Volume down is the next page, volume up the previous one. Off, they control the volume as usual.", p.volumeKeys) { s.updatePrefs(p.copy(volumeKeys = it), reload = false) }
        SwitchRow("Swap left and right tap zones", null, p.swapTaps) { s.updatePrefs(p.copy(swapTaps = it)) }
        if (s.comic) SwitchRow("Right-to-left (manga)", null, p.rtl) { s.updatePrefs(p.copy(rtl = it)) }
        SwitchRow("Keep screen on", null, p.keepOn) { s.updatePrefs(p.copy(keepOn = it), reload = false) }
        SwitchRow("Use system brightness", null, p.brightness < 0f) { s.updatePrefs(p.copy(brightness = if (it) -1f else 0.6f), reload = false) }
        if (p.brightness >= 0f) PrefSlider("Brightness", p.brightness, 0.02f..1f, { "${(it * 100).toInt()}%" }) { s.updatePrefs(p.copy(brightness = it), reload = false) }
        Text(
            "Tap the left or right edge, or swipe, to turn pages. Tap the middle for controls.",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(24.dp))
    }
}
