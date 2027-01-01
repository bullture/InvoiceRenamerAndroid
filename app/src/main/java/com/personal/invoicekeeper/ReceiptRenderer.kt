package com.personal.invoicekeeper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import org.json.JSONObject
import java.io.OutputStream
import java.util.Locale

/**
 * Renders an eKasa receipt JSON (the API response: {"receipt": {...}}) as a digitized receipt.
 * One layout, two targets: a Bitmap for on-screen preview and a vector PDF page for export.
 *
 * Field semantics observed from a sample response (not checked against the official spec):
 *  - items[].price is the LINE TOTAL; unit price = price / quantity.
 *  - top-level taxBase* and vatAmount* are null; the VAT table comes from vatSummary.
 *  - issueDate is already formatted "dd.MM.yyyy HH:mm:ss".
 * The pkp signature is intentionally not printed.
 */
object ReceiptRenderer {

    private const val WIDTH = 576f         // layout units: 80 mm thermal paper at 203 dpi
    private const val PDF_WIDTH_PT = 227f  // 80 mm in PDF points (1 pt = 1/72 in)
    private const val MARGIN = 24f
    private const val TEXT_SIZE = 22f
    private const val LINE_H = 30f
    private val SK = Locale("sk", "SK")

    private enum class Align { LEFT, CENTER }
    private class Row(
        val left: String = "",
        val right: String = "",
        val bold: Boolean = false,
        val align: Align = Align.LEFT,
        val rule: Boolean = false,      // dashed separator line
        val gap: Boolean = false,       // empty spacing row
    )

    /** Screen preview, 576 px wide. */
    fun renderBitmap(json: String): Bitmap {
        val rows = buildRows(JSONObject(json).getJSONObject("receipt"))
        val bmp = Bitmap.createBitmap(WIDTH.toInt(), heightOf(rows).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        draw(c, rows)
        return bmp
    }

    /** One-page PDF, 80 mm wide and as tall as the receipt; text stays vector and searchable. */
    fun writePdf(json: String, out: OutputStream) {
        val rows = buildRows(JSONObject(json).getJSONObject("receipt"))
        val scale = PDF_WIDTH_PT / WIDTH
        val heightPt = Math.ceil((heightOf(rows) * scale).toDouble()).toInt()
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(PDF_WIDTH_PT.toInt(), heightPt, 1).create())
            page.canvas.scale(scale, scale)
            draw(page.canvas, rows)
            doc.finishPage(page)
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }

    private fun heightOf(rows: List<Row>) = MARGIN * 2 + rows.size * LINE_H

    private fun draw(c: Canvas, rows: List<Row>) {
        val regular = paint(false)
        val bold = paint(true)
        var y = MARGIN + LINE_H - 8f
        val maxW = WIDTH - 2 * MARGIN
        for (row in rows) {
            when {
                row.gap -> {}
                row.rule -> {
                    val dash = "-".repeat((maxW / regular.measureText("-")).toInt())
                    c.drawText(dash, MARGIN, y, regular)
                }
                else -> {
                    val p = if (row.bold) bold else regular
                    val rightW = if (row.right.isEmpty()) 0f else p.measureText(row.right) + 12f
                    val left = fit(row.left, p, maxW - rightW)
                    val x = if (row.align == Align.CENTER) (WIDTH - p.measureText(left)) / 2f else MARGIN
                    c.drawText(left, x, y, p)
                    if (row.right.isNotEmpty()) c.drawText(row.right, WIDTH - MARGIN - p.measureText(row.right), y, p)
                }
            }
            y += LINE_H
        }
    }

    private fun buildRows(r: JSONObject): List<Row> {
        val rows = mutableListOf<Row>()
        fun center(t: String, b: Boolean = false) { if (t.isNotBlank()) rows += Row(t, bold = b, align = Align.CENTER) }
        fun joined(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString(" ")

        // Header: legal entity, its address, tax ids, then the store (unit) address.
        r.optJSONObject("organization")?.let { o ->
            center(o.optStr("name"), true)
            center(joined(o.optStr("streetName"), o.optStr("propertyRegistrationNumber")))
            center(joined(o.optStr("postalCode"), o.optStr("municipality")))
            center("IČO: ${o.optStr("ico")}")
            center("DIČ: ${o.optStr("dic")}")
            if (o.optStr("icDph").isNotBlank()) center("IČ DPH: ${o.optStr("icDph")}")
        }
        r.optJSONObject("unit")?.let { u ->
            rows += Row(gap = true)
            center("Prevádzka:")
            center(joined(u.optStr("streetName"), u.optStr("propertyRegistrationNumber")))
            center(joined(u.optStr("postalCode"), u.optStr("municipality")))
        }
        rows += Row(rule = true)

        // Items: name line, then "qty × unit  VAT%" left and line total right.
        val items = r.optJSONArray("items")
        if (items != null) for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val qty = item.optDouble("quantity", 1.0)
            val line = item.optDouble("price", 0.0)          // line total
            val unit = if (qty != 0.0) line / qty else line
            rows += Row(item.optStr("name"))
            rows += Row("  ${qtyStr(qty)} × ${money(unit)}  ${item.optStr("vatRate")}%", money(line))
        }
        rows += Row(rule = true)

        rows += Row("CELKOM", "${money(r.optDouble("totalPrice", 0.0))} €", bold = true)
        rows += Row(gap = true)

        // VAT table from vatSummary.
        val vs = r.optJSONArray("vatSummary")
        if (vs != null && vs.length() > 0) {
            rows += Row("Sadzba", "Základ     DPH")
            for (i in 0 until vs.length()) {
                val v = vs.getJSONObject(i)
                val rate = v.optJSONObject("vat")?.optStr("vatRate") ?: ""
                rows += Row("  $rate%", "${money(v.optDouble("vatBase", 0.0))}   ${money(v.optDouble("vatAmount", 0.0))}")
            }
            rows += Row(rule = true)
        }

        // Footer: date, receipt number, cash register, OKP, receipt ID.
        rows += Row("Dátum:", r.optStr("issueDate"))
        rows += Row("Doklad č.:", r.optStr("receiptNumber"))
        rows += Row("Pokladnica:", r.optStr("cashRegisterCode"))
        rows += Row("OKP:")
        r.optStr("okp").chunked(24).forEach { rows += Row(it) }
        rows += Row("ID:")
        r.optStr("receiptId").chunked(24).forEach { rows += Row(it) }
        return rows
    }

    private fun paint(bold: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textSize = TEXT_SIZE
        typeface = Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    /** Cut text so it fits [maxW]; long item names must not run into the price column. */
    private fun fit(s: String, p: Paint, maxW: Float): String {
        if (p.measureText(s) <= maxW) return s
        var n = s.length
        while (n > 1 && p.measureText(s, 0, n) + p.measureText("…") > maxW) n--
        return s.substring(0, n) + "…"
    }

    private fun money(v: Double) = String.format(SK, "%.2f", v)   // decimal comma
    private fun qtyStr(q: Double) = if (q == Math.floor(q)) q.toLong().toString() else String.format(SK, "%.3f", q)

    /** optString returns "null" for JSON null; treat that as empty. */
    private fun JSONObject.optStr(k: String): String = if (isNull(k)) "" else optString(k, "")
}
