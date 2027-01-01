package com.personal.invoicekeeper

/**
 * Every text the app shows, in one place. Change the words on the right side freely.
 *
 *  - Plain texts:        val name = "text"
 *  - Texts with values:  fun name(n: Int) = "text with $n"   ($n, ${...} are filled in by the app)
 *  - Keep the quotes, and keep each $value you want to show.
 *
 * The app name on the home screen is set in AndroidManifest.xml (android:label).
 * The Slovak labels printed on the digital receipt are at the bottom, in RECEIPT.
 * File names (yyyyMMdd_cents_Company_category.pdf) follow the naming rule and aren't texts.
 */
object Texts {

    // ---------------------------------------------------------------- general
    val ok = "OK"
    val cancel = "Cancel"
    val save = "Save"
    val delete = "Delete"
    val open = "Open"
    val share = "Share"
    val back = "Back"
    val retry = "Retry"
    val uncategorized = "Uncategorized"

    /** "1 receipt" / "5 receipts" */
    fun receipts(n: Int) = if (n == 1) "1 receipt" else "$n receipts"

    // ---------------------------------------------------------------- bottom bar
    val tabScan = "Scan"
    val tabReceipts = "Receipts"
    val tabInvoices = "Invoices"

    // ---------------------------------------------------------------- scan screen
    val scanTitle = "Scan receipt"
    val scanHint = "Point at the QR code on the receipt"
    val torch = "Extra Light"
    val fromImage = "From image"
    val imageUnreadable = "Image not  muy bueno :("
    val imageNoQr = "No QR code found !"

    val scanSaving = "Saving…"
    val scanSaved = "Receipt saved :)"
    val scanAlreadySaved = "Already saved"
    val scanLookupFailed = "Lookup failed"
    val scanFound = "Found and stored on this phone. Yipee!"
    fun scanFailedBody(reason: String) = "$reason. The ID is saved; retry it from Receipts."
    fun scanPendingBody(state: String) = "ID saved. $state. You'll get a notification."
    val openReceipts = "Open receipts"
    val scanNext = "Scan next ->"

    val invalidTitle = "Not a valid receipt QR code"
    val invalidBody = "Not a valid e-kasa receipt! O-D56F0322…62D1D8A (O- and 32 characters). This code wasn't saved."
    fun invalidScanned(text: String) = "Scanned: $text"
    val scanAgain = "Scan again"

    val cameraNeeded = "Camera access is needed to scan"
    val cameraOrImage = "Or use 'From image' below."
    val allowCamera = "Allow camera"

    // ---------------------------------------------------------------- receipts list
    val receiptsTitle = "Receipts"
    val export = "Exportovať"
    val noReceiptsTitle = "No receipts yet"
    val noReceiptsBody = "Scan a receipt's QR code on the Scan tab."
    fun needAttention(n: Int) = if (n == 1) "1 receipt needs attention" else "$n receipts need attention"
    val showingProblems = "Showing receipts without data"
    val review = "Review"
    val showAll = "Show all"
    val pendingName = "Pending"
    val unknownStore = "Unknown store"

    // receipt states (chips)
    fun tryWaiting(attempt: Int, max: Int, wifi: Boolean) = "Try $attempt/$max · waiting for ${if (wifi) "Wi-Fi" else "network"}"
    fun tryNext(attempt: Int, max: Int, last: Boolean, inText: String) = "Try $attempt/$max · ${if (last) "last retry" else "next retry"} in $inText"
    val inAboutHour = "~1 h"
    val inMoment = "a moment"
    fun inMinutes(m: Long) = "~$m min"
    val failedNotFound = "Failed · not found"
    val failedInvalid = "Invalid ID"
    fun failedNoResponse(tries: Int) = "Failed · no response after $tries tries"

    // ---------------------------------------------------------------- receipt sheet
    val receiptWithoutData = "Receipt without data"
    val scannedPrefix = "Scanned "
    val sectionCategory = "Category"
    val sectionStoreName = "Store name"
    val sectionReceipt = "Receipt"
    val sectionReceiptId = "Receipt ID"
    val pendingInfo = "The lookup runs in the background. You'll get a notification with the result."
    val tryNow = "Try now"
    val invalidIdTitle = "Not a valid receipt ID"
    val invalidIdBody = "A receipt ID is O- followed by 32 characters. This one isn't, so it can't be looked up. Delete it and scan the QR code again."
    val notFoundBody = "The tax office has no receipt with this ID. It may be too new, or the QR code was read wrong. Retry later or scan it again."
    fun noResponseBody(tries: Int) = "The server didn't answer after $tries tries. Check the connection and retry."
    val deleteReceipt = "Delete receipt"
    val deleteTitle = "Delete this receipt?"
    val deleteBody = "It is removed from this phone. This can't be undone."

    val newCategory = "New category"
    val newChip = "New"
    val categoryPlaceholder = "e.g. household"
    fun alwaysFor(store: String) = "Always for $store"
    val alwaysForThisStore = "Always for this store"
    fun alwaysForBody(store: String) = "Future receipts from $store get it too"
    val shortNamePlaceholder = "Short name"
    val shortNameHelp = "Shown in the list and used in file names"
    val showReceipt = "Show receipt"
    val hideReceipt = "Hide receipt"

    // ---------------------------------------------------------------- export
    val exportTitle = "Export receipts"
    val exportSubtitle = "One A4 PDF per receipt and an index, zipped."
    val presetLastMonth = "Last month"
    val presetThisMonth = "This month"
    val presetPrevMonth = "Previous month"
    val presetCustom = "Custom"
    val noneInRange = "No receipts in this range"
    fun exportCounts(ready: Int, skipped: Int) = "$ready to export · $skipped without data (listed in index.txt)"
    fun lookUpPending(n: Int) = "Look up $n pending now"
    fun exportButton(n: Int) = "Export ${receipts(n)}"
    val creatingPdfs = "Creating PDFs…"
    fun exportedTitle(n: Int) = "${receipts(n)} exported"
    fun savedTo(where: String) = "Saved to $where"
    fun skippedSeeIndex(n: Int) = "$n skipped, see index.txt"
    val exportFailed = "Export failed"
    val shareExport = "Share export"
    val noAppToOpen = "No app can open this. Find it with a file manager."

    // export: index.txt inside the zip
    fun indexHeader(from: String, to: String) = "Receipts $from – $to"
    val indexNotExported = "Not exported (no receipt data)"
    val indexScanned = "scanned"
    val indexPending = "pending"
    val indexCouldNotRender = "could not render"

    // ---------------------------------------------------------------- notifications
    val channelName = "Receipts"
    val channelDescription = "Receipt lookups and exports"
    val notifFound = "Receipt found"
    val notifNotFound = "Receipt not found"
    val notifNotFoundBody = "The ID is saved. Check it or rescan, then retry from the list."
    val notifFailed = "Receipt lookup failed"
    fun notifFailedBody(tries: Int, error: String) = "No response after $tries tries ($error). The ID is saved; retry from the list."
    val notifExportReady = "Export ready"
    fun notifExportBody(n: Int, where: String) = "${receipts(n)} saved to $where"

    // ---------------------------------------------------------------- invoices (renamer)
    val invoicesTitle = "Invoices"
    val more = "More"
    val undoLastRename = "Undo last rename"
    val companyCategories = "Company categories"
    val changeFolder = "Change folder "
    val preview = "Preview"
    val rename = "Rename"
    fun renameN(n: Int) = "Rename $n"
    fun readingProgress(i: Int, n: Int) = "Reading $i of $n…"
    val undoTitle = "Undo last rename?"
    fun undoBody(n: Int, time: String) = "Restore the original names of $n file(s) renamed on $time."
    val undo = "Undo"
    val nothingToUndo = "Nothing to undo"
    fun renamedN(n: Int) = if (n == 1) "Renamed 1 file" else "Renamed $n files"
    fun restored(ok: Int, failed: Int) = "Restored $ok" + if (failed > 0) ", $failed couldn't be restored (moved, missing or name in use)" else ""
    fun undoFailed(error: String) = "Undo failed: $error"
    fun error(error: String) = "Error: $error"
    val folderAccessFailed = "Couldn't get lasting access to that folder."

    val noFolderTitle = "Rename invoice PDFs"
    val noFolderBody = "Pick the folder with your invoice PDFs. Each file gets a name like\n20260105_1571_Klas_household.pdf"
    val chooseFolder = "Choose folder"
    val internalStorage = "Internal storage"
    val change = "Change"
    val statPdfs = "PDFs"
    val statRenamed = "renamed"
    val statToRename = "to rename"
    val statOk = "already OK"
    val statSkipped = "skipped"

    // file states
    val fileWillRename = "Will rename"
    val fileRenamed = "Renamed"
    val fileOk = "OK"
    val fileSkipped = "Skipped"
    // why a file was skipped or got a suffix
    val noteNoText = "no text in PDF"
    val noteNoDate = "date not found"
    val noteNoAmount = "amount not found"
    val noteNoCompany = "company not found"
    fun noteCannotRead(error: String?) = "cannot read PDF ($error)"
    val noteSuffix = "duplicate name, suffix added"
    val noteRenameFailed = "rename failed"

    val categoriesHelp = "Used in invoice and receipt file names. Tap to change."
    val noCompanies = "No companies yet. They appear after the first preview."
    val categoryLabel = "Category"

    // ---------------------------------------------------------------- printed on the digital receipt
    object RECEIPT {
        val ico = "IČO"
        val dic = "DIČ"
        val icDph = "IČ DPH"
        val unit = "Prevádzka:"
        val total = "CELKOM"
        val vatRate = "Sadzba"
        val vatBaseAndVat = "Základ     DPH"
        val date = "Dátum:"
        val number = "Doklad č.:"
        val register = "Pokladnica:"
        val okp = "OKP:"
        val id = "ID:"
    }
}
