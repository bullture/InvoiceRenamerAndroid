package com.personal.invoicekeeper

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class ReceiptListActivity : ComponentActivity() {

    private lateinit var config: ConfigManager
    private lateinit var adapter: ListAdapter
    private lateinit var emptyText: TextView
    private var receipts: List<Receipt> = emptyList()
    private var rules: Map<String, StoreRule> = emptyMap()
    private val ui = Handler(Looper.getMainLooper())

    // export state between the date dialog and the save-as picker
    private var exportFrom = 0L
    private var exportTo = 0L
    private var exportSet: List<Receipt> = emptyList()

    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringExtra(ScanActivity.EXTRA_QR)
        if (res.resultCode == RESULT_OK && text != null) handleQr(text)
    }

    private val imageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        QrDecoder.decodeImage(this, uri) { text, err ->
            when {
                text != null -> handleQr(text)
                err != null -> message("From image", "Could not read the image: ${err.message}")
                else -> message("From image", "No QR code found in this image.")
            }
        }
    }

    private val saveZipLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) runExport(uri)
        }

    /** Refresh "next retry in ~N min" labels once a minute. */
    private val ticker = object : Runnable {
        override fun run() {
            adapter.notifyDataSetChanged()
            ui.postDelayed(this, 60_000)
        }
    }

    // ------------------------------------------------------------------
    // start-up
    // ------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Receipts"
        config = loadConfig(this)
        buildUi()

        val dao = AppDb.get(this).dao()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(dao.observeAll(), dao.observeRules()) { r, ru -> r to ru }.collect { (r, ru) ->
                    receipts = r
                    rules = ru.associateBy { it.ico }
                    refresh()
                }
            }
        }
        lifecycleScope.launch(Dispatchers.IO) { Receipts.resumePending(applicationContext) }
    }

    override fun onResume() {
        super.onResume()
        config.load() // the renamer may have changed categories
        ui.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(ticker)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setPadding(dp(8), dp(8), dp(8), 0)
        for ((label, action) in listOf<Pair<String, () -> Unit>>(
            "Scan QR" to { scanLauncher.launch(Intent(this, ScanActivity::class.java)) },
            "From image" to { imageLauncher.launch("image/*") },
            "Export" to { openExport() },
        )) {
            val b = Button(this)
            b.text = label
            b.isAllCaps = false
            b.setOnClickListener { action() }
            bar.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(bar)

        emptyText = TextView(this)
        emptyText.text = "No receipts yet. Tap 'Scan QR' or 'From image'."
        emptyText.setPadding(dp(16), dp(24), dp(16), dp(24))
        emptyText.gravity = Gravity.CENTER
        root.addView(emptyText)

        adapter = ListAdapter()
        val list = ListView(this)
        list.adapter = adapter
        list.divider = null
        list.setOnItemClickListener { _, _, pos, _ ->
            (adapter.rows[pos] as? ListRow.Item)?.let { openReceipt(it.r) }
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    // ------------------------------------------------------------------
    // list: year -> month -> day headers, newest first
    // ------------------------------------------------------------------

    private sealed class ListRow {
        class Header(val level: Int, val title: String, val total: Long) : ListRow()
        class Item(val r: Receipt) : ListRow()
    }

    private fun refresh() {
        val rows = ArrayList<ListRow>()
        val sorted = receipts.sortedByDescending { it.sortTime }
        val cal = Calendar.getInstance(SK_ZONE)
        fun yearOf(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) }
        fun monthOf(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) * 100 + cal.get(Calendar.MONTH) }

        // totals count fetched receipts only
        val yearTot = HashMap<Int, Long>()
        val monthTot = HashMap<Int, Long>()
        val dayTot = HashMap<Long, Long>()
        for (r in sorted) {
            val c = r.totalCents ?: continue
            yearTot.merge(yearOf(r.sortTime), c) { a, b -> a + b }
            monthTot.merge(monthOf(r.sortTime), c) { a, b -> a + b }
            dayTot.merge(dayStart(r.sortTime), c) { a, b -> a + b }
        }

        val monthFmt = SimpleDateFormat("LLLL yyyy", Locale.getDefault()).apply { timeZone = SK_ZONE }
        val dayFmt = SimpleDateFormat("EE dd.MM.yyyy", Locale.getDefault()).apply { timeZone = SK_ZONE }
        var lastYear = -1
        var lastMonth = -1
        var lastDay = -1L
        for (r in sorted) {
            val y = yearOf(r.sortTime)
            val m = monthOf(r.sortTime)
            val d = dayStart(r.sortTime)
            if (y != lastYear) { rows += ListRow.Header(0, y.toString(), yearTot[y] ?: 0); lastYear = y }
            if (m != lastMonth) { rows += ListRow.Header(1, monthFmt.format(r.sortTime), monthTot[m] ?: 0); lastMonth = m }
            if (d != lastDay) { rows += ListRow.Header(2, dayFmt.format(r.sortTime), dayTot[d] ?: 0); lastDay = d }
            rows += ListRow.Item(r)
        }
        adapter.rows = rows
        adapter.notifyDataSetChanged()
        emptyText.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
    }

    private inner class ListAdapter : BaseAdapter() {
        var rows: List<ListRow> = emptyList()
        private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault()).apply { timeZone = SK_ZONE }

        override fun getCount() = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (rows[position] is ListRow.Header) 0 else 1
        override fun isEnabled(position: Int) = rows[position] is ListRow.Item

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View =
            when (val row = rows[position]) {
                is ListRow.Header -> headerView(row, convertView as? LinearLayout)
                is ListRow.Item -> itemView(row.r, convertView as? LinearLayout)
            }

        private fun headerView(h: ListRow.Header, reuse: LinearLayout?): View {
            val v = reuse ?: LinearLayout(this@ReceiptListActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(TextView(context), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(context))
            }
            val title = v.getChildAt(0) as TextView
            val total = v.getChildAt(1) as TextView
            title.text = h.title
            total.text = if (h.total > 0) formatCents(h.total) else ""
            val (size, bg, color) = when (h.level) {
                0 -> Triple(22f, 0xFFFFFFFF.toInt(), 0xFF111111.toInt())
                1 -> Triple(17f, 0xFFEDEFF7.toInt(), 0xFF222222.toInt())
                else -> Triple(14f, 0xFFF5F6FB.toInt(), 0xFF8A8FA3.toInt())
            }
            for (t in listOf(title, total)) {
                t.textSize = size
                t.setTextColor(color)
                t.setTypeface(null, if (h.level < 2) Typeface.BOLD else Typeface.NORMAL)
            }
            v.setBackgroundColor(bg)
            v.setPadding(dp(16), dp(if (h.level == 0) 14 else 8), dp(16), dp(8))
            return v
        }

        private fun itemView(r: Receipt, reuse: LinearLayout?): View {
            val v = reuse ?: LinearLayout(this@ReceiptListActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
                val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                left.addView(TextView(context).apply {
                    textSize = 17f; setTypeface(null, Typeface.BOLD); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    setTextColor(0xFF111111.toInt())
                })
                val line2 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                line2.addView(TextView(context).apply { textSize = 13f; setTextColor(0xFF8A8FA3.toInt()) })
                line2.addView(TextView(context).apply {
                    textSize = 12f; setPadding(dp(8), dp(2), dp(8), dp(2)); maxLines = 1
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) })
                left.addView(line2)
                addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(context).apply { textSize = 18f; setTypeface(null, Typeface.BOLD); setTextColor(0xFF111111.toInt()) })
            }
            val left = v.getChildAt(0) as LinearLayout
            val name = left.getChildAt(0) as TextView
            val line2 = left.getChildAt(1) as LinearLayout
            val time = line2.getChildAt(0) as TextView
            val chipView = line2.getChildAt(1) as TextView
            val amount = v.getChildAt(1) as TextView

            val rule = r.ico?.let { rules[it] }
            name.text = displayName(r, rule)
            time.text = timeFmt.format(r.sortTime)
            amount.text = formatCents(r.totalCents)
            when (r.status) {
                Status.FETCHED -> {
                    val cat = effectiveCategory(r, rule, config.snapshot())
                    chip(chipView, cat ?: UNCATEGORIZED, if (cat == null) 0xFF6B7080.toInt() else 0xFFB07A00.toInt(),
                        if (cat == null) 0xFFF0F1F5.toInt() else 0xFFFFF4D6.toInt())
                }
                Status.PENDING -> chip(chipView, pendingLabel(r), 0xFF1B5FBF.toInt(), 0xFFE3EDFB.toInt())
                else -> chip(chipView, failLabel(r), 0xFFFFFFFF.toInt(), 0xFFC62828.toInt())
            }
            return v
        }

        private fun chip(t: TextView, text: String, fg: Int, bg: Int) {
            t.text = text
            t.setTextColor(fg)
            t.background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(bg) }
        }
    }

    // ------------------------------------------------------------------
    // scanning
    // ------------------------------------------------------------------

    private fun handleQr(qrText: String) {
        val id = extractReceiptId(qrText)
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { Receipts.addScanned(applicationContext, id) }
            val sb = StringBuilder()
            if (res == Receipts.SaveResult.SAVED) {
                sb.append("Receipt ID saved.\nThe lookup runs when Wi-Fi is available; you'll get a notification with the result.")
            } else {
                sb.append("This receipt is already saved.")
            }
            if (!looksLikeReceiptId(id)) {
                sb.append("\n\nWarning: the ID looks incomplete:\n").append(id)
                    .append("\nIf the lookup fails, rescan the QR code.")
            }
            message("Receipt $id".take(60), sb.toString())
        }
    }

    // ------------------------------------------------------------------
    // row actions
    // ------------------------------------------------------------------

    private fun openReceipt(r: Receipt) {
        val actions = ArrayList<Pair<String, () -> Unit>>()
        when (r.status) {
            Status.FETCHED -> {
                actions += "View receipt" to { showReceipt(r) }
                actions += "Set category..." to { chooseCategory(r) }
                if (r.ico != null) actions += "Store short name..." to { askShortName(r) }
            }
            Status.PENDING -> actions += "Retry now" to { retry(r) }
            else -> actions += "Retry" to { retry(r) }
        }
        actions += "Delete" to { confirmDelete(r) }

        val rule = r.ico?.let { rules[it] }
        AlertDialog.Builder(this)
            .setTitle(if (r.status == Status.FETCHED) displayName(r, rule) else r.receiptId)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showReceipt(r: Receipt) {
        val json = r.rawJson ?: return
        val bmp = try {
            ReceiptRenderer.renderBitmap(json)
        } catch (e: Exception) {
            message("Receipt", "Cannot render this receipt: ${e.message}")
            return
        }
        val img = ImageView(this).apply { setImageBitmap(bmp); adjustViewBounds = true }
        val scroll = ScrollView(this).apply { addView(img) }
        AlertDialog.Builder(this).setView(scroll).setPositiveButton("Close", null).show()
    }

    private fun retry(r: Receipt) {
        lifecycleScope.launch(Dispatchers.IO) { Receipts.retry(applicationContext, r.receiptId) }
        Toast.makeText(this, "Retrying as soon as there is a connection.", Toast.LENGTH_SHORT).show()
    }

    private fun confirmDelete(r: Receipt) {
        val rule = r.ico?.let { rules[it] }
        val what = if (r.status == Status.FETCHED) "${displayName(r, rule)} ${formatCents(r.totalCents)}" else r.receiptId
        AlertDialog.Builder(this)
            .setTitle("Delete receipt")
            .setMessage("Delete $what from this phone?\nThis cannot be undone.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) { Receipts.delete(applicationContext, r.receiptId) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun categories(): List<String> =
        (config.usages() + rules.values.mapNotNull { it.category } + receipts.mapNotNull { it.category })
            .filter { it != DEFAULT_USAGE }.distinct().sortedBy { it.lowercase() }

    private fun chooseCategory(r: Receipt) {
        val cats = categories()
        val items = (cats + "$UNCATEGORIZED (clear)" + "+ New category...").toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Category")
            .setItems(items) { _, which ->
                when {
                    which < cats.size -> applyCategory(r, cats[which])
                    which == cats.size -> applyCategory(r, null)
                    else -> askNewCategory(r)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askNewCategory(r: Receipt) {
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT; hint = "category name" }
        AlertDialog.Builder(this)
            .setTitle("New category")
            .setView(input)
            .setPositiveButton("Set") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) applyCategory(r, name)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Ask whether the pick is for this receipt only or becomes the store's rule (keyed on IČO). */
    private fun applyCategory(r: Receipt, category: String?) {
        val rule = r.ico?.let { rules[it] }
        if (r.ico == null) {
            save(r, category, false)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(category ?: UNCATEGORIZED)
            .setItems(arrayOf("This receipt only", "Always for ${displayName(r, rule)}")) { _, which ->
                save(r, category, which == 1)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun save(r: Receipt, category: String?, always: Boolean) {
        lifecycleScope.launch(Dispatchers.IO) { Receipts.setCategory(applicationContext, r, category, always, config) }
    }

    private fun askShortName(r: Receipt) {
        val ico = r.ico ?: return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hint = r.storeName ?: "short name"
            setText(rules[ico]?.shortName ?: "")
        }
        AlertDialog.Builder(this)
            .setTitle("Short name for IČO $ico")
            .setMessage("Shown in the list and used in exported file names. Empty = legal name.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString()
                lifecycleScope.launch(Dispatchers.IO) { Receipts.setShortName(applicationContext, ico, name) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------------
    // export
    // ------------------------------------------------------------------

    private val labelFmt get() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = SK_ZONE }

    private fun openExport() {
        // default: the last month, up to and including today
        val today = dayStart(System.currentTimeMillis())
        val cal = Calendar.getInstance(SK_ZONE).apply { timeInMillis = today; add(Calendar.MONTH, -1); add(Calendar.DAY_OF_MONTH, 1) }
        var from = cal.timeInMillis
        var to = today // inclusive day

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        val fromBtn = Button(this).apply { isAllCaps = false }
        val toBtn = Button(this).apply { isAllCaps = false }
        fun label() {
            fromBtn.text = "From: ${labelFmt.format(from)}"
            toBtn.text = "To: ${labelFmt.format(to)}"
        }
        fun pick(initial: Long, onPicked: (Long) -> Unit) {
            val c = Calendar.getInstance(SK_ZONE).apply { timeInMillis = initial }
            DatePickerDialog(this, { _, y, m, d ->
                val picked = Calendar.getInstance(SK_ZONE).apply { clear(); set(y, m, d) }.timeInMillis
                onPicked(picked)
                label()
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
        }
        fromBtn.setOnClickListener { pick(from) { from = it } }
        toBtn.setOnClickListener { pick(to) { to = it } }
        label()
        box.addView(fromBtn)
        box.addView(toBtn)

        AlertDialog.Builder(this)
            .setTitle("Export receipts")
            .setView(box)
            .setPositiveButton("Export") { _, _ ->
                if (to < from) {
                    message("Export", "'To' is before 'From'.")
                } else {
                    prepareExport(from, nextDay(to))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun nextDay(dayMs: Long) = Calendar.getInstance(SK_ZONE).apply { timeInMillis = dayMs; add(Calendar.DAY_OF_MONTH, 1) }.timeInMillis

    private fun prepareExport(from: Long, toExclusive: Long) {
        val set = Exporter.inRange(receipts, from, toExclusive)
        if (set.isEmpty()) {
            message("Export", "No receipts in this date range.")
            return
        }
        exportFrom = from
        exportTo = toExclusive
        exportSet = set
        val pending = set.filter { it.status == Status.PENDING }
        val failed = set.count { it.status == Status.FAILED }
        if (pending.isEmpty() && failed == 0) {
            launchSave()
            return
        }
        val msg = StringBuilder("${set.size} receipts in range.")
        if (pending.isNotEmpty()) msg.append("\n${pending.size} still pending.")
        if (failed > 0) msg.append("\n$failed failed.")
        msg.append("\n\nThose are skipped and listed under 'Not exported' in index.txt.")
        val b = AlertDialog.Builder(this)
            .setTitle("Export")
            .setMessage(msg.toString())
            .setPositiveButton("Export anyway") { _, _ -> launchSave() }
            .setNegativeButton("Cancel", null)
        if (pending.isNotEmpty()) {
            b.setNeutralButton("Retry pending now") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) { for (p in pending) Receipts.retry(applicationContext, p.receiptId) }
                Toast.makeText(this, "Retrying ${pending.size} receipt(s). Export again when they are done.", Toast.LENGTH_LONG).show()
            }
        }
        b.show()
    }

    private fun launchSave() {
        val lastDay = exportTo - 1
        saveZipLauncher.launch("receipts_${labelFmt.format(exportFrom)}_${labelFmt.format(lastDay)}.zip")
    }

    private fun runExport(target: Uri) {
        try {
            // keep access so the notification can still open the file later
            contentResolver.takePersistableUriPermission(target, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            // provider doesn't offer persistable access; Open/Share still work right now
        }
        val set = exportSet
        val fromLabel = labelFmt.format(exportFrom)
        val toLabel = labelFmt.format(exportTo - 1)
        val ruleMap = rules
        val cfg = config.snapshot()
        Toast.makeText(this, "Exporting...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { Exporter.writeZip(applicationContext, target, set, ruleMap, cfg, fromLabel, toLabel) }
            } catch (e: Exception) {
                message("Export failed", e.message ?: e.toString())
                return@launch
            }
            val where = locationOf(target)
            val text = "${result.exported} receipt(s) exported" +
                (if (result.skipped > 0) ", ${result.skipped} skipped (see index.txt)" else "") +
                ".\nSaved to: $where"
            Notifier.notify(applicationContext, "export", "Export ready", text, openIntent(target))
            AlertDialog.Builder(this@ReceiptListActivity)
                .setTitle("Export ready")
                .setMessage(text)
                .setPositiveButton("Open") { _, _ -> startSafely(openIntent(target)) }
                .setNeutralButton("Share") { _, _ ->
                    startSafely(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("application/zip")
                                .putExtra(Intent.EXTRA_STREAM, target)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            "Share export",
                        )
                    )
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun openIntent(uri: Uri) = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/zip")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun startSafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            message("Export", "No app on this phone can open zip files. Use a file manager to find it.")
        }
    }

    /** Best-effort human-readable location, e.g. "Download/receipts_....zip". */
    private fun locationOf(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (e: Exception) {
            // ignore
        }
        val docId = try { DocumentsContract.getDocumentId(uri) } catch (e: Exception) { null }
        // external storage ids look like "primary:Download/file.zip"
        val path = docId?.substringAfter(':', "")?.takeIf { it.contains('/') }
        return path ?: name ?: uri.toString()
    }

    private fun message(title: String, msg: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show()
    }
}
