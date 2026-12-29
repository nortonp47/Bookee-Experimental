package com.claybird.driveshelf

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Everything the Discover screen shows lives here, not in the screen, so leaving to another tab or screen and coming
 * back finds the same query, filters, results, sort and scroll position. A search keeps running if you leave mid-way.
 */
object DiscoveryState {
    var query by mutableStateOf("")
    var mediaType by mutableStateOf(DiscoveryMediaType.ALL)
    var field by mutableStateOf(DiscoveryField.KEYWORD)
    var results by mutableStateOf<List<DiscoveryResult>>(emptyList())
    var sortMode by mutableStateOf("relevance") // relevance, newest, oldest
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var searched by mutableStateOf(false)
    var catalogsOpen by mutableStateOf(false)
    var history by mutableStateOf<List<String>>(emptyList())
    val listState = LazyListState()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var historyLoaded = false
    private const val MAX_HISTORY = 20

    fun loadHistory(prefs: android.content.SharedPreferences) {
        if (historyLoaded) return
        historyLoaded = true
        history = prefs.getString("search_history", null).orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun saveHistory(prefs: android.content.SharedPreferences, list: List<String>) {
        history = list
        prefs.edit().putString("search_history", list.joinToString("\n")).apply()
    }

    fun forget(prefs: android.content.SharedPreferences, q: String) = saveHistory(prefs, history.filter { it != q })
    fun clearHistory(prefs: android.content.SharedPreferences) = saveHistory(prefs, emptyList())

    fun search(prefs: android.content.SharedPreferences, providers: List<DiscoveryProvider>) {
        val q = query.trim()
        if (q.isEmpty() || loading) return
        if (providers.isEmpty()) {
            error = "Turn on at least one catalog to search."
            return
        }
        saveHistory(prefs, listOf(q) + history.filter { !it.equals(q, ignoreCase = true) }.take(MAX_HISTORY - 1))
        loading = true
        error = null
        searched = true
        results = emptyList()
        val type = mediaType
        val fld = field
        scope.launch {
            val collected = mutableListOf<DiscoveryResult>()
            val failures = mutableListOf<String>()
            coroutineScope {
                providers.map { provider ->
                    async {
                        runCatching { provider.search(DiscoveryQuery(q, mediaType = type, field = fld)) }
                            .onSuccess { found -> synchronized(collected) { collected.addAll(found) } }
                            .onFailure { failure -> synchronized(failures) { failures += "${provider.source.name.replace('_', ' ')}: ${failure.message ?: "search failed"}" } }
                    }
                }.awaitAll()
            }
            results = collected.distinctBy { it.id }
            error = when {
                failures.isEmpty() -> null
                results.isEmpty() -> failures.joinToString("\n")
                else -> "Some catalogs did not respond: ${failures.joinToString("; ")}"
            }
            loading = false
            scope.launch { listState.scrollToItem(0) }
        }
    }
}

private fun displayFileSize(bytes: Long?): String? {
    if (bytes == null || bytes <= 0L) return null
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) { value /= 1024.0; unit++ }
    return if (unit == 0) "${value.toLong()} ${units[unit]}" else String.format(java.util.Locale.US, "%.1f %s", value, units[unit])
}
private fun yearOf(r: DiscoveryResult): Int? = r.publishedAt?.let { Regex("(?:1[5-9]|20)\\d{2}").find(it)?.value?.toIntOrNull() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoveryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("discovery_providers", Context.MODE_PRIVATE) }
    val st = DiscoveryState
    st.loadHistory(prefs)
    Wishlist.load(prefs)
    LaunchedEffect(Unit) { Wishlist.syncIfStale(context.applicationContext, prefs) }

    val zLibraryDomain = ZLibraryClient.savedDomain(prefs.getString("z_library_domain", null))
    val zLibrary = remember(zLibraryDomain) { ZLibraryClient(context.applicationContext, zLibraryDomain) }
    val zConnected = zLibrary.isLoggedIn
    val torznab = remember { TorznabSettings(context.applicationContext) }
    var enabledProviders by remember {
        mutableStateOf(
            mapOf(
                DiscoverySource.Z_LIBRARY to prefs.getBoolean("z_library", true),
                DiscoverySource.AUDIOBOOK_BAY to prefs.getBoolean("audiobook_bay", true),
                DiscoverySource.OPEN_LIBRARY to prefs.getBoolean("open_library", true),
                DiscoverySource.GUTENBERG to prefs.getBoolean("gutenberg", true),
                DiscoverySource.LIBRIVOX to prefs.getBoolean("librivox", true),
                DiscoverySource.INTERNET_ARCHIVE to prefs.getBoolean("internet_archive", true),
                DiscoverySource.TORZNAB to prefs.getBoolean("torznab", true),
            ),
        )
    }

    val shownResults = remember(st.results, st.sortMode) {
        when (st.sortMode) {
            "newest" -> st.results.sortedWith(compareByDescending<DiscoveryResult> { yearOf(it) != null }.thenByDescending { yearOf(it) ?: 0 })
            "oldest" -> st.results.sortedWith(compareByDescending<DiscoveryResult> { yearOf(it) != null }.thenBy { yearOf(it) ?: 0 })
            else -> st.results
        }
    }

    val allProviders: List<DiscoveryProvider> = remember(zConnected) {
        buildList {
            if (zConnected) add(zLibrary.asDiscoveryProvider())
            add(AudiobookBayProvider(normalizeAbbHost(prefs.getString("abb_hostname", null))))
            add(OpenLibraryProvider())
            add(GutendexProvider())
            add(LibriVoxProvider())
            add(InternetArchiveProvider())
            torznab.provider()?.let { add(it) }
        }
    }
    val providers = allProviders.filter {
        enabledProviders[it.source] != false &&
            (st.mediaType == DiscoveryMediaType.ALL ||
                (st.mediaType == DiscoveryMediaType.EBOOK && it.source in setOf(DiscoverySource.Z_LIBRARY, DiscoverySource.OPEN_LIBRARY, DiscoverySource.GUTENBERG, DiscoverySource.TORZNAB)) ||
                (st.mediaType == DiscoveryMediaType.AUDIOBOOK && it.source in setOf(DiscoverySource.AUDIOBOOK_BAY, DiscoverySource.LIBRIVOX, DiscoverySource.INTERNET_ARCHIVE, DiscoverySource.TORZNAB)))
    }

    fun runSearch() {
        keyboard?.hide()
        st.search(prefs, providers)
    }

    // Download messages used to land on a screen you can't see from here; show them as a toast-style bar instead.
    val snack = remember { SnackbarHostState() }
    val appState by AppModel.state.collectAsState()
    LaunchedEffect(appState.message) {
        val m = appState.message
        if (m != null) {
            snack.showSnackbar(m)
            AppModel.setMessage(null)
        }
    }

    val catalogs = listOfNotNull(
        DiscoverySource.Z_LIBRARY to "Z-Library",
        DiscoverySource.AUDIOBOOK_BAY to "AudiobookBay",
        DiscoverySource.OPEN_LIBRARY to "Open Library",
        DiscoverySource.GUTENBERG to "Gutenberg",
        DiscoverySource.LIBRIVOX to "LibriVox",
        DiscoverySource.INTERNET_ARCHIVE to "Internet Archive",
        if (torznab.isConfigured) DiscoverySource.TORZNAB to "Torznab" else null,
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Discover") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
        modifier = Modifier.imePadding(),
    ) { padding ->
        LazyColumn(
            state = st.listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ---- search box ----
            item {
                OutlinedTextField(
                    value = st.query,
                    onValueChange = { st.query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Title, author, or keyword") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = {
                        if (st.query.isNotEmpty()) IconButton(onClick = { st.query = "" }) { Icon(Icons.Filled.Close, "Clear") }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                )
            }
            // ---- filters ----
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(DiscoveryMediaType.ALL to "Everything", DiscoveryMediaType.EBOOK to "Ebooks", DiscoveryMediaType.AUDIOBOOK to "Audiobooks").forEach { (type, label) ->
                            FilterChip(selected = st.mediaType == type, onClick = { st.mediaType = type }, label = { Text(label) })
                        }
                        Spacer(Modifier.width(8.dp))
                        listOf(DiscoveryField.KEYWORD to "Keyword", DiscoveryField.TITLE to "Title", DiscoveryField.AUTHOR to "Author").forEach { (value, label) ->
                            FilterChip(selected = st.field == value, onClick = { st.field = value }, label = { Text(label) })
                        }
                    }
                    val on = catalogs.count { enabledProviders[it.first] != false }
                    TextButton(onClick = { st.catalogsOpen = !st.catalogsOpen }) {
                        Text("Catalogs: $on of ${catalogs.size} on")
                        Icon(if (st.catalogsOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
                    }
                    if (st.catalogsOpen) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            catalogs.forEach { (source, label) ->
                                FilterChip(
                                    selected = enabledProviders[source] != false,
                                    onClick = {
                                        val next = enabledProviders[source] == false
                                        enabledProviders = enabledProviders + (source to next)
                                        prefs.edit().putBoolean(source.name.lowercase(), next).apply()
                                    },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                }
            }
            item {
                Button(
                    onClick = ::runSearch,
                    enabled = st.query.isNotBlank() && !st.loading && providers.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (st.loading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("  Searching ${providers.size} catalogs…")
                    } else {
                        Icon(Icons.Filled.Search, contentDescription = null)
                        Text("  Search")
                    }
                }
            }
            st.error?.let { message ->
                item { Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }

            // ---- recent searches (while there is nothing else to show) ----
            if (st.results.isEmpty() && !st.loading && st.history.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Recent searches", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { st.clearHistory(prefs) }) { Text("Clear") }
                    }
                }
                items(st.history, key = { "h_$it" }) { q ->
                    ListItem(
                        modifier = Modifier.clickable { st.query = q; runSearch() },
                        leadingContent = { Icon(Icons.Filled.History, null) },
                        headlineContent = { Text(q, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { IconButton(onClick = { st.forget(prefs, q) }) { Icon(Icons.Filled.Close, "Remove from history") } },
                    )
                }
            }
            // ---- Goodreads want-to-read list ----
            if (st.results.isEmpty() && !st.loading) {
                val grConnected = Wishlist.listUrl(prefs) != null
                if (grConnected || Wishlist.items.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Want to read (${Wishlist.items.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (Wishlist.syncing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else TextButton(onClick = { scope.launch { Wishlist.sync(context.applicationContext, prefs) } }) { Text("Refresh") }
                        }
                    }
                    Wishlist.message?.let { m -> item { Text(m, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
                    items(Wishlist.items, key = { "w_" + it.title + "|" + it.author }) { w ->
                        ListItem(
                            modifier = Modifier.clickable { st.query = (w.shortTitle + " " + w.author).trim(); runSearch() },
                            leadingContent = { Icon(Icons.Filled.Search, null) },
                            headlineContent = { Text(w.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { if (w.author.isNotBlank()) Text(w.author, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                } else {
                    item { Text("Connect Goodreads in Settings > Accounts to see your want-to-read list here.", style = MaterialTheme.typography.bodySmall) }
                }
            }
            if (st.searched && !st.loading && st.results.isEmpty() && st.error == null) {
                item { Text("No results found. Try a different search or turn on more catalogs.", style = MaterialTheme.typography.bodyMedium) }
            }

            // ---- results ----
            if (st.results.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${st.results.size} results for “${st.query.trim()}”", style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("relevance" to "Relevance", "newest" to "Newest year", "oldest" to "Oldest year").forEach { (k, l) ->
                                FilterChip(selected = st.sortMode == k, onClick = { st.sortMode = k }, label = { Text(l) })
                            }
                        }
                    }
                }
            }
            items(shownResults, key = { it.id }) { item ->
                Column {
                    if (Wishlist.matches(item.title)) {
                        Text("On your want-to-read list", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    ResultCard(item, zLibrary, torznab, prefs, scope)
                }
            }
        }
    }
}

@Composable
private fun ResultCard(
    item: DiscoveryResult,
    zLibrary: ZLibraryClient,
    torznab: TorznabSettings,
    prefs: android.content.SharedPreferences,
    scope: CoroutineScope,
) {
    val context = LocalContext.current
    val format = item.format?.takeIf { it.isNotBlank() } ?: extractFileFormat(item.title)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val coverUrl = item.coverUrl
                if (coverUrl != null) {
                    val bmp by produceState<android.graphics.Bitmap?>(null, coverUrl) {
                        value = runCatching { Covers.webBitmap(context.applicationContext, coverUrl) }.getOrNull()
                    }
                    Box(
                        Modifier.size(width = 72.dp, height = 104.dp).clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        bmp?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    item.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    val meta = listOfNotNull(
                        item.source.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() },
                        format?.uppercase(),
                        displayFileSize(item.sizeBytes),
                        item.seeders?.let { "$it seeders" },
                        item.publishedAt?.takeIf { it.isNotBlank() },
                        item.duration?.takeIf { it.isNotBlank() },
                        item.language?.takeIf { it.isNotBlank() },
                    ).joinToString("  ·  ")
                    Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            item.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item.detailUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                    TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }) { Text("View source") }
                }
                Spacer(Modifier.weight(1f))
                when (item.source) {
                    DiscoverySource.AUDIOBOOK_BAY -> Button(onClick = {
                        scope.launch {
                            val abb = AudiobookBayProvider(normalizeAbbHost(prefs.getString("abb_hostname", null)))
                            runCatching { abb.magnetFor(item) }
                                .onSuccess { magnet ->
                                    TorrentHints.save(TorrentHints.infoHash(magnet), item, abb.lastDescription)
                                    startTorrentDownload(context, TorrentDownloadService.ACTION_START_MAGNET, TorrentDownloadService.EXTRA_MAGNET, magnet, "AudiobookBay torrent added to Bookee downloads.")
                                }
                                .onFailure { AppModel.setMessage("AudiobookBay: ${it.message ?: "Could not resolve torrent."}") }
                        }
                    }) { Text("Download") }
                    DiscoverySource.TORZNAB -> Button(onClick = {
                        scope.launch {
                            val provider = torznab.provider()
                            if (provider == null) {
                                AppModel.setMessage("Torznab is not configured. Add the indexer in Settings.")
                                return@launch
                            }
                            runCatching { provider.resolveTorrent(item, File(context.cacheDir, "provider_downloads")) }
                                .onSuccess { source ->
                                    when (source) {
                                        is TorrentSource.Magnet -> { TorrentHints.save(TorrentHints.infoHash(source.uri), item); startTorrentDownload(context, TorrentDownloadService.ACTION_START_MAGNET, TorrentDownloadService.EXTRA_MAGNET, source.uri, "Torznab magnet added to Bookee downloads.") }
                                        is TorrentSource.TorrentFile -> { TorrentHints.save(null, item); startTorrentDownload(context, TorrentDownloadService.ACTION_START_FILE, TorrentDownloadService.EXTRA_FILE, source.file.absolutePath, "Torznab torrent added to Bookee downloads.") }
                                    }
                                }
                                .onFailure { AppModel.setMessage("Torznab: ${it.message ?: "Could not fetch the torrent."}") }
                        }
                    }) { Text("Download") }
                    DiscoverySource.Z_LIBRARY -> Button(onClick = {
                        AppModel.setMessage("Downloading from Z-Library…")
                        val target = File(context.cacheDir, "provider_downloads")
                        AppModel.launchBackground {
                            runCatching { zLibrary.download(item, target) }
                                .onSuccess { f -> withContext(Dispatchers.Main) { AppModel.importCompletedDownload(f, item.title) } }
                                .onFailure { e ->
                                    if (e is kotlinx.coroutines.CancellationException) throw e
                                    withContext(Dispatchers.Main) { AppModel.setMessage("Z-Library download failed: ${e.message ?: "Unknown error"}") }
                                }
                        }
                    }) { Text("Add to Drive") }
                    else -> {}
                }
            }
        }
    }
}
