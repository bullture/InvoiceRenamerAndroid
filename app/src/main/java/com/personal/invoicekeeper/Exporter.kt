package com.personal.invoicekeeper

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExportResult(val exported: Int, val skipped: Int)

object Exporter {

    /** Receipts whose purchase (or, before lookup, scan) time is within [fromMs, toMs). */
    fun inRange(all: List<Receipt>, fromMs: Long, toMs: Long) = all.filter { it.sortTime in fromMs until toMs }

    /**
     * Write the zip: one PDF per fetched receipt (named by the renamer rule), plus index.txt listing
     * the file names grouped by date. Pending/failed receipts are skipped and listed as "Not exported".
     */
    fun writeZip(
        ctx: Context, target: Uri, receipts: List<Receipt>, rules: Map<String, StoreRule>,
        config: Map<String, String>, fromLabel: String, toLabel: String,
    ): ExportResult {
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = SK_ZONE }
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = SK_ZONE }

        val (ready, notReady) = receipts.partition { it.status == Status.FETCHED && it.rawJson != null }
        val taken = HashSet<String>()
        val byDay = linkedMapOf<String, MutableList<String>>()
        val skipped = notReady.toMutableList()
        var exported = 0

        val out = ctx.contentResolver.openOutputStream(target, "w") ?: throw IOException("cannot open the target file")
        ZipOutputStream(out).use { zip ->
            for (r in ready.sortedBy { it.sortTime }) {
                val rule = r.ico?.let { rules[it] }
                val stem = receiptStem(r, rule, config)
                if (stem == null) {
                    skipped += r
                    continue
                }
                val pdf = try {
                    ByteArrayOutputStream().also { ReceiptRenderer.writePdf(r.rawJson!!, r.qrText, it) }.toByteArray()
                } catch (e: Exception) {
                    skipped += r
                    continue
                }
                // same date, amount and store twice: stem_2.pdf, stem_3.pdf ...
                val name = uniqueName(stem, taken)
                taken += name.lowercase()
                zip.putNextEntry(ZipEntry(name))
                zip.write(pdf)
                zip.closeEntry()
                byDay.getOrPut(dayFmt.format(r.sortTime)) { mutableListOf() } += name
                exported++
            }

            val sb = StringBuilder()
            sb.append(Texts.indexHeader(fromLabel, toLabel)).append("\n\n")
            for ((day, names) in byDay) {
                sb.append(day).append('\n')
                for (n in names) sb.append(n).append('\n')
                sb.append('\n')
            }
            if (skipped.isNotEmpty()) {
                sb.append(Texts.indexNotExported).append('\n')
                for (r in skipped.sortedBy { it.sortTime }) {
                    val state = when (r.status) {
                        Status.PENDING -> Texts.indexPending
                        Status.FAILED -> failLabel(r).lowercase()
                        else -> Texts.indexCouldNotRender
                    }
                    sb.append(r.receiptId).append("  ").append(Texts.indexScanned).append(" ").append(timeFmt.format(r.scannedAt))
                        .append("  ").append(state).append('\n')
                }
            }
            zip.putNextEntry(ZipEntry("index.txt"))
            zip.write(sb.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return ExportResult(exported, skipped.size)
    }
}
