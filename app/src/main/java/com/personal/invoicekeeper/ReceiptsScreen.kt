@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.personal.invoicekeeper

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

// ============================================================================
// Screen
// ============================================================================

@Composable
fun ReceiptsScreen(receipts: List<Receipt>, rules: Map<String, StoreRule>) {
    val ctx = LocalContext.current
    val config = remember { loadConfig(ctx.applicationContext) }
    var configVersion by remember { mutableIntStateOf(0) }                   // bump after category edits
    val configMap = remember(configVersion) { config.load(); config.snapshot() }

    var onlyProblems by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var showExport by rememberSaveable { mutableStateOf(false) }

    // refresh "retry in ~N min" labels
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = System.currentTimeMillis() } }

    val problems = receipts.count { it.status == Status.FAILED }
    val shown = if (onlyProblems) receipts.filter { it.status != Status.FETCHED } else receipts
    val rows = remember(shown) { buildRows(shown) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Receipts", fontWeight = FontWeight.SemiBold) },
                actions = {
                    TextButton(onClick = { showExport = true }, enabled = receipts.isNotEmpty()) {
                        Icon(AppIcons.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        if (receipts.isEmpty()) {
            EmptyState(Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (problems > 0 || onlyProblems) {
                item(key = "banner") {
                    AttentionBanner(problems, onlyProblems) { onlyProblems = !onlyProblems }
                }
            }
            for (row in rows) {
                when (row) {
                    is ListRow.Year -> item(key = "y${row.key}") {
                        Text(
                            row.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp),
                        )
                    }
                    is ListRow.Month -> stickyHeader(key = "m${row.key}") { MonthHeader(row) }
                    is ListRow.Day -> item(key = "d${row.key}") { DayHeader(row) }
                    is ListRow.Item -> item(key = row.r.receiptId) {
                        ReceiptRow(row.r, rules[row.r.ico ?: ""], configMap, now) { openId = row.r.receiptId }
                    }
                }
            }
        }
    }

    // the sheet follows the live row, so it updates when a lookup finishes
    val open = openId?.let { id -> receipts.firstOrNull { it.receiptId == id } }
    LaunchedEffect(openId, open == null) { if (open == null) openId = null } // deleted meanwhile
    if (open != null) {
        ReceiptSheet(
            r = open, rule = open.ico?.let { rules[it] }, config = config, configMap = configMap, receipts = receipts, rules = rules,
            onConfigChanged = { configVersion++ }, onDismiss = { openId = null },
        )
    }
    if (showExport) {
        ExportSheet(receipts, rules, configMap, onDismiss = { showExport = false })
    }
}

@Composable
private fun EmptyState(modifier: Modifier) {
    Column(modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(AppIcons.Receipt, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("No receipts yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text("Scan a receipt's QR code on the Scan tab.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AttentionBanner(problems: Int, filtered: Boolean, onToggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = if (filtered) cs.secondaryContainer else cs.errorContainer),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clickable(onClick = onToggle),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, null, tint = if (filtered) cs.onSecondaryContainer else cs.onErrorContainer)
            Spacer(Modifier.width(12.dp))
            Text(
                if (filtered) "Showing receipts without data" else "$problems receipt${if (problems == 1) "" else "s"} need attention",
                fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f),
                color = if (filtered) cs.onSecondaryContainer else cs.onErrorContainer,
            )
            Text(if (filtered) "Show all" else "Review", fontWeight = FontWeight.SemiBold, color = cs.primary)
        }
    }
}

// ============================================================================
// Grouping: year -> month (sticky) -> day, newest first
// ============================================================================

private sealed class ListRow {
    class Year(val key: Int, val title: String) : ListRow()
    class Month(val key: Int, val title: String, val total: Long, val count: Int) : ListRow()
    class Day(val key: Long, val title: String, val total: Long) : ListRow()
    class Item(val r: Receipt) : ListRow()
}

private fun buildRows(receipts: List<Receipt>): List<ListRow> {
    val cal = Calendar.getInstance(SK_ZONE)
    fun year(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) }
    fun month(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) * 100 + cal.get(Calendar.MONTH) }
    val monthFmt = SimpleDateFormat("LLLL", Locale.getDefault()).apply { timeZone = SK_ZONE }
    val dayFmt = SimpleDateFormat("EEE d.M.", Locale.getDefault()).apply { timeZone = SK_ZONE }

    val sorted = receipts.sortedByDescending { it.sortTime }
    val monthTotal = HashMap<Int, Long>(); val monthCount = HashMap<Int, Int>(); val dayTotal = HashMap<Long, Long>()
    for (r in sorted) {
        monthCount[month(r.sortTime)] = (monthCount[month(r.sortTime)] ?: 0) + 1
        val c = r.totalCents ?: continue
        monthTotal[month(r.sortTime)] = (monthTotal[month(r.sortTime)] ?: 0L) + c
        dayTotal[dayStart(r.sortTime)] = (dayTotal[dayStart(r.sortTime)] ?: 0L) + c
    }
    val out = ArrayList<ListRow>()
    var ly = -1; var lm = -1; var ld = -1L
    for (r in sorted) {
        val y = year(r.sortTime); val m = month(r.sortTime); val d = dayStart(r.sortTime)
        if (y != ly) { out += ListRow.Year(y, y.toString()); ly = y }
        if (m != lm) {
            val name = monthFmt.format(r.sortTime).replaceFirstChar { it.titlecase(Locale.getDefault()) }
            out += ListRow.Month(m, name, monthTotal[m] ?: 0, monthCount[m] ?: 0); lm = m
        }
        if (d != ld) { out += ListRow.Day(d, dayFmt.format(r.sortTime), dayTotal[d] ?: 0); ld = d }
        out += ListRow.Item(r)
    }
    return out
}

@Composable
private fun MonthHeader(m: ListRow.Month) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.Bottom) {
            Text(m.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text(formatCents(m.total), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("${m.count} receipt${if (m.count == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DayHeader(d: ListRow.Day) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)) {
        Text(d.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        if (d.total > 0) Text(formatCents(d.total), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val timeFmt get() = SimpleDateFormat("HH:mm", Locale.getDefault()).apply { timeZone = SK_ZONE }

@Composable
private fun ReceiptRow(r: Receipt, rule: StoreRule?, config: Map<String, String>, now: Long, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surface),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val name = displayName(r, rule)
            if (r.status == Status.FETCHED) Avatar(name) else StatusDot(r.status)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (r.status == Status.FETCHED) name else shortId(r.receiptId),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(timeFmt.format(r.sortTime), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    StateTag(r, rule, config, now)
                }
            }
            if (r.totalCents != null) {
                Spacer(Modifier.width(8.dp))
                Text(formatCents(r.totalCents), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun StatusDot(status: String) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = if (status == Status.FAILED) cs.errorContainer to cs.onErrorContainer else cs.primaryContainer to cs.onPrimaryContainer
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(50), modifier = Modifier.size(44.dp)) {
        Box(contentAlignment = Alignment.Center) {
            if (status == Status.FAILED) Icon(Icons.Filled.Warning, null, Modifier.size(20.dp))
            else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = fg)
        }
    }
}

@Composable
private fun StateTag(r: Receipt, rule: StoreRule?, config: Map<String, String>, now: Long) {
    val cs = MaterialTheme.colorScheme
    when (r.status) {
        Status.FETCHED -> {
            val cat = effectiveCategory(r, rule, config)
            if (cat == null) Tag(UNCATEGORIZED, cs.surfaceVariant, cs.onSurfaceVariant)
            else Tag(cat, cs.tertiaryContainer, cs.onTertiaryContainer)
        }
        Status.PENDING -> Tag(pendingLabel(r, now), cs.primaryContainer, cs.onPrimaryContainer)
        else -> Tag(failLabel(r), cs.error, cs.onError)
    }
}

private fun shortId(id: String) = if (id.length > 14) id.take(8) + "…" + id.takeLast(4) else id

// ============================================================================
// Detail sheet: everything for one receipt in one place
// ============================================================================

@Composable
private fun ReceiptSheet(
    r: Receipt, rule: StoreRule?, config: ConfigManager, configMap: Map<String, String>,
    receipts: List<Receipt>, rules: Map<String, StoreRule>,
    onConfigChanged: () -> Unit, onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var confirmDelete by remember { mutableStateOf(false) }
    var newCategory by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp),
        ) {
            // header
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (r.status == Status.FETCHED) Avatar(displayName(r, rule), 52.dp) else StatusDot(r.status)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (r.status == Status.FETCHED) displayName(r, rule) else "Receipt without data",
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    )
                    val fmt = SimpleDateFormat("EEEE d. M. yyyy · HH:mm", Locale.getDefault()).apply { timeZone = SK_ZONE }
                    Text(
                        (if (r.issuedAt == null) "Scanned " else "") + fmt.format(r.sortTime),
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                    )
                }
                if (r.totalCents != null) Text(formatCents(r.totalCents), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(20.dp))

            when (r.status) {
                Status.FETCHED -> {
                    SectionTitle("Category")
                    CategoryPicker(
                        r, rule, configMap, categoriesOf(config, rules, receipts),
                        onPick = { cat, always ->
                            scope.launch {
                                withContext(Dispatchers.IO) { Receipts.setCategory(ctx, r, cat, always, config) }
                                onConfigChanged()
                            }
                        },
                        onNew = { newCategory = true },
                    )
                    if (r.ico != null) {
                        Spacer(Modifier.height(20.dp))
                        SectionTitle("Store name")
                        ShortNameField(r, rule) { name -> scope.launch(Dispatchers.IO) { Receipts.setShortName(ctx, r.ico, name) } }
                    }
                    Spacer(Modifier.height(20.dp))
                    SectionTitle("Receipt")
                    ReceiptPreview(r)
                }
                Status.PENDING -> {
                    InfoBox(pendingLabel(r), "The lookup runs in the background. You'll get a notification with the result.", cs.primaryContainer, cs.onPrimaryContainer)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { scope.launch(Dispatchers.IO) { Receipts.retry(ctx, r.receiptId) } }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Try now")
                    }
                }
                else -> if (r.failReason == FailReason.INVALID) {
                    InfoBox(
                        "Not a valid receipt ID",
                        "A receipt ID is O- followed by 32 characters. This one isn't, so it can't be looked up. Delete it and scan the QR code again.",
                        cs.errorContainer, cs.onErrorContainer,
                    )
                } else {
                    val why = if (r.failReason == FailReason.NOT_FOUND)
                        "The tax office has no receipt with this ID. It may be too new, or the QR code was read wrong. Retry later or scan it again."
                    else "The server didn't answer after ${r.tries} tries. Check the connection and retry."
                    InfoBox(failLabel(r), why, cs.errorContainer, cs.onErrorContainer)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { scope.launch(Dispatchers.IO) { Receipts.retry(ctx, r.receiptId) } }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Retry")
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            SectionTitle("Receipt ID")
            SelectionContainer { Text(r.receiptId, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
            Spacer(Modifier.height(20.dp))
            OutlinedButton(
                onClick = { confirmDelete = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                modifier = Modifier.fillMaxWidth(),
            ) { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Delete receipt") }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this receipt?") },
            text = { Text("It is removed from this phone. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch(Dispatchers.IO) { Receipts.delete(ctx, r.receiptId) }
                    onDismiss()
                }) { Text("Delete", color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    if (newCategory) {
        var text by remember { mutableStateOf("") }
        var always by remember { mutableStateOf(r.ico != null) }
        AlertDialog(
            onDismissRequest = { newCategory = false },
            title = { Text("New category") },
            text = {
                Column {
                    OutlinedTextField(text, { text = it }, singleLine = true, placeholder = { Text("e.g. household") })
                    if (r.ico != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Always for ${displayName(r, rule)}", Modifier.weight(1f))
                            Switch(always, { always = it })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    newCategory = false
                    scope.launch {
                        withContext(Dispatchers.IO) { Receipts.setCategory(ctx, r, text.trim(), always, config) }
                        onConfigChanged()
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { newCategory = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 8.dp))
}

@Composable
private fun InfoBox(title: String, body: String, bg: Color, fg: Color) {
    Column(Modifier.fillMaxWidth().background(bg, RoundedCornerShape(14.dp)).padding(16.dp)) {
        Text(title, color = fg, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(body, color = fg, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun categoriesOf(config: ConfigManager, rules: Map<String, StoreRule>, receipts: List<Receipt>): List<String> =
    (config.usages() + rules.values.mapNotNull { it.category } + receipts.mapNotNull { it.category })
        .filter { it != DEFAULT_USAGE }.distinct().sortedBy { it.lowercase() }

/** Chips: tap applies at once. The switch decides whether it becomes the store's rule. */
@Composable
private fun CategoryPicker(
    r: Receipt, rule: StoreRule?, configMap: Map<String, String>, all: List<String>,
    onPick: (String?, Boolean) -> Unit, onNew: () -> Unit,
) {
    val current = effectiveCategory(r, rule, configMap)
    var always by remember(r.receiptId) { mutableStateOf(r.ico != null && r.category == null) }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FilterChip(selected = current == null, onClick = { onPick(null, always) }, label = { Text(UNCATEGORIZED) })
        }
        items(all) { cat ->
            FilterChip(selected = current == cat, onClick = { onPick(cat, always) }, label = { Text(cat) })
        }
        item {
            FilterChip(selected = false, onClick = onNew, label = { Text("New") }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)) })
        }
    }
    if (r.ico != null) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Always for this store", style = MaterialTheme.typography.bodyLarge)
                Text("Future receipts from ${displayName(r, rule)} get it too", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(always, { always = it })
        }
    }
}

@Composable
private fun ShortNameField(r: Receipt, rule: StoreRule?, onSave: (String) -> Unit) {
    var text by remember(r.receiptId, rule?.shortName) { mutableStateOf(rule?.shortName ?: "") }
    val dirty = text.trim() != (rule?.shortName ?: "")
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it }, singleLine = true, modifier = Modifier.weight(1f),
            placeholder = { Text(r.storeName ?: "Short name", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingText = { Text("Shown in the list and used in file names") },
        )
        if (dirty) {
            Spacer(Modifier.width(8.dp))
            Button(onClick = { onSave(text) }) { Text("Save") }
        }
    }
}

/** The digitized receipt, collapsed by default to keep the sheet short. */
@Composable
private fun ReceiptPreview(r: Receipt) {
    var expanded by rememberSaveable(r.receiptId) { mutableStateOf(false) }
    val bmp by produceState<Bitmap?>(null, r.rawJson, r.qrText, expanded) {
        val json = r.rawJson
        value = if (!expanded || json == null) null else withContext(Dispatchers.Default) {
            runCatching { ReceiptRenderer.renderBitmap(json, r.qrText) }.getOrNull()
        }
    }
    OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Text(if (expanded) "Hide receipt" else "Show receipt")
        Spacer(Modifier.width(6.dp))
        Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, Modifier.size(18.dp))
    }
    if (expanded) {
        Spacer(Modifier.height(12.dp))
        Surface(shape = RoundedCornerShape(8.dp), shadowElevation = 2.dp, color = Color.White, modifier = Modifier.fillMaxWidth()) {
            val b = bmp
            if (b == null) Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else Image(b.asImageBitmap(), contentDescription = "Receipt", contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth())
        }
    }
}

// ============================================================================
// Export sheet
// ============================================================================

private enum class Preset(val label: String) { LAST_MONTH("Last month"), THIS_MONTH("This month"), PREV_MONTH("Previous month"), CUSTOM("Custom") }

/** [from, toExclusive) in ms, Slovak days. */
private fun presetRange(p: Preset): Pair<Long, Long> {
    val today = dayStart(System.currentTimeMillis())
    val c = Calendar.getInstance(SK_ZONE)
    fun plusDays(ms: Long, d: Int) = Calendar.getInstance(SK_ZONE).apply { timeInMillis = ms; add(Calendar.DAY_OF_MONTH, d) }.timeInMillis
    return when (p) {
        Preset.THIS_MONTH -> {
            c.timeInMillis = today; c.set(Calendar.DAY_OF_MONTH, 1)
            c.timeInMillis to plusDays(today, 1)
        }
        Preset.PREV_MONTH -> {
            c.timeInMillis = today; c.set(Calendar.DAY_OF_MONTH, 1)
            val end = c.timeInMillis
            c.add(Calendar.MONTH, -1)
            c.timeInMillis to end
        }
        else -> { // last month: same day last month + 1 .. today inclusive
            c.timeInMillis = today; c.add(Calendar.MONTH, -1); c.add(Calendar.DAY_OF_MONTH, 1)
            c.timeInMillis to plusDays(today, 1)
        }
    }
}

private sealed class ExportState {
    object Setup : ExportState()
    object Working : ExportState()
    class Done(val uri: Uri, val result: ExportResult, val where: String) : ExportState()
    class Failed(val message: String) : ExportState()
}

@Composable
private fun ExportSheet(receipts: List<Receipt>, rules: Map<String, StoreRule>, config: Map<String, String>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var preset by remember { mutableStateOf(Preset.LAST_MONTH) }
    var range by remember { mutableStateOf(presetRange(Preset.LAST_MONTH)) }
    var picking by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf<ExportState>(ExportState.Setup) }

    val fmt = remember { SimpleDateFormat("d. M. yyyy", Locale.getDefault()).apply { timeZone = SK_ZONE } }
    val fileFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = SK_ZONE } }
    val inRange = Exporter.inRange(receipts, range.first, range.second)
    val ready = inRange.count { it.status == Status.FETCHED }
    val pending = inRange.filter { it.status == Status.PENDING }
    val skipped = inRange.size - ready

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        state = ExportState.Working
        val set = inRange
        scope.launch {
            state = try {
                val res = withContext(Dispatchers.IO) {
                    Exporter.writeZip(ctx.applicationContext, uri, set, rules, config, fileFmt.format(range.first), fileFmt.format(range.second - 1))
                }
                val where = locationOf(ctx, uri)
                Notifier.notify(
                    ctx.applicationContext, "export", "Export ready",
                    "${res.exported} receipt(s) saved to $where", openIntent(uri),
                )
                ExportState.Done(uri, res, where)
            } catch (e: Exception) {
                ExportState.Failed(e.message ?: e.toString())
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("Export receipts", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text("One A4 PDF per receipt and an index, zipped.", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))

            when (val s = state) {
                ExportState.Setup -> {
                    val calendarIcon: @Composable () -> Unit = { Icon(Icons.Filled.DateRange, null, Modifier.size(18.dp)) }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(Preset.values().toList()) { p ->
                            FilterChip(
                                selected = preset == p,
                                onClick = {
                                    if (p == Preset.CUSTOM) picking = true else { preset = p; range = presetRange(p) }
                                },
                                label = { Text(p.label) },
                                leadingIcon = if (p == Preset.CUSTOM) calendarIcon else null,
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = cs.surfaceVariant), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("${fmt.format(range.first)} – ${fmt.format(range.second - 1)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                when {
                                    inRange.isEmpty() -> "No receipts in this range"
                                    skipped == 0 -> "$ready receipt${if (ready == 1) "" else "s"}"
                                    else -> "$ready to export · $skipped without data (listed in index.txt)"
                                },
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                    if (pending.isNotEmpty()) {
                        TextButton(onClick = { scope.launch(Dispatchers.IO) { for (p in pending) Receipts.retry(ctx.applicationContext, p.receiptId) } }) {
                            Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                            Text("Look up ${pending.size} pending now")
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { save.launch("receipts_${fileFmt.format(range.first)}_${fileFmt.format(range.second - 1)}.zip") },
                        enabled = ready > 0, modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        Icon(AppIcons.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                        Text("Export $ready receipt${if (ready == 1) "" else "s"}")
                    }
                }
                ExportState.Working -> {
                    Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(12.dp)); Text("Creating PDFs…")
                    }
                }
                is ExportState.Done -> {
                    InfoBox(
                        "${s.result.exported} receipt${if (s.result.exported == 1) "" else "s"} exported",
                        "Saved to ${s.where}" + if (s.result.skipped > 0) "\n${s.result.skipped} skipped, see index.txt" else "",
                        Color(0xFFDDF3E6), Color(0xFF14532D),
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { start(ctx, openIntent(s.uri)) }, modifier = Modifier.weight(1f)) { Text("Open") }
                        Button(onClick = {
                            start(ctx, Intent.createChooser(
                                Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, s.uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share export",
                            ))
                        }, modifier = Modifier.weight(1f)) { Icon(Icons.Filled.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Share") }
                    }
                }
                is ExportState.Failed -> {
                    InfoBox("Export failed", s.message, cs.errorContainer, cs.onErrorContainer)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { state = ExportState.Setup }, modifier = Modifier.fillMaxWidth()) { Text("Back") }
                }
            }
        }
    }

    if (picking) {
        val pickerState = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(
                    enabled = pickerState.selectedStartDateMillis != null,
                    onClick = {
                        val start = pickerState.selectedStartDateMillis
                        val end = pickerState.selectedEndDateMillis ?: start
                        if (start != null && end != null) {
                            // picker gives UTC midnights; turn them into Slovak days
                            range = utcDayToSk(start) to utcDayToSk(end).let { e ->
                                Calendar.getInstance(SK_ZONE).apply { timeInMillis = e; add(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
                            }
                            preset = Preset.CUSTOM
                        }
                        picking = false
                    },
                ) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        ) {
            DateRangePicker(pickerState, modifier = Modifier.weight(1f))
        }
    }
}

private fun utcDayToSk(utcMidnight: Long): Long {
    val u = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcMidnight }
    return Calendar.getInstance(SK_ZONE).apply {
        clear(); set(u.get(Calendar.YEAR), u.get(Calendar.MONTH), u.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}

private fun openIntent(uri: Uri) = Intent(Intent.ACTION_VIEW)
    .setDataAndType(uri, "application/zip")
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

private fun start(ctx: Context, intent: Intent) {
    try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        android.widget.Toast.makeText(ctx, "No app can open this. Find it with a file manager.", android.widget.Toast.LENGTH_LONG).show()
    }
}

/** Best-effort readable location, e.g. "Download/receipts_….zip". */
private fun locationOf(ctx: Context, uri: Uri): String {
    var name: String? = null
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0)
        }
    }
    val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
    val path = docId?.substringAfter(':', "")?.takeIf { it.contains('/') }
    return path ?: name ?: uri.toString()
}
