package com.personal.invoicekeeper

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

// ============================================================================
// eKasa API
// ============================================================================

sealed class Lookup {
    class Found(val json: String) : Lookup()
    /** HTTP 200 with "receipt": null. */
    object NotFound : Lookup()
    /** Timeout, no connection, non-2xx or unreadable body. */
    class Error(val message: String) : Lookup()
}

object EkasaApi {
    private const val URL_FIND = "https://ekasa.financnasprava.sk/mdu/api/v1/opd/receipt/find"

    fun find(receiptId: String): Lookup {
        val conn = try {
            URL(URL_FIND).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return Lookup.Error(e.message ?: "cannot connect")
        }
        return try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept", "application/json")
            val body = JSONObject().put("receiptId", receiptId).toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) return Lookup.Error("HTTP $code")
            val text = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            val receipt = JSONObject(text).optJSONObject("receipt")
            if (receipt == null) Lookup.NotFound else Lookup.Found(text)
        } catch (e: IOException) {
            Lookup.Error(e.message ?: e.javaClass.simpleName)
        } catch (e: JSONException) {
            Lookup.Error("unreadable response")
        } finally {
            conn.disconnect()
        }
    }
}

// ============================================================================
// Response parsing
// ============================================================================

val SK_ZONE: TimeZone = TimeZone.getTimeZone("Europe/Bratislava")

class ReceiptInfo(val issuedAt: Long?, val storeName: String?, val ico: String?, val totalCents: Long?)

fun parseReceiptJson(json: String): ReceiptInfo {
    val r = JSONObject(json).getJSONObject("receipt")
    val org = r.optJSONObject("organization")
    val issued = r.optStringOrNull("issueDate")?.let { s ->
        try {
            SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.US).apply { timeZone = SK_ZONE }.parse(s)?.time
        } catch (e: Exception) {
            null
        }
    }
    val cents = if (r.isNull("totalPrice")) null else try {
        // via the JSON text, not the double, so 15.71 stays exactly 1571
        BigDecimal(r.get("totalPrice").toString()).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
    } catch (e: Exception) {
        null
    }
    return ReceiptInfo(
        issuedAt = issued,
        storeName = org?.optStringOrNull("name"),
        ico = org?.optStringOrNull("ico") ?: r.optStringOrNull("ico"),
        totalCents = cents,
    )
}

fun JSONObject.optStringOrNull(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

/** 1571 -> "15,71 €" */
fun formatCents(cents: Long?): String {
    if (cents == null) return ""
    return BigDecimal(cents).movePointLeft(2).setScale(2).toPlainString().replace('.', ',') + " €"
}

/** Standard receipt ID: "O-" + 32 hex chars. Anything else is rejected, never saved or looked up. */
private val ID_PATTERN = Regex("O-[0-9A-Fa-f]{32}")

/** Pull the receipt ID out of the QR text; falls back to the trimmed raw text. */
fun extractReceiptId(qrText: String): String =
    ID_PATTERN.find(qrText)?.value?.uppercase() ?: qrText.trim()

fun looksLikeReceiptId(id: String): Boolean = ID_PATTERN.matches(id)

// ============================================================================
// Store names, categories, file names
// ============================================================================

const val UNCATEGORIZED = "Uncategorized"

/** Name shown in the list: the user's short name if set, else the legal name. */
fun displayName(r: Receipt, rule: StoreRule?): String =
    rule?.shortName ?: r.storeName ?: if (r.status == Status.PENDING) "Pending" else "Unknown store"

/**
 * Category: manual pick, then the IČO rule, then the renamer's company list
 * (invoice_config.txt, keyed on the CamelCase company name). Null = uncategorized.
 */
fun effectiveCategory(r: Receipt, rule: StoreRule?, config: Map<String, String>): String? {
    r.category?.let { return it }
    rule?.category?.let { return it }
    val key = companyKey(r, rule) ?: return null
    return config[key]?.takeIf { it != DEFAULT_USAGE }
}

/** CamelCase company used in file names and as the renamer config key. */
fun companyKey(r: Receipt, rule: StoreRule?): String? =
    (rule?.shortName ?: r.storeName)?.let { parseCompany(it) }

/** File stem for a fetched receipt, using the renamer's rule, or null if data is missing. */
fun receiptStem(r: Receipt, rule: StoreRule?, config: Map<String, String>): String? {
    val issued = r.issuedAt ?: return null
    val cents = r.totalCents ?: return null
    val date = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = SK_ZONE }.format(issued)
    val company = companyKey(r, rule) ?: "Unknown"
    return buildStem(date, cents.toString(), company, effectiveCategory(r, rule, config) ?: DEFAULT_USAGE)
}

/** The renamer's company -> category file, shared with the receipt categories. */
fun loadConfig(ctx: Context): ConfigManager {
    val file = java.io.File(ctx.filesDir, "invoice_config.txt")
    if (!file.exists()) {
        try {
            ctx.assets.open("invoice_config.txt").use { input -> file.outputStream().use { input.copyTo(it) } }
        } catch (e: Exception) {
            // no bundled file: start empty
        }
    }
    return ConfigManager(file)
}

// ============================================================================
// Repository: save, schedule, retry, delete
// ============================================================================

object Receipts {

    enum class SaveResult { SAVED, ALREADY_SAVED, INVALID }

    /** Save the scanned ID first, then schedule the lookup. The ID is kept whatever the API does. */
    suspend fun addScanned(ctx: Context, qrText: String): SaveResult {
        val receiptId = extractReceiptId(qrText)
        if (!looksLikeReceiptId(receiptId)) return SaveResult.INVALID
        val dao = AppDb.get(ctx).dao()
        val inserted = dao.insert(Receipt(receiptId = receiptId, qrText = qrText.trim()))
        if (inserted == -1L) return SaveResult.ALREADY_SAVED
        schedule(ctx, receiptId, delayMs = 0, wifiOnly = true, policy = ExistingWorkPolicy.REPLACE)
        return SaveResult.SAVED
    }

    /** Manual retry: reset the counter and look up as soon as there is any network. */
    suspend fun retry(ctx: Context, receiptId: String) {
        val dao = AppDb.get(ctx).dao()
        val r = dao.get(receiptId) ?: return
        if (!looksLikeReceiptId(receiptId)) { // invalid IDs are never retried
            dao.update(r.copy(status = Status.FAILED, failReason = FailReason.INVALID, nextRetryAt = null))
            return
        }
        // nextRetryAt = now: the row shows "retry in a moment", not "waiting for Wi-Fi"
        dao.update(r.copy(status = Status.PENDING, failReason = null, tries = 0, nextRetryAt = System.currentTimeMillis()))
        schedule(ctx, receiptId, delayMs = 0, wifiOnly = false, policy = ExistingWorkPolicy.REPLACE)
    }

    suspend fun delete(ctx: Context, receiptId: String) {
        WorkManager.getInstance(ctx).cancelUniqueWork(workName(receiptId))
        AppDb.get(ctx).dao().delete(receiptId)
    }

    /** On app start: make sure every pending receipt still has its lookup queued. */
    suspend fun resumePending(ctx: Context) {
        val now = System.currentTimeMillis()
        for (r in AppDb.get(ctx).dao().byStatus(Status.PENDING)) {
            val delay = ((r.nextRetryAt ?: now) - now).coerceAtLeast(0)
            schedule(ctx, r.receiptId, delay, wifiOnly = r.tries == 0 && r.nextRetryAt == null, policy = ExistingWorkPolicy.KEEP)
        }
    }

    suspend fun setCategory(ctx: Context, r: Receipt, category: String?, alwaysForStore: Boolean, config: ConfigManager) {
        val dao = AppDb.get(ctx).dao()
        val clean = category?.let { cleanUsage(it) }
        val ico = r.ico
        if (alwaysForStore && ico != null) {
            val rule = dao.rule(ico) ?: StoreRule(ico)
            dao.putRule(rule.copy(category = clean))
            dao.update(r.copy(category = null)) // follow the rule from now on
            // keep the renamer's company list in step, so invoices from this store match too
            companyKey(r, rule)?.let { key -> if (clean != null) config.setUsage(key, clean) }
        } else {
            dao.update(r.copy(category = clean))
        }
    }

    suspend fun setShortName(ctx: Context, ico: String, shortName: String?) {
        val dao = AppDb.get(ctx).dao()
        val rule = dao.rule(ico) ?: StoreRule(ico)
        dao.putRule(rule.copy(shortName = shortName?.trim()?.takeIf { it.isNotEmpty() }))
    }

    fun workName(receiptId: String) = "fetch-$receiptId"

    fun schedule(ctx: Context, receiptId: String, delayMs: Long, wifiOnly: Boolean, policy: ExistingWorkPolicy) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<FetchWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(FetchWorker.KEY_ID to receiptId))
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(workName(receiptId), policy, req)
    }
}

/**
 * One lookup attempt.
 *  - Found: FETCHED, success notification.
 *  - 200 with receipt: null: FAILED (not found) after this single try, notification.
 *  - Network/server error: retry in 1 h, up to MAX_TRIES, then FAILED (no response), notification.
 * Retries are scheduled by hand (not WorkManager backoff) so the 1 h spacing is exact-ish and visible.
 */
class FetchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        const val KEY_ID = "receiptId"
        const val RETRY_DELAY_MS = 60 * 60 * 1000L
    }

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.success()
        val dao = AppDb.get(applicationContext).dao()
        val r = dao.get(id) ?: return Result.success()          // deleted meanwhile
        if (r.status != Status.PENDING) return Result.success()
        if (!looksLikeReceiptId(id)) {
            // saved by an older build before IDs were validated: don't call the API, don't retry
            dao.update(r.copy(status = Status.FAILED, failReason = FailReason.INVALID, nextRetryAt = null))
            return Result.success()
        }

        when (val res = EkasaApi.find(id)) {
            is Lookup.Found -> {
                val info = try { parseReceiptJson(res.json) } catch (e: Exception) { null }
                dao.update(
                    r.copy(
                        status = Status.FETCHED, failReason = null, nextRetryAt = null, rawJson = res.json,
                        issuedAt = info?.issuedAt, storeName = info?.storeName, ico = info?.ico,
                        totalCents = info?.totalCents,
                    )
                )
                val rule = info?.ico?.let { dao.rule(it) }
                val name = rule?.shortName ?: info?.storeName ?: id
                Notifier.notify(applicationContext, id, "Receipt found", "$name · ${formatCents(info?.totalCents)}")
            }
            Lookup.NotFound -> {
                dao.update(r.copy(status = Status.FAILED, failReason = FailReason.NOT_FOUND, nextRetryAt = null))
                Notifier.notify(
                    applicationContext, id, "Receipt not found",
                    "The ID is saved. Check it or rescan, then retry from the list.",
                )
            }
            is Lookup.Error -> {
                val tries = r.tries + 1
                if (tries >= MAX_TRIES) {
                    dao.update(r.copy(status = Status.FAILED, failReason = FailReason.NO_RESPONSE, tries = tries, nextRetryAt = null))
                    Notifier.notify(
                        applicationContext, id, "Receipt lookup failed",
                        "No response after $MAX_TRIES tries (${res.message}). The ID is saved; retry from the list.",
                    )
                } else {
                    val next = System.currentTimeMillis() + RETRY_DELAY_MS
                    dao.update(r.copy(tries = tries, nextRetryAt = next))
                    // APPEND_OR_REPLACE queues the retry behind this (still running) attempt, so it
                    // starts 1 h after this one finishes. REPLACE would cancel the running attempt.
                    Receipts.schedule(applicationContext, id, RETRY_DELAY_MS, wifiOnly = false, policy = ExistingWorkPolicy.APPEND_OR_REPLACE)
                }
            }
        }
        return Result.success()
    }
}

/** "Try 2/3 · next retry in ~45 min" style label for pending rows. */
fun pendingLabel(r: Receipt, now: Long = System.currentTimeMillis()): String {
    val attempt = r.tries + 1
    val next = r.nextRetryAt
    return when {
        next == null -> "Try $attempt/$MAX_TRIES · waiting for ${if (r.tries == 0) "Wi-Fi" else "network"}"
        else -> {
            val mins = ((next - now) / 60_000L).coerceAtLeast(0)
            val whenText = if (mins >= 55) "~1 h" else if (mins == 0L) "a moment" else "~$mins min"
            val what = if (attempt >= MAX_TRIES) "last retry" else "next retry"
            "Try $attempt/$MAX_TRIES · $what in $whenText"
        }
    }
}

fun failLabel(r: Receipt): String = when (r.failReason) {
    FailReason.NOT_FOUND -> "Failed · not found"
    FailReason.INVALID -> "Invalid ID"
    else -> "Failed · no response after ${r.tries} tries"
}

/** Start of the day (Slovak time) for grouping. */
fun dayStart(ms: Long): Long = Calendar.getInstance(SK_ZONE).apply {
    timeInMillis = ms
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis
