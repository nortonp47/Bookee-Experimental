@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.claybird.driveshelf

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** A file found while scanning, with where it sits: its immediate parent and the top-level folder it belongs to. */
class TItem(val item: DriveItem, val parentId: String, val top: DriveItem?, val rel: String)

class TidyAction(
    val id: Int,
    val kind: Int,
    initialName: String,
    val files: List<TItem>,
    val existingId: String?,
    val folderId: String,
    val oldName: String,
) {
    var name by mutableStateOf(initialName)
    var enabled by mutableStateOf(true)

    companion object {
        const val RENAME = 0
        const val MOVE = 1
        const val TRASH_EMPTY = 2
    }
}

object DriveTidy {
    private val EXT = setOf("m4b", "mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "wma", "epub", "pdf", "mobi", "azw", "azw3", "fb2", "cbz", "cbr", "txt")

    private fun norm(s: String) = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun collect(id: String, rel: String, top: DriveItem?, depth: Int, out: MutableList<TItem>) {
        for (c in DriveApi.listChildren(id)) {
            if (c.isFolder) {
                if (depth < 3) collect(c.id, rel + c.name.replace('/', '_') + "/", top ?: c, depth + 1, out)
            } else if (c.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in EXT) {
                out += TItem(c, id, top, rel + c.name.replace('/', '_'))
            }
        }
    }

    /** Works out what would make [folderId] tidy: one folder per book, named after the book. Changes nothing. */
    suspend fun scan(folderId: String, folderName: String, progress: (String) -> Unit): List<TidyAction> {
        progress("Reading the folder…")
        val items = mutableListOf<TItem>()
        collect(folderId, "", null, 0, items)
        if (items.isEmpty()) return emptyList()
        val root = File("/drive")
        val byFile = LinkedHashMap<File, TItem>()
        items.forEach { byFile[File(root, it.rel)] = it }
        progress("Sorting ${items.size} files into books…")
        val plan = BookGrouper.plan(root, byFile.keys.toList(), folderName, emptyMap(), { byFile[it]?.item?.size ?: 0L }, renameSingle = false)
        val topFolders = DriveApi.listChildren(folderId).filter { it.isFolder }
        val countIn = items.groupingBy { it.top?.id }.eachCount()
        val actions = mutableListOf<TidyAction>()
        val moved = HashMap<String?, Int>()
        var nextId = 0
        plan.forEachIndexed { i, pb ->
            progress("Matching ${i + 1} of ${plan.size}: ${pb.title.take(40)}")
            val mine = pb.files.mapNotNull { byFile[it] }
            if (mine.isEmpty()) return@forEachIndexed
            val official = if (Store.onlineCovers) runCatching { Covers.identify(pb.title, pb.author) }.getOrNull() else null
            val newName = (official?.title ?: pb.title).replace('/', '-').trim().ifBlank { pb.title }
            val tops = mine.map { it.top?.id }.distinct()
            val twin = topFolders.firstOrNull { norm(it.name) == norm(newName) }
            if (tops.size == 1 && tops[0] != null && mine.size == countIn[tops[0]] && (twin == null || twin.id == tops[0])) {
                val s = mine[0].top!!
                if (norm(s.name) != norm(newName)) actions += TidyAction(nextId++, TidyAction.RENAME, newName, emptyList(), s.id, folderId, s.name)
            } else {
                val toMove = mine.filter { twin == null || it.top?.id != twin.id }
                if (toMove.isNotEmpty()) {
                    actions += TidyAction(nextId++, TidyAction.MOVE, newName, toMove, twin?.id, folderId, "")
                    toMove.forEach { moved[it.top?.id] = (moved[it.top?.id] ?: 0) + 1 }
                }
            }
        }
        // A folder whose files were all moved out is probably empty now: offer to trash it (only if it really is empty then).
        topFolders.filter { moved[it.id] != null && moved[it.id] == countIn[it.id] }.forEach {
            actions += TidyAction(nextId++, TidyAction.TRASH_EMPTY, it.name, emptyList(), it.id, folderId, it.name)
        }
        return actions
    }

    /** Applies the checked actions. Returns a one-line summary per problem. */
    fun apply(actions: List<TidyAction>, progress: (String) -> Unit): Pair<Int, List<String>> {
        var done = 0
        val problems = mutableListOf<String>()
        val chosen = actions.filter { it.enabled }
        chosen.forEachIndexed { i, a ->
            progress("Applying ${i + 1} of ${chosen.size}…")
            runCatching {
                when (a.kind) {
                    TidyAction.RENAME -> DriveApi.rename(a.existingId!!, a.name.trim())
                    TidyAction.MOVE -> {
                        val name = a.name.trim().replace('/', '-')
                        val target = a.existingId
                            ?: DriveApi.listChildren(a.folderId).firstOrNull { it.isFolder && norm(it.name) == norm(name) }?.id
                            ?: DriveApi.createFolder(a.folderId, name).id
                        a.files.forEach { f -> if (f.parentId != target) DriveApi.move(f.item.id, target, f.parentId) }
                    }
                    TidyAction.TRASH_EMPTY -> if (DriveApi.listChildren(a.existingId!!).isEmpty()) DriveApi.trash(a.existingId)
                }
            }.onSuccess { done++ }.onFailure { problems += "${a.name}: ${it.message ?: "failed"}" }
        }
        return done to problems
    }
}

@Composable
fun TidyScreen(onBack: () -> Unit) {
    var folder by remember { mutableStateOf<Pair<String, String>?>(null) }
    val chosen = folder
    if (chosen == null) {
        PickerScreen(onDone = onBack, onChoose = { id, name -> folder = id to name })
        return
    }
    val scope = rememberCoroutineScope()
    val actions = remember { mutableStateListOf<TidyAction>() }
    var status by remember { mutableStateOf("Starting…") }
    var phase by remember { mutableStateOf(0) } // 0 scanning, 1 review, 2 applying, 3 done
    var error by remember { mutableStateOf<String?>(null) }
    var summary by remember { mutableStateOf("") }
    BackHandler { if (phase != 2) onBack() }

    LaunchedEffect(chosen.first) {
        withContext(Dispatchers.IO) {
            runCatching { DriveTidy.scan(chosen.first, chosen.second) { status = it } }
                .onSuccess { found -> withContext(Dispatchers.Main) { actions.clear(); actions.addAll(found); phase = 1 } }
                .onFailure { e -> withContext(Dispatchers.Main) { error = e.message ?: "Could not read the folder."; phase = 1 } }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Tidy “${chosen.second}”", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { if (phase != 2) onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        bottomBar = {
            if (phase == 1 && actions.isNotEmpty()) {
                val n = actions.count { it.enabled }
                Surface(tonalElevation = 3.dp) {
                    Button(
                        enabled = n > 0,
                        onClick = {
                            phase = 2
                            AppModel.withWriteAccess {
                                scope.launch(Dispatchers.IO) {
                                    val (done, problems) = DriveTidy.apply(actions.toList()) { status = it }
                                    withContext(Dispatchers.Main) {
                                        summary = "$done change${if (done == 1) "" else "s"} made." + if (problems.isEmpty()) "" else "\n\nCould not do:\n" + problems.joinToString("\n")
                                        phase = 3
                                        AppModel.refreshLibrary()
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    ) { Text("Apply $n change${if (n == 1) "" else "s"}") }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().padding(horizontal = 16.dp)) {
            when {
                phase == 0 || phase == 2 -> Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.padding(4.dp))
                    Text(status)
                }
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 24.dp))
                phase == 3 -> {
                    Text(summary, Modifier.padding(top = 24.dp))
                    OutlinedButton(onClick = onBack, modifier = Modifier.padding(top = 16.dp)) { Text("Done") }
                }
                actions.isEmpty() -> Text("Nothing to change. Every book in this folder already has its own folder with a clean name.", Modifier.padding(top = 24.dp))
                else -> {
                    Text("Nothing changes until you tap Apply. Files are moved or renamed in Drive, never deleted.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(actions, key = { it.id }) { a -> TidyCard(a) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TidyCard(a: TidyAction) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(a.enabled, { a.enabled = it })
                Text(
                    when (a.kind) {
                        TidyAction.RENAME -> "Rename folder"
                        TidyAction.MOVE -> "Move ${a.files.size} file${if (a.files.size == 1) "" else "s"} into a book folder"
                        else -> "Trash the leftover folder if it is empty"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            when (a.kind) {
                TidyAction.RENAME -> {
                    Text("Now: ${a.oldName}", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(a.name, { a.name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("New name") }, enabled = a.enabled)
                }
                TidyAction.MOVE -> {
                    OutlinedTextField(a.name, { a.name = it }, Modifier.fillMaxWidth(), singleLine = true, enabled = a.enabled,
                        label = { Text(if (a.existingId != null) "Existing folder" else "Folder (will be created)") })
                    a.files.take(3).forEach { Text(it.item.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (a.files.size > 3) Text("and ${a.files.size - 3} more", style = MaterialTheme.typography.bodySmall)
                }
                else -> Text(a.oldName, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
