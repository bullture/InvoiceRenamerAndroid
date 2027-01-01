package com.personal.invoicerenamer

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Doc(val id: String, val uri: Uri, val name: String)

/** Access to the picked folder through Android's Storage Access Framework. */
object Saf {

    fun listChildren(resolver: ContentResolver, treeUri: Uri): List<Doc> {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriForTreeUri(treeUri, rootId)
        val result = ArrayList<Doc>()
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val cursor = resolver.query(childrenUri, columns, null, null, null)
        if (cursor != null) {
            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1)
                    val mime = c.getString(2)
                    if (id == null || name == null) continue
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    result.add(Doc(id, DocumentsContract.buildDocumentUriUsingTree(treeUri, id), name))
                }
            }
        }
        return result
    }

    fun rename(resolver: ContentResolver, doc: Doc, newName: String): Boolean {
        return try {
            DocumentsContract.renameDocument(resolver, doc.uri, newName) != null
        } catch (e: Exception) {
            false
        }
    }

    fun delete(resolver: ContentResolver, uri: Uri): Boolean {
        return try {
            DocumentsContract.deleteDocument(resolver, uri)
        } catch (e: Exception) {
            false
        }
    }

    fun exists(resolver: ContentResolver, uri: Uri): Boolean {
        return try {
            val cursor = resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
            if (cursor == null) false else cursor.use { it.count > 0 }
        } catch (e: Exception) {
            false
        }
    }

    fun readPdfText(resolver: ContentResolver, uri: Uri): String {
        val input = resolver.openInputStream(uri) ?: throw IOException("cannot open file")
        return input.use { stream ->
            PDDocument.load(stream).use { doc ->
                val stripper = PDFTextStripper()
                stripper.setSortByPosition(true)
                stripper.getText(doc)
            }
        }
    }
}

// ============================================================================
// PROCESSING
// ============================================================================

class Row(val status: String, val original: String, val newName: String, val note: String)

class RunResult {
    var total = 0
    var renamed = 0
    var ok = 0
    var skipped = 0
    val done = ArrayList<Pair<String, String>>()
}

/**
 * Process all PDFs in the picked folder.
 * apply = false -> preview only. Status values: WILL RENAME / RENAMED / ALREADY OK / SKIPPED
 */
fun processFolder(
    ctx: Context,
    treeUri: Uri,
    apply: Boolean,
    config: ConfigManager,
    onRow: (Row) -> Unit,
    onProgress: (Int, Int) -> Unit
): RunResult {
    val resolver = ctx.contentResolver
    val all = Saf.listChildren(resolver, treeUri)
    val pdfs = all.filter { it.name.lowercase().endsWith(".pdf") }.sortedBy { it.name.lowercase() }
    val taken = all.map { it.name.lowercase() }.toMutableSet()

    val result = RunResult()
    result.total = pdfs.size

    for ((index, doc) in pdfs.withIndex()) {
        onProgress(index + 1, pdfs.size)

        val analysis = try {
            analyseText(normalizeText(Saf.readPdfText(resolver, doc.uri)), config)
        } catch (e: Throwable) {
            Analysis(null, "cannot read PDF (${e.message})")
        }

        val stem = analysis.stem
        if (stem == null) {
            result.skipped++
            onRow(Row("SKIPPED", doc.name, "", analysis.note))
            continue
        }

        val fileStem = doc.name.substring(0, doc.name.length - 4)
        if (isAlreadyNamed(fileStem, stem)) {
            result.ok++
            onRow(Row("ALREADY OK", doc.name, doc.name, ""))
            continue
        }

        val newName = uniqueName(stem, taken)
        val note = if (newName != "$stem.pdf") "duplicate name, suffix added" else ""

        if (apply) {
            if (!Saf.rename(resolver, doc, newName)) {
                result.skipped++
                onRow(Row("SKIPPED", doc.name, "", "rename failed"))
                continue
            }
            result.done.add(Pair(doc.name, newName))
        }

        taken.remove(doc.name.lowercase())
        taken.add(newName.lowercase())
        result.renamed++
        onRow(Row(if (apply) "RENAMED" else "WILL RENAME", doc.name, newName, note))
    }

    if (apply && result.done.isNotEmpty()) UndoLog.save(ctx, treeUri, result.done)
    return result
}

// ============================================================================
// UNDO
// ============================================================================

class UndoData(val folder: String, val time: String, val renames: List<Pair<String, String>>)

object UndoLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "last_run.json")

    fun save(ctx: Context, folder: Uri, done: List<Pair<String, String>>) {
        val arr = JSONArray()
        for ((oldName, newName) in done) {
            val o = JSONObject()
            o.put("old", oldName)
            o.put("new", newName)
            arr.put(o)
        }
        val obj = JSONObject()
        obj.put("folder", folder.toString())
        obj.put("time", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
        obj.put("renames", arr)
        file(ctx).writeText(obj.toString(), Charsets.UTF_8)
    }

    fun load(ctx: Context): UndoData? {
        val f = file(ctx)
        if (!f.exists()) return null
        return try {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val arr = obj.getJSONArray("renames")
            val list = ArrayList<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(Pair(o.getString("old"), o.getString("new")))
            }
            UndoData(obj.getString("folder"), obj.getString("time"), list)
        } catch (e: Exception) {
            null
        }
    }

    fun clear(ctx: Context) {
        file(ctx).delete()
    }

    /** Restore the original names of the last run. Returns (restored, failed). */
    fun undo(ctx: Context, data: UndoData): Pair<Int, Int> {
        val resolver = ctx.contentResolver
        val folder = Uri.parse(data.folder)
        val byName = HashMap<String, Doc>()
        for (d in Saf.listChildren(resolver, folder)) byName[d.name.lowercase()] = d

        var restored = 0
        var failed = 0
        for ((oldName, newName) in data.renames.reversed()) {
            val doc = byName[newName.lowercase()]
            if (doc != null && !byName.containsKey(oldName.lowercase()) && Saf.rename(resolver, doc, oldName)) {
                byName.remove(newName.lowercase())
                byName[oldName.lowercase()] = Doc(doc.id, doc.uri, oldName)
                restored++
            } else {
                failed++
            }
        }
        if (failed == 0) clear(ctx)
        return Pair(restored, failed)
    }
}
