package com.claybird.driveshelf

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoveryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("discovery_providers", android.content.Context.MODE_PRIVATE) }
    val zLibraryDomain = ZLibraryClient.savedDomain(prefs.getString("z_library_domain", null))
    val zLibrary = remember(zLibraryDomain) { ZLibraryClient(context.applicationContext, zLibraryDomain) }
    var zConnected by remember(zLibraryDomain) { mutableStateOf(zLibrary.isLoggedIn) }
    val torznab = remember { TorznabSettings(context.applicationContext) }
    var mediaType by remember { mutableStateOf(DiscoveryMediaType.ALL) }
    var field by remember { mutableStateOf(DiscoveryField.KEYWORD) }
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
            )
        )
    }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<DiscoveryResult>>(emptyList()) }
    var sortMode by remember { mutableStateOf("relevance") } // relevance, newest, oldest
    val shownResults = remember(results, sortMode) {
        fun yearOf(r: DiscoveryResult): Int? = r.publishedAt?.let { Regex("(?:1[5-9]|20)\\d{2}").find(it)?.value?.toIntOrNull() }
        when (sortMode) {
            "newest" -> results.sortedWith(compareByDescending<DiscoveryResult> { yearOf(it) != null }.thenByDescending { yearOf(it) ?: 0 })
            "oldest" -> results.sortedWith(compareByDescending<DiscoveryResult> { yearOf(it) != null }.thenBy { yearOf(it) ?: 0 })
            else -> results
        }
    }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }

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
            (mediaType == DiscoveryMediaType.ALL ||
                (mediaType == DiscoveryMediaType.EBOOK && it.source in setOf(DiscoverySource.Z_LIBRARY, DiscoverySource.OPEN_LIBRARY, DiscoverySource.GUTENBERG, DiscoverySource.TORZNAB)) ||
                (mediaType == DiscoveryMediaType.AUDIOBOOK && it.source in setOf(DiscoverySource.AUDIOBOOK_BAY, DiscoverySource.LIBRIVOX, DiscoverySource.INTERNET_ARCHIVE, DiscoverySource.TORZNAB)))
    }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty() || loading) return
        if (providers.isEmpty()) {
            error = "Turn on at least one catalog to search."
            return
        }
        loading = true
        error = null
        searched = true
        results = emptyList()
        keyboard?.hide()
        val selectedProviders = providers.toList()
        val selectedType = mediaType
        val selectedField = field
        scope.launch {
            val collected = mutableListOf<DiscoveryResult>()
            val failures = mutableListOf<String>()
            coroutineScope {
                selectedProviders.map { provider ->
                    async {
                        runCatching { provider.search(DiscoveryQuery(q, mediaType = selectedType, field = selectedField)) }
                            .onSuccess { found -> synchronized(collected) { collected.addAll(found) } }
                            .onFailure { failure -> synchronized(failures) { failures += "${provider.source.name.replace('_', ' ')}: ${failure.message ?: "search failed"}" } }
                    }
                }.awaitAll()
            }
            results = collected.distinctBy { it.id }
            if (failures.isNotEmpty()) {
                error = if (results.isEmpty()) failures.joinToString("\\n")
                else "${results.size} results found. Some catalogs did not respond: ${failures.joinToString("; ")}"
            }
            loading = false
        }
    }



    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Discover") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = ::runSearch,
                    enabled = query.isNotBlank() && !loading && providers.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    if (loading) {
                        CircularProgressIndicator(modifier = Modifier.height(18.dp), strokeWidth = 2.dp)
                        Text("  Searching catalogs…")
                    } else {
                        Icon(Icons.Filled.Search, contentDescription = null)
                        Text("  Search")
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Title, author, or keyword") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Find", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(DiscoveryMediaType.ALL, DiscoveryMediaType.EBOOK, DiscoveryMediaType.AUDIOBOOK).forEach { type ->
                            FilterChip(
                                selected = mediaType == type,
                                onClick = { mediaType = type; results = emptyList(); searched = false; error = null },
                                label = { Text(when (type) { DiscoveryMediaType.ALL -> "Everything"; DiscoveryMediaType.EBOOK -> "Ebooks"; DiscoveryMediaType.AUDIOBOOK -> "Audiobooks" }) },
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(DiscoveryField.KEYWORD, DiscoveryField.TITLE, DiscoveryField.AUTHOR).forEach { value ->
                            FilterChip(selected = field == value, onClick = { field = value }, label = { Text(value.name.lowercase().replaceFirstChar { it.uppercase() }) })
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Catalogs", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOfNotNull(
                            DiscoverySource.Z_LIBRARY to "Z-Library",
                            DiscoverySource.AUDIOBOOK_BAY to "AudiobookBay",
                            DiscoverySource.OPEN_LIBRARY to "Open Library",
                            DiscoverySource.GUTENBERG to "Gutenberg",
                            DiscoverySource.LIBRIVOX to "LibriVox",
                            DiscoverySource.INTERNET_ARCHIVE to "Archive",
                            if (torznab.isConfigured) DiscoverySource.TORZNAB to "Torznab" else null,
                        ).forEach { (source, label) ->
                            FilterChip(
                                selected = enabledProviders[source] != false,
                                onClick = {
                                    val next = enabledProviders[source] == false
                                    enabledProviders = enabledProviders + (source to next)
                                    prefs.edit().putBoolean(source.name.lowercase(), next).apply()
                                    results = emptyList()
                                    searched = false
                                    error = null
                                },
                                label = { Text(label) },
                            )
                        }
                    }

                }
            }
            if (loading) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator()
                        Text("Searching ${providers.size} catalogs…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            error?.let { message ->
                item { Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
            if (searched && !loading && results.isEmpty() && error == null) {
                item { Text("No results found. Try a different search or enable more catalogs.", style = MaterialTheme.typography.bodyMedium) }
            }
            if (results.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${results.size} results", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("relevance" to "Relevance", "newest" to "Newest year", "oldest" to "Oldest year").forEach { (k, l) ->
                                FilterChip(selected = sortMode == k, onClick = { sortMode = k }, label = { Text(l) })
                            }
                        }
                    }
                }
            }
            items(shownResults, key = { it.id }) { item ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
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
                                    bmp?.let {
                                        Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium)
                                item.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            }
                        }
                        Text(item.source.name.replace('_', ' '), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        Text("FORMAT  ·  ${item.format?.takeIf { it.isNotBlank() } ?: extractFileFormat(item.title) ?: "Not provided by source"}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Row {
                            item.publishedAt?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                            item.duration?.let { Text(" · $it", style = MaterialTheme.typography.labelSmall) }
                            item.language?.let { Text(" · $it", style = MaterialTheme.typography.labelSmall) }
                        }
                        item.description?.takeIf { it.isNotBlank() }?.let {
                            Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                        if (item.source == DiscoverySource.AUDIOBOOK_BAY) {
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching { AudiobookBayProvider(normalizeAbbHost(prefs.getString("abb_hostname", null))).magnetFor(item) }
                                        .onSuccess { magnet ->
                                            startTorrentDownload(
                                                context,
                                                TorrentDownloadService.ACTION_START_MAGNET,
                                                TorrentDownloadService.EXTRA_MAGNET,
                                                magnet,
                                                "AudiobookBay torrent added to Bookee downloads.",
                                            )
                                        }
                                        .onFailure { AppModel.setMessage("AudiobookBay: ${it.message ?: "Could not resolve torrent."}") }
                                }
                            }) { Text("Download with Bookee") }
                        }
                        if (item.source == DiscoverySource.TORZNAB) {
                            TextButton(onClick = {
                                scope.launch {
                                    val provider = torznab.provider()
                                    if (provider == null) {
                                        AppModel.setMessage("Torznab is not configured. Add the indexer in Settings.")
                                        return@launch
                                    }
                                    runCatching { provider.resolveTorrent(item, File(context.cacheDir, "provider_downloads")) }
                                        .onSuccess { source ->
                                            when (source) {
                                                is TorrentSource.Magnet -> startTorrentDownload(
                                                    context,
                                                    TorrentDownloadService.ACTION_START_MAGNET,
                                                    TorrentDownloadService.EXTRA_MAGNET,
                                                    source.uri,
                                                    "Torznab magnet added to Bookee downloads.",
                                                )
                                                is TorrentSource.TorrentFile -> startTorrentDownload(
                                                    context,
                                                    TorrentDownloadService.ACTION_START_FILE,
                                                    TorrentDownloadService.EXTRA_FILE,
                                                    source.file.absolutePath,
                                                    "Torznab torrent added to Bookee downloads.",
                                                )
                                            }
                                        }
                                        .onFailure { AppModel.setMessage("Torznab: ${it.message ?: "Could not fetch the torrent."}") }
                                }
                            }) { Text("Download with Bookee") }
                        }
                        if (item.source == DiscoverySource.Z_LIBRARY) {
                            TextButton(onClick = {
                                AppModel.setMessage("Downloading from Z-Library…")
                                val client = zLibrary
                                val target = File(context.cacheDir, "provider_downloads")
                                AppModel.launchBackground {
                                    runCatching { client.download(item, target) }
                                        .onSuccess { f -> withContext(Dispatchers.Main) { AppModel.importCompletedDownload(f, item.title) } }
                                        .onFailure { e ->
                                            if (e is kotlinx.coroutines.CancellationException) throw e
                                            withContext(Dispatchers.Main) { AppModel.setMessage("Z-Library download failed: ${e.message ?: "Unknown error"}") }
                                        }
                                }
                            }) { Text("Download and import to Drive") }
                        }
                        item.detailUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                            Text(
                                "View source",
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(4.dp)) }
        }
    }
}
