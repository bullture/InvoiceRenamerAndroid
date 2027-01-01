package com.personal.invoicekeeper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.json.JSONObject
import java.io.OutputStream
import java.util.Locale

/**
 * Renders an eKasa receipt JSON (the API response: {"receipt": {...}}) as a digitized receipt,
 * ending with the receipt's QR code rebuilt from the scanned text.
 * One layout, two targets: a Bitmap for on-screen preview, and A4 PDF pages with the receipt
 * centred like a paper slip (long receipts continue on the next page). PDF text and the QR stay vector.
 *
 * Field semantics observed from a sample response (not checked against the official spec):
 *  - items[].price is the LINE TOTAL; unit price = price / quantity.
 *  - top-level taxBase* and vatAmount* are null; the VAT table comes from vatSummary.
 *  - issueDate is already formatted "dd.MM.yyyy HH:mm:ss".
 * The pkp signature is intentionally not printed.
 */
object ReceiptRenderer {

    // Layout units: 80 mm thermal paper at 203 dpi.
    private const val WIDTH = 576f
    private const val MARGIN = 24f
    private const val TEXT_SIZE = 22f
    private const val LINE_H = 30f
    private const val QR_SIZE = 260f

    // PDF: A4 in points, receipt 80 mm wide.
    private const val A4_W = 595
    private const val A4_H = 842
    private const val SLIP_W_PT = 227f
    private const val PAGE_MARGIN_PT = 40f

    private val SK = Locale("sk", "SK")

    private enum class Align { LEFT, CENTER }
    private class Row(
        val left: String = "",
        val right: String = "",
        val bold: Boolean = false,
        val align: Align = Align.LEFT,
        val rule: Boolean = false,      // dashed separator line
        val gap: Boolean = false,       // empty spacing row
        val qr: String? = null,         // QR code block
    ) {
        val height: Float get() = if (qr != null) QR_SIZE + LINE_H else LINE_H
    }

    /** Screen preview, 576 px wide. */
    fun renderBitmap(json: String, qrText: String?): Bitmap {
        val rows = buildRows(JSONObject(json).getJSONObject("receipt"), qrText)
        val h = MARGIN * 2 + rows.sumOf { it.height.toDouble() }.toFloat()
        val bmp = Bitmap.createBitmap(WIDTH.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        drawRows(c, rows, MARGIN)
        return bmp
    }

    /** A4 pages, receipt centred horizontally (and vertically when it fits on one page). */
    fun writePdf(json: String, qrText: String?, out: OutputStream) {
        val rows = buildRows(JSONObject(json).getJSONObject("receipt"), qrText)
        val scale = SLIP_W_PT / WIDTH
        val usable = (A4_H - 2 * PAGE_MARGIN_PT) / scale - 2 * MARGIN   // layout units per page for rows

        // split rows into pages without cutting a row (or the QR block) in half
        val pages = ArrayList<List<Row>>()
        var current = ArrayList<Row>()
        var used = 0f
        for (r in rows) {
            if (used + r.height > usable && current.isNotEmpty()) {
                pages += current
                current = ArrayList()
                used = 0f
            }
            current += r
            used += r.height
        }
        if (current.isNotEmpty()) pages += current

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.5f; color = Color.rgb(200, 200, 200)
        }
        val doc = PdfDocument()
        try {
            for ((i, pageRows) in pages.withIndex()) {
                val page = doc.startPage(PdfDocument.PageInfo.Builder(A4_W, A4_H, i + 1).create())
                val c = page.canvas
                val slipH = (MARGIN * 2 + pageRows.sumOf { it.height.toDouble() }.toFloat()) * scale
                val left = (A4_W - SLIP_W_PT) / 2f
                val top = if (pages.size == 1) (A4_H - slipH) / 2f else PAGE_MARGIN_PT
                c.save()
                c.translate(left, top)
                c.scale(scale, scale)
                c.drawRect(0f, 0f, WIDTH, slipH / scale, border) // thin outline, like a paper slip
                drawRows(c, pageRows, MARGIN)
                c.restore()
                doc.finishPage(page)
            }
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }

    private fun drawRows(c: Canvas, rows: List<Row>, startY: Float) {
        val regular = paint(false)
        val bold = paint(true)
        val maxW = WIDTH - 2 * MARGIN
        var top = startY
        for (row in rows) {
            val baseline = top + LINE_H - 8f
            when {
                row.gap -> {}
                row.qr != null -> drawQr(c, row.qr, (WIDTH - QR_SIZE) / 2f, top + LINE_H / 2f, QR_SIZE)
                row.rule -> {
                    val dash = "-".repeat((maxW / regular.measureText("-")).toInt())
                    c.drawText(dash, MARGIN, baseline, regular)
                }
                else -> {
                    val p = if (row.bold) bold else regular
                    val rightW = if (row.right.isEmpty()) 0f else p.measureText(row.right) + 12f
                    val text = fit(row.left, p, maxW - rightW)
                    val x = if (row.align == Align.CENTER) (WIDTH - p.measureText(text)) / 2f else MARGIN
                    c.drawText(text, x, baseline, p)
                    if (row.right.isNotEmpty()) c.drawText(row.right, WIDTH - MARGIN - p.measureText(row.right), baseline, p)
                }
            }
            top += row.height
        }
    }

    /** Draws the QR as filled squares, so it stays sharp (vector) in the PDF. */
    private fun drawQr(c: Canvas, text: String, x: Float, y: Float, size: Float) {
        val matrix = try {
            QRCodeWriter().encode(
                text, BarcodeFormat.QR_CODE, 0, 0,
                mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
            )
        } catch (e: Exception) {
            return
        }
        val n = matrix.width
        val cell = size / n
        val p = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL; isAntiAlias = false }
        for (row in 0 until n) for (col in 0 until n) {
            // slight overlap avoids hairline gaps between modules in some PDF viewers
            if (matrix.get(col, row)) c.drawRect(x + col * cell, y + row * cell, x + (col + 1) * cell + 0.3f, y + (row + 1) * cell + 0.3f, p)
        }
    }

    private fun buildRows(r: JSONObject, qrText: String?): List<Row> {
        val rows = mutableListOf<Row>()
        fun center(t: String, b: Boolean = false) { if (t.isNotBlank()) rows += Row(t, bold = b, align = Align.CENTER) }
        fun joined(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString(" ")

        // Header: legal entity, its address, tax ids, then the store (unit) address.
        r.optJSONObject("organization")?.let { o ->
            center(o.optStr("name"), true)
            center(joined(o.optStr("streetName"), o.optStr("propertyRegistrationNumber")))
            center(joined(o.optStr("postalCode"), o.optStr("municipality")))
            center("${Texts.RECEIPT.ico}: ${o.optStr("ico")}")
            center("${Texts.RECEIPT.dic}: ${o.optStr("dic")}")
            if (o.optStr("icDph").isNotBlank()) center("${Texts.RECEIPT.icDph}: ${o.optStr("icDph")}")
        }
        r.optJSONObject("unit")?.let { u ->
            rows += Row(gap = true)
            center(Texts.RECEIPT.unit)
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

        rows += Row(Texts.RECEIPT.total, "${money(r.optDouble("totalPrice", 0.0))} €", bold = true)
        rows += Row(gap = true)

        // VAT table from vatSummary.
        val vs = r.optJSONArray("vatSummary")
        if (vs != null && vs.length() > 0) {
            rows += Row(Texts.RECEIPT.vatRate, Texts.RECEIPT.vatBaseAndVat)
            for (i in 0 until vs.length()) {
                val v = vs.getJSONObject(i)
                val rate = v.optJSONObject("vat")?.optStr("vatRate") ?: ""
                rows += Row("  $rate%", "${money(v.optDouble("vatBase", 0.0))}   ${money(v.optDouble("vatAmount", 0.0))}")
            }
            rows += Row(rule = true)
        }

        // Footer: date, receipt number, cash register, OKP, receipt ID, then the QR.
        rows += Row(Texts.RECEIPT.date, r.optStr("issueDate"))
        rows += Row(Texts.RECEIPT.number, r.optStr("receiptNumber"))
        rows += Row(Texts.RECEIPT.register, r.optStr("cashRegisterCode"))
        rows += Row(Texts.RECEIPT.okp)
        r.optStr("okp").chunked(24).forEach { rows += Row(it) }
        rows += Row(Texts.RECEIPT.id)
        r.optStr("receiptId").chunked(24).forEach { rows += Row(it) }

        val qr = qrText?.takeIf { it.isNotBlank() } ?: r.optStr("receiptId").takeIf { it.isNotBlank() }
        if (qr != null) rows += Row(qr = qr)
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
