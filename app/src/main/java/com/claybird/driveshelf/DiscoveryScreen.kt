package com.claybird.driveshelf

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoveryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("discovery_providers", android.content.Context.MODE_PRIVATE) }
    val zLibraryDomain = prefs.getString("z_library_domain", ZLibraryClient.DEFAULT_DOMAIN) ?: ZLibraryClient.DEFAULT_DOMAIN
    val zLibrary = remember(zLibraryDomain) { ZLibraryClient(context.applicationContext, zLibraryDomain) }
    var zConnected by remember(zLibraryDomain) { mutableStateOf(zLibrary.isLoggedIn) }
    var showZLogin by remember { mutableStateOf(false) }
    var zEmail by remember { mutableStateOf("") }
    var zPassword by remember { mutableStateOf("") }
    var zStatus by remember { mutableStateOf<String?>(null) }
    var abbHost by remember { mutableStateOf((context.getSharedPreferences("discovery_providers", android.content.Context.MODE_PRIVATE).getString("abb_hostname", "https://audiobookbay.lu") ?: "https://audiobookbay.lu")) }
    var zBusy by remember { mutableStateOf(false) }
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
            )
        )
    }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<DiscoveryResult>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }

    val allProviders: List<DiscoveryProvider> = remember(zConnected, abbHost) {
        buildList {
            if (zConnected) add(zLibrary.asDiscoveryProvider())
            add(AudiobookBayProvider(abbHost))
            add(OpenLibraryProvider())
            add(GutendexProvider())
            add(LibriVoxProvider())
            add(InternetArchiveProvider())
        }
    }
    val providers = allProviders.filter {
        enabledProviders[it.source] != false &&
            (mediaType == DiscoveryMediaType.ALL ||
                (mediaType == DiscoveryMediaType.EBOOK && it.source in setOf(DiscoverySource.Z_LIBRARY, DiscoverySource.OPEN_LIBRARY, DiscoverySource.GUTENBERG)) ||
                (mediaType == DiscoveryMediaType.AUDIOBOOK && it.source in setOf(DiscoverySource.AUDIOBOOK_BAY, DiscoverySource.LIBRIVOX, DiscoverySource.INTERNET_ARCHIVE)))
    }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty() || loading) return
        loading = true
        error = null
        searched = true
        scope.launch {
            val collected = mutableListOf<DiscoveryResult>()
            val failures = mutableListOf<String>()
            providers.forEach { provider ->
                runCatching { provider.search(DiscoveryQuery(q, mediaType = mediaType, field = field)) }
                    .onSuccess { collected += it }
                    .onFailure { failures += "${provider.source.name}: ${it.message ?: "search failed"}" }
            }
            results = collected
            if (collected.isEmpty() && failures.isNotEmpty()) error = failures.joinToString("\n")
            loading = false
        }
    }

    if (showZLogin) {
        AlertDialog(
            onDismissRequest = { if (!zBusy) showZLogin = false },
            title = { Text("Connect Z-Library") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Sign in with your Z-Library account. Your session tokens are stored encrypted on this device.")
                    OutlinedTextField(value = zEmail, onValueChange = { zEmail = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = zPassword, onValueChange = { zPassword = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    zStatus?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (zBusy) CircularProgressIndicator()
                }
            },
            confirmButton = {
                TextButton(enabled = !zBusy && zEmail.isNotBlank() && zPassword.isNotBlank(), onClick = {
                    zBusy = true
                    zStatus = null
                    scope.launch {
                        runCatching { zLibrary.login(zEmail.trim(), zPassword) }
                            .onSuccess {
                                zConnected = true
                                showZLogin = false
                                zPassword = ""
                                zStatus = "Connected"
                            }
                            .onFailure { zStatus = it.message ?: "Could not sign in." }
                        zBusy = false
                    }
                }) { Text("Sign in") }
            },
            dismissButton = { TextButton(onClick = { showZLogin = false }, enabled = !zBusy) { Text("Cancel") } },
        )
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
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Z-Library", style = MaterialTheme.typography.titleMedium)
                    Text(if (zConnected) "Account connected" else "Connect your account to search", style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { showZLogin = true }) { Text(if (zConnected) "Account" else "Sign in") }
            }
            Text("Show results", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(DiscoveryMediaType.ALL, DiscoveryMediaType.EBOOK, DiscoveryMediaType.AUDIOBOOK).forEach { type ->
                    FilterChip(selected = mediaType == type, onClick = { mediaType = type; results = emptyList(); searched = false }, label = { Text(when(type) { DiscoveryMediaType.ALL -> "All"; DiscoveryMediaType.EBOOK -> "Ebooks"; DiscoveryMediaType.AUDIOBOOK -> "Audiobooks" }) })
                }
            }
            Text("Search by", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(DiscoveryField.KEYWORD, DiscoveryField.TITLE, DiscoveryField.AUTHOR).forEach { value ->
                    FilterChip(selected = field == value, onClick = { field = value }, label = { Text(value.name.lowercase().replaceFirstChar { it.uppercase() }) })
                }
            }
            OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search titles, authors, or keywords") })
            Text("Search sites (tap to include or exclude)", style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(value = abbHost, onValueChange = { abbHost = it; prefs.edit().putString("abb_hostname", it).apply() }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("AudiobookBay host") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    DiscoverySource.Z_LIBRARY to "Z-Library",
                    DiscoverySource.AUDIOBOOK_BAY to "AudiobookBay",
                    DiscoverySource.OPEN_LIBRARY to "Open Library",
                    DiscoverySource.GUTENBERG to "Gutenberg",
                    DiscoverySource.LIBRIVOX to "LibriVox",
                    DiscoverySource.INTERNET_ARCHIVE to "Internet Archive",
                ).forEach { (source, label) ->
                    FilterChip(
                        selected = enabledProviders[source] != false,
                        onClick = {
                            val next = enabledProviders[source] == false
                            enabledProviders = enabledProviders + (source to next)
                            prefs.edit().putBoolean(source.name.lowercase(), next).apply()
                            results = emptyList()
                            searched = false
                        },
                        label = { Text(label) },
                    )
                }
            }
            Button(onClick = ::runSearch, enabled = query.isNotBlank() && !loading && providers.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Search, contentDescription = null)
                Text(" Search")
            }
            if (providers.isEmpty()) Text("Enable at least one connected search site above.", color = MaterialTheme.colorScheme.error)
            if (loading) CircularProgressIndicator()
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (searched && !loading && error == null && results.isEmpty()) Text("No results found.", style = MaterialTheme.typography.bodyMedium)
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(results, key = { it.id }) { item ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(item.title, style = MaterialTheme.typography.titleMedium)
                            item.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            Text(item.source.name.replace('_', ' '), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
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
                                        runCatching { AudiobookBayProvider(abbHost).magnetFor(item) }
                                            .onSuccess { magnet ->
                                                val service = Intent(context, TorrentDownloadService::class.java).setAction(TorrentDownloadService.ACTION_START_MAGNET).putExtra(TorrentDownloadService.EXTRA_MAGNET, magnet)
                                                context.startForegroundService(service)
                                                AppModel.setMessage("AudiobookBay torrent added to Bookee downloads.")
                                            }
                                            .onFailure { AppModel.setMessage("AudiobookBay: ${it.message ?: "Could not resolve torrent."}") }
                                    }
                                }) { Text("Download with Bookee") }
                            }
                            if (item.source == DiscoverySource.Z_LIBRARY) {
                                TextButton(onClick = {
                                    scope.launch {
                                        val target = File(context.cacheDir, "provider_downloads")
                                        runCatching { zLibrary.download(item, target) }
                                            .onSuccess { AppModel.importCompletedDownload(it, item.title) }
                                            .onFailure { AppModel.setMessage("Z-Library download failed: ${it.message ?: "Unknown error"}") }
                                    }
                                }) { Text("Download and import to Drive") }
                            }
                            item.detailUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                                Text("View source", color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                    }.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.padding(bottom = 4.dp))
        }
    }
}
