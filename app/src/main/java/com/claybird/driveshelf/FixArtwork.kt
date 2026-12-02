@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.claybird.driveshelf

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lists every book that still has no artwork after the automatic lookup, so each can be fixed once by hand. */
@Composable
fun FixArtworkScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by AppModel.state.collectAsState()
    val missing = remember { mutableStateListOf<Book>() }
    var checking by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf<Book?>(null) }
    BackHandler(onBack = onBack)

    LaunchedEffect(Unit) {
        val books = s.books.filter { it.id !in s.hidden }
        withContext(Dispatchers.IO) {
            books.forEachIndexed { i, b ->
                progress = "Checking ${i + 1} of ${books.size}…"
                // fileFor finds the folder image, the saved choice, or the best catalog match; null means nothing was good enough.
                if (runCatching { Covers.fileFor(ctx, b) }.getOrNull() == null) withContext(Dispatchers.Main) { missing += b }
            }
        }
        checking = false
    }

    pick?.let { b ->
        CoverPicker(b) {
            pick = null
            scope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { Covers.fileFor(ctx, b) }.getOrNull() != null }
                if (ok) missing.removeAll { it.id == b.id }
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Fix missing artwork") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (checking) {
                Column(Modifier.padding(16.dp)) { CircularProgressIndicator(); Text(progress, Modifier.padding(top = 8.dp)) }
            } else if (missing.isEmpty()) {
                Text("Every book has artwork.", Modifier.padding(16.dp))
            } else {
                Text("${missing.size} book${if (missing.size == 1) "" else "s"} with no good match. Tap one to choose its artwork.", Modifier.padding(16.dp))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(missing, key = { it.id }) { b ->
                    ListItem(
                        modifier = Modifier.clickable { pick = b },
                        leadingContent = { Cover(b, b.title, 48.dp) },
                        headlineContent = { Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
    }
}
