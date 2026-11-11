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
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoveryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mediaType by remember { mutableStateOf(DiscoveryMediaType.ALL) }
    var field by remember { mutableStateOf(DiscoveryField.KEYWORD) }
    val prefs = remember { context.getSharedPreferences("discovery_providers", android.content.Context.MODE_PRIVATE) }
    var enabledProviders by remember { mutableStateOf(mapOf(DiscoverySource.OPEN_LIBRARY to prefs.getBoolean("open_library", true), DiscoverySource.GUTENBERG to prefs.getBoolean("gutenberg", true), DiscoverySource.LIBRIVOX to prefs.getBoolean("librivox", true), DiscoverySource.INTERNET_ARCHIVE to prefs.getBoolean("internet_archive", true))) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<DiscoveryResult>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }

    val allProviders: List<DiscoveryProvider> = remember { listOf(OpenLibraryProvider(), GutendexProvider(), LibriVoxProvider(), InternetArchiveProvider()) }
    val providers = allProviders.filter { enabledProviders[it.source] != false && (mediaType == DiscoveryMediaType.ALL || (mediaType == DiscoveryMediaType.EBOOK && it.source in setOf(DiscoverySource.OPEN_LIBRARY, DiscoverySource.GUTENBERG)) || (mediaType == DiscoveryMediaType.AUDIOBOOK && it.source in setOf(DiscoverySource.LIBRIVOX, DiscoverySource.INTERNET_ARCHIVE))) }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty() || loading) return
        loading = true
        error = null
        searched = true
        scope.launch {
            try {
                results = providers.flatMap { source -> runCatching { source.search(DiscoveryQuery(q, mediaType = mediaType, field = field)) }.getOrDefault(emptyList()) }
            } catch (e: Exception) {
                results = emptyList()
                error = e.message ?: "Search failed."
            } finally {
                loading = false
            }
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
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(DiscoverySource.OPEN_LIBRARY to "Open Library", DiscoverySource.GUTENBERG to "Gutenberg", DiscoverySource.LIBRIVOX to "LibriVox", DiscoverySource.INTERNET_ARCHIVE to "Internet Archive").forEach { (source, label) ->
                    FilterChip(selected = enabledProviders[source] != false, onClick = { val next = enabledProviders[source] == false; enabledProviders = enabledProviders + (source to next); prefs.edit().putBoolean(source.name.lowercase(), next).apply(); results = emptyList(); searched = false }, label = { Text(label) })
                }
            }            Button(onClick = ::runSearch, enabled = query.isNotBlank() && !loading && providers.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Search, contentDescription = null)
                Text(" Search")
            }
            if (providers.isEmpty()) Text("Enable at least one search site above.", color = MaterialTheme.colorScheme.error)
            if (loading) CircularProgressIndicator()
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (searched && !loading && error == null && results.isEmpty()) {
                Text("No results found.", style = MaterialTheme.typography.bodyMedium)
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(results, key = { it.id }) { item ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(item.title, style = MaterialTheme.typography.titleMedium)
                            item.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            Row {
                                item.publishedAt?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                                item.duration?.let { Text(" · $it", style = MaterialTheme.typography.labelSmall) }
                                item.language?.let { Text(" · $it", style = MaterialTheme.typography.labelSmall) }
                            }
                            item.description?.takeIf { it.isNotBlank() }?.let {
                                Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            }
                            item.detailUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                                Text(
                                    "View source",
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                        }
                                    }.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.padding(bottom = 4.dp))
        }
    }
}
