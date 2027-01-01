@file:OptIn(ExperimentalMaterial3Api::class)

package com.personal.invoicekeeper

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// ============================================================================
// State: survives tab switches and rotation
// ============================================================================

class RenamerViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    val config: ConfigManager = loadConfig(app)

    var folder by mutableStateOf<Uri?>(null)
        private set
    val rows = mutableStateListOf<FileRow>()
    var busy by mutableStateOf(false)
        private set
    var progress by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    var result by mutableStateOf<RunResult?>(null)
        private set
    var applied by mutableStateOf(false)
        private set
    /** One-shot message for the snackbar. */
    var message by mutableStateOf<String?>(null)

    init {
        // re-open the folder used last time, if Android still grants access
        prefs.getString("folder", null)?.let { Uri.parse(it) }?.let { uri ->
            val ok = app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }
            if (ok) { folder = uri; run(false) }
        }
    }

    fun chooseFolder(uri: Uri) {
        try {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (e: Exception) {
            message = "Couldn't get lasting access to that folder."
            return
        }
        prefs.edit().putString("folder", uri.toString()).apply()
        folder = uri
        run(false)
    }

    /** apply = false: preview only. */
    fun run(apply: Boolean) {
        val uri = folder ?: return
        if (busy) return
        busy = true
        rows.clear()
        result = null
        progress = null
        config.load()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val res = processFolder(
                    getApplication(), uri, apply, config,
                    { row -> main.post { rows.add(row) } },
                    { i, n -> main.post { progress = i to n } },
                )
                main.post {
                    result = res; applied = apply; busy = false; progress = null
                    if (apply) message = "Renamed ${res.renamed} file${if (res.renamed == 1) "" else "s"}"
                }
            } catch (e: Throwable) {
                main.post { busy = false; progress = null; message = "Error: ${e.message ?: e}" }
            }
        }
    }

    fun undoInfo(): UndoData? = UndoLog.load(getApplication())

    fun undo(data: UndoData) {
        if (busy) return
        busy = true
        viewModelScope.launch(Dispatchers.IO) {
            val msg = try {
                val (restored, failed) = UndoLog.undo(getApplication(), data)
                "Restored $restored" + if (failed > 0) ", $failed couldn't be restored (moved, missing or name in use)" else ""
            } catch (e: Throwable) {
                "Undo failed: ${e.message ?: e}"
            }
            main.post { busy = false; message = msg; run(false) }
        }
    }
}

// ============================================================================
// Screen
// ============================================================================

@Composable
fun InvoicesScreen(vm: RenamerViewModel = viewModel()) {
    val snackbar = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf(false) }
    var showCategories by remember { mutableStateOf(false) }
    var confirmUndo by remember { mutableStateOf<UndoData?>(null) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::chooseFolder) }

    LaunchedEffect(vm.message) {
        vm.message?.let { snackbar.showSnackbar(it); vm.message = null }
    }

    val res = vm.result
    val toRename = if (res != null && !vm.applied) res.renamed else 0

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Invoices", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Undo last rename") }, enabled = !vm.busy, onClick = {
                            menu = false
                            val data = vm.undoInfo()
                            if (data == null) vm.message = "Nothing to undo" else confirmUndo = data
                        })
                        DropdownMenuItem(text = { Text("Company categories") }, onClick = { menu = false; showCategories = true })
                        if (vm.folder != null) {
                            DropdownMenuItem(text = { Text("Change folder") }, enabled = !vm.busy, onClick = { menu = false; pickFolder.launch(null) })
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            if (vm.folder != null) {
                Surface(tonalElevation = 3.dp) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { vm.run(false) }, enabled = !vm.busy, modifier = Modifier.weight(1f).height(48.dp)) { Text("Preview") }
                        Button(onClick = { vm.run(true) }, enabled = !vm.busy && toRename > 0, modifier = Modifier.weight(1f).height(48.dp)) {
                            Text(if (toRename > 0) "Rename $toRename" else "Rename")
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        val folder = vm.folder
        if (folder == null) {
            NoFolder(Modifier.padding(padding)) { pickFolder.launch(null) }
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                FolderCard(folder, res, vm.applied) { pickFolder.launch(null) }
            }
            vm.progress?.let { (i, n) ->
                item {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                        Text("Reading $i of $n…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = if (n == 0) 0f else i / n.toFloat(), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            itemsIndexed(vm.rows) { _, row -> FileCard(row) }
        }
    }

    confirmUndo?.let { data ->
        AlertDialog(
            onDismissRequest = { confirmUndo = null },
            title = { Text("Undo last rename?") },
            text = { Text("Restore the original names of ${data.renames.size} file(s) renamed on ${data.time}.") },
            confirmButton = { TextButton(onClick = { confirmUndo = null; vm.undo(data) }) { Text("Undo") } },
            dismissButton = { TextButton(onClick = { confirmUndo = null }) { Text("Cancel") } },
        )
    }
    if (showCategories) CategoriesSheet(vm.config) { showCategories = false }
}

@Composable
private fun NoFolder(modifier: Modifier, onPick: () -> Unit) {
    Column(modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(AppIcons.Folder, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("Rename invoice PDFs", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Pick the folder with your invoice PDFs. Each file gets a name like\n20260105_1571_Klas_household.pdf",
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onPick) { Text("Choose folder") }
    }
}

@Composable
private fun FolderCard(folder: Uri, res: RunResult?, applied: Boolean, onChange: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val name = Uri.decode(DocumentsContract.getTreeDocumentId(folder)).substringAfter(':').ifEmpty { "Internal storage" }
    Card(
        shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = cs.primaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Folder, null, tint = cs.onPrimaryContainer)
                Spacer(Modifier.width(10.dp))
                Text(name, color = cs.onPrimaryContainer, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = onChange) { Text("Change") }
            }
            if (res != null) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Stat("${res.total}", "PDFs")
                    Stat("${res.renamed}", if (applied) "renamed" else "to rename")
                    Stat("${res.ok}", "already OK")
                    Stat("${res.skipped}", "skipped")
                }
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String) {
    val cs = MaterialTheme.colorScheme
    Column {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer)
        Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onPrimaryContainer.copy(alpha = 0.75f))
    }
}

@Composable
private fun FileCard(row: FileRow) {
    val cs = MaterialTheme.colorScheme
    val (label, bg, fg) = when (row.status) {
        "WILL RENAME" -> Triple("Will rename", cs.primaryContainer, cs.onPrimaryContainer)
        "RENAMED" -> Triple("Renamed", Color(0xFFDDF3E6), Color(0xFF14532D))
        "ALREADY OK" -> Triple("OK", cs.surfaceVariant, cs.onSurfaceVariant)
        else -> Triple("Skipped", cs.errorContainer, cs.onErrorContainer)
    }
    Card(
        shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cs.surface),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tag(label, bg, fg)
                Spacer(Modifier.width(8.dp))
                Text(row.original, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            if (row.newName.isNotEmpty() && row.newName != row.original) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.ArrowForward, null, tint = cs.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(row.newName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = cs.primary)
                }
            }
            if (row.note.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(row.note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
    }
}

// ============================================================================
// Company -> category list (shared with receipt categories)
// ============================================================================

@Composable
private fun CategoriesSheet(config: ConfigManager, onDismiss: () -> Unit) {
    var version by remember { mutableStateOf(0) }
    val entries = remember(version) {
        config.load()
        config.snapshot().entries.sortedWith(compareBy<Map.Entry<String, String>>({ it.value != DEFAULT_USAGE }, { it.key.lowercase() }))
    }
    var editing by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Company categories", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text("Used in invoice and receipt file names. Tap to change.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
        }
        if (entries.isEmpty()) {
            Text("No companies yet. They appear after the first preview.", Modifier.padding(20.dp))
        }
        LazyColumn(Modifier.navigationBarsPadding(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(entries, key = { it.key }) { e ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { editing = e.key }, modifier = Modifier.fillMaxWidth()) {
                        Text(e.key, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val cs = MaterialTheme.colorScheme
                        if (e.value == DEFAULT_USAGE) Tag(UNCATEGORIZED, cs.surfaceVariant, cs.onSurfaceVariant)
                        else Tag(e.value, cs.tertiaryContainer, cs.onTertiaryContainer)
                    }
                }
            }
        }
    }

    editing?.let { company ->
        var text by remember(company) { mutableStateOf(config.snapshot()[company]?.takeIf { it != DEFAULT_USAGE } ?: "") }
        val suggestions = remember { config.usages().filter { it != DEFAULT_USAGE } }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(company) },
            text = {
                Column {
                    OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Category") })
                    if (suggestions.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(suggestions) { s -> SuggestionChip(onClick = { text = s }, label = { Text(s) }) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    config.setUsage(company, text.ifBlank { DEFAULT_USAGE })
                    editing = null
                    version++
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}
