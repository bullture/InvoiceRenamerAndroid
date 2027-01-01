package com.personal.invoicerenamer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import java.io.File
import java.util.concurrent.Executors

@Suppress("DEPRECATION")
class MainActivity : Activity() {

    private val REQ_FOLDER = 1

    private lateinit var config: ConfigManager
    private lateinit var folderText: TextView
    private lateinit var summary: TextView
    private lateinit var list: ListView
    private lateinit var rowAdapter: RowAdapter
    private val allButtons = ArrayList<Button>()

    private var treeUri: Uri? = null
    private var busy = false
    private val executor = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    // ------------------------------------------------------------------
    // start-up
    // ------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)

        // First start: copy the bundled category list into the app's private storage
        val cfgFile = File(filesDir, "invoice_config.txt")
        if (!cfgFile.exists()) {
            try {
                assets.open("invoice_config.txt").use { input ->
                    cfgFile.outputStream().use { output -> input.copyTo(output) }
                }
            } catch (e: Exception) {
                // no bundled file - start with an empty list
            }
        }
        config = ConfigManager(cfgFile)

        buildUi()

        // Re-open the folder used last time
        val saved = getSharedPreferences("prefs", MODE_PRIVATE).getString("folder", null)
        if (saved != null) {
            val uri = Uri.parse(saved)
            val stillAllowed = contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
            if (stillAllowed) {
                treeUri = uri
                showFolder()
                startRun(false)
            }
        }
    }

    // ------------------------------------------------------------------
    // UI
    // ------------------------------------------------------------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun makeButton(label: String, action: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setOnClickListener { action() }
        return b
    }

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(8), dp(8), dp(8), dp(8))

        // top row: folder
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        val pick = makeButton("Select folder") { pickFolder() }
        folderText = TextView(this)
        folderText.text = "No folder selected"
        folderText.maxLines = 2
        folderText.ellipsize = TextUtils.TruncateAt.MIDDLE
        folderText.setPadding(dp(8), 0, 0, 0)
        top.addView(pick)
        top.addView(folderText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(top)

        // file list
        rowAdapter = RowAdapter()
        list = ListView(this)
        list.setAdapter(rowAdapter)
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // summary
        summary = TextView(this)
        summary.text = "Select a folder to list its files."
        summary.setPadding(dp(4), dp(6), dp(4), dp(6))
        root.addView(summary)

        // buttons, two rows
        val row1 = LinearLayout(this)
        row1.orientation = LinearLayout.HORIZONTAL
        val row2 = LinearLayout(this)
        row2.orientation = LinearLayout.HORIZONTAL

        val preview = makeButton("Preview") { startRun(false) }
        val rename = makeButton("Rename") { startRun(true) }
        val undo = makeButton("Undo last") { undoLast() }
        val cats = makeButton("Categories...") { openCategories() }
        val dups = makeButton("Duplicates...") { openDuplicates() }

        for (b in listOf(preview, rename, undo)) {
            row1.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        for (b in listOf(cats, dups)) {
            row2.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        allButtons.addAll(listOf(preview, rename, undo, cats, dups))

        root.addView(row1)
        root.addView(row2)
        setContentView(root)
    }

    private inner class RowAdapter : BaseAdapter() {
        val rows = ArrayList<Row>()

        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val tv: TextView
            if (convertView is TextView) {
                tv = convertView
            } else {
                tv = TextView(this@MainActivity)
                tv.setPadding(dp(6), dp(5), dp(6), dp(5))
                tv.textSize = 13f
            }
            val r = rows[position]
            val sb = StringBuilder()
            sb.append(r.status).append("   ").append(r.original)
            if (r.newName.isNotEmpty() && r.newName != r.original) sb.append("\n-> ").append(r.newName)
            if (r.note.isNotEmpty()) sb.append("\n(").append(r.note).append(")")
            tv.text = sb.toString()
            tv.setTextColor(colorFor(r.status))
            return tv
        }

        private fun colorFor(status: String): Int = when (status) {
            "SKIPPED" -> 0xFFB00020.toInt()
            "RENAMED" -> 0xFF1B7F3B.toInt()
            "WILL RENAME" -> 0xFF1B5FBF.toInt()
            else -> 0xFF555555.toInt()
        }
    }

    private fun setBusy(b: Boolean) {
        busy = b
        for (button in allButtons) button.isEnabled = !b
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun showMessage(title: String, msg: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show()
    }

    // ------------------------------------------------------------------
    // folder
    // ------------------------------------------------------------------

    private fun pickFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        intent.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        )
        startActivityForResult(intent, REQ_FOLDER)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_FOLDER || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            showMessage("Folder", "Could not get permanent access to this folder:\n${e.message}")
            return
        }
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("folder", uri.toString()).apply()
        treeUri = uri
        showFolder()
        startRun(false) // list the files right away
    }

    private fun showFolder() {
        val uri = treeUri ?: return
        folderText.text = Uri.decode(DocumentsContract.getTreeDocumentId(uri))
    }

    // ------------------------------------------------------------------
    // preview / rename
    // ------------------------------------------------------------------

    private fun startRun(apply: Boolean) {
        val uri = treeUri
        if (uri == null) {
            toast("Select a folder first.")
            return
        }
        if (busy) return

        setBusy(true)
        rowAdapter.rows.clear()
        rowAdapter.notifyDataSetChanged()
        summary.text = "Working..."

        executor.execute {
            try {
                val res = processFolder(
                    this@MainActivity, uri, apply, config,
                    { row ->
                        ui.post {
                            rowAdapter.rows.add(row)
                            rowAdapter.notifyDataSetChanged()
                        }
                    },
                    { i, n -> ui.post { summary.text = "Working... $i / $n" } }
                )
                ui.post {
                    val verb = if (apply) "Renamed" else "Will rename"
                    summary.text = "Total: ${res.total}   $verb: ${res.renamed}   " +
                        "Already OK: ${res.ok}   Skipped: ${res.skipped}"
                    setBusy(false)
                }
            } catch (e: Throwable) {
                ui.post {
                    summary.text = "Error."
                    setBusy(false)
                    showMessage("Error", e.message ?: e.toString())
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // undo
    // ------------------------------------------------------------------

    private fun undoLast() {
        val data = UndoLog.load(this)
        if (data == null) {
            showMessage("Undo", "Nothing to undo.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Undo last run")
            .setMessage("Restore the original names of ${data.renames.size} file(s) renamed on ${data.time}?")
            .setPositiveButton("Undo") { _, _ ->
                setBusy(true)
                summary.text = "Restoring..."
                executor.execute {
                    try {
                        val (restored, failed) = UndoLog.undo(this@MainActivity, data)
                        ui.post {
                            setBusy(false)
                            var msg = "Restored: $restored"
                            if (failed > 0) msg += "\nCould not restore: $failed (file moved, missing or name in use)"
                            showMessage("Undo", msg)
                            startRun(false)
                        }
                    } catch (e: Throwable) {
                        ui.post {
                            setBusy(false)
                            showMessage("Undo", e.message ?: e.toString())
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------------
    // categories
    // ------------------------------------------------------------------

    private fun openCategories() {
        config.load()
        val entries = config.snapshot().entries.sortedWith(
            compareBy<Map.Entry<String, String>>({ it.value != DEFAULT_USAGE }, { it.key.lowercase() })
        )
        if (entries.isEmpty()) {
            showMessage("Categories", "No companies yet. They appear after the first Preview.")
            return
        }
        val labels = entries.map { it.key + "  ->  " + it.value }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Categories (tap to change)")
            .setItems(labels) { _, which -> chooseCategory(entries[which].key) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun chooseCategory(company: String) {
        val usages = config.usages()
        val items = (usages + "+ New category...").toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(company)
            .setItems(items) { _, which ->
                if (which < usages.size) {
                    config.setUsage(company, usages[which])
                    openCategories()
                } else {
                    askNewCategory(company)
                }
            }
            .setNegativeButton("Cancel") { _, _ -> openCategories() }
            .show()
    }

    private fun askNewCategory(company: String) {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_TEXT
        input.hint = "category name"
        AlertDialog.Builder(this)
            .setTitle("New category for $company")
            .setView(input)
            .setPositiveButton("Set") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) config.setUsage(company, name)
                openCategories()
            }
            .setNegativeButton("Cancel") { _, _ -> openCategories() }
            .show()
    }

    // ------------------------------------------------------------------
    // duplicates
    // ------------------------------------------------------------------

    private fun openDuplicates() {
        val uri = treeUri
        if (uri == null) {
            toast("Select a folder first.")
            return
        }
        val groups = try {
            findDuplicates(Saf.listChildren(contentResolver, uri))
        } catch (e: Exception) {
            showMessage("Error", e.message ?: e.toString())
            return
        }
        if (groups.isEmpty()) {
            showMessage("Duplicates", "No duplicate files found.")
            return
        }

        val pairs = ArrayList<Pair<Doc, Doc>>() // (kept file, duplicate)
        for (g in groups) for (d in g.dups) pairs.add(Pair(g.keep, d))
        val labels = pairs.map { it.second.name + "\n   (kept: " + it.first.name + ")" }.toTypedArray()
        val checked = BooleanArray(pairs.size) { true }

        AlertDialog.Builder(this)
            .setTitle("Same name except (1), (2)...")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Delete selected") { _, _ -> confirmDelete(pairs, checked) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun confirmDelete(pairs: List<Pair<Doc, Doc>>, checked: BooleanArray) {
        val selected = pairs.filterIndexed { i, _ -> checked[i] }
        if (selected.isEmpty()) return

        AlertDialog.Builder(this)
            .setTitle("Delete duplicates")
            .setMessage("Permanently delete ${selected.size} file(s)?\nThis cannot be undone.")
            .setPositiveButton("Delete") { _, _ ->
                setBusy(true)
                summary.text = "Deleting..."
                executor.execute {
                    var deleted = 0
                    var failed = 0
                    for ((keep, dup) in selected) {
                        if (Saf.exists(contentResolver, keep.uri) && Saf.delete(contentResolver, dup.uri)) {
                            deleted++
                        } else {
                            failed++
                        }
                    }
                    ui.post {
                        setBusy(false)
                        if (failed > 0) {
                            showMessage("Duplicates", "Deleted: $deleted\nCould not delete: $failed (changed or in use)")
                        }
                        startRun(false) // reload the list
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
