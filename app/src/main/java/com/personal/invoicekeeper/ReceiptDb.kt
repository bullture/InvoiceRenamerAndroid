package com.personal.invoicekeeper

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

object Status {
    const val PENDING = "PENDING"
    const val FETCHED = "FETCHED"
    const val FAILED = "FAILED"
}

object FailReason {
    /** API answered 200 with receipt: null. Fails after one try. */
    const val NOT_FOUND = "not_found"
    /** Timeouts, no connection, non-2xx: failed after MAX_TRIES. */
    const val NO_RESPONSE = "no_response"
    /** ID isn't in the standard format (only rows saved by older builds): never looked up. */
    const val INVALID = "invalid_id"
}

const val MAX_TRIES = 3

@Entity(tableName = "receipts")
data class Receipt(
    @PrimaryKey val receiptId: String,
    val status: String = Status.PENDING,
    val failReason: String? = null,
    /** Lookup attempts that ended in a network/server error. */
    val tries: Int = 0,
    /** Epoch ms of the next scheduled retry, null while waiting for the first (Wi-Fi) try. */
    val nextRetryAt: Long? = null,
    val scannedAt: Long = System.currentTimeMillis(),
    /** Filled from the API response. */
    val issuedAt: Long? = null,
    val storeName: String? = null,
    val ico: String? = null,
    val totalCents: Long? = null,
    val rawJson: String? = null,
    /** Manual per-receipt category; overrides the store rule. */
    val category: String? = null,
    /** Exact scanned QR text, used to rebuild the QR in the PDF (null for rows saved before v2). */
    val qrText: String? = null,
) {
    /** Date used for sorting and grouping: purchase time once known, scan time before that. */
    val sortTime: Long get() = issuedAt ?: scannedAt
}

/** Per-store rule, keyed on IČO: short display/file name and default category. */
@Entity(tableName = "store_rules")
data class StoreRule(
    @PrimaryKey val ico: String,
    val shortName: String? = null,
    val category: String? = null,
)

@Dao
interface ReceiptDao {
    @Query("SELECT * FROM receipts")
    fun observeAll(): Flow<List<Receipt>>

    @Query("SELECT * FROM receipts WHERE receiptId = :id")
    suspend fun get(id: String): Receipt?

    @Query("SELECT * FROM receipts WHERE status = :status")
    suspend fun byStatus(status: String): List<Receipt>

    @Query("SELECT * FROM receipts")
    suspend fun all(): List<Receipt>

    /** Returns -1 if the receipt already exists (no duplicate rows for a rescan). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(r: Receipt): Long

    @Update
    suspend fun update(r: Receipt)

    @Query("DELETE FROM receipts WHERE receiptId = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM store_rules")
    fun observeRules(): Flow<List<StoreRule>>

    @Query("SELECT * FROM store_rules")
    suspend fun rules(): List<StoreRule>

    @Query("SELECT * FROM store_rules WHERE ico = :ico")
    suspend fun rule(ico: String): StoreRule?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRule(rule: StoreRule)
}

/** v2 adds the scanned QR text. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE receipts ADD COLUMN qrText TEXT")
    }
}

@Database(entities = [Receipt::class, StoreRule::class], version = 2, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): ReceiptDao

    companion object {
        @Volatile private var instance: AppDb? = null

        fun get(ctx: Context): AppDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, "receipts.db")
                .addMigrations(MIGRATION_1_2)
                .build().also { instance = it }
        }
    }
}
