package com.kosh.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.Upsert
import com.kosh.app.core.AssetKind
import com.kosh.app.core.Category
import com.kosh.app.core.Channel
import com.kosh.app.core.Direction
import com.kosh.app.core.Side
import com.kosh.app.core.Trade
import com.kosh.app.core.TxnLite
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

enum class Source(val label: String) { SMS("SMS"), EMAIL("E-mail"), NOTIFICATION("UPI app"), STATEMENT("Statement"), MANUAL("Added by you") }

@Entity(tableName = "txn", indices = [Index("date"), Index(value = ["sourceId"], unique = true)])
data class TxnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: LocalDate,
    val amountPaise: Long,
    val direction: Direction,
    val channel: Channel,
    val merchant: String,
    val category: Category,
    val account: String? = null,
    val ref: String? = null,
    val source: Source,
    /** Source plus message id or content hash: the same message is never stored twice. */
    val sourceId: String,
    /** The alert or statement line (max 500 characters), shown so the person can check it. */
    val raw: String = "",
    val note: String = "",
    val chargeReason: String? = null,
    val autopay: Boolean = false,
    val foreign: Boolean = false,
    val balancePaise: Long? = null,
) {
    fun lite() = TxnLite(merchant, date, amountPaise, direction, category, autopay, chargeReason)
}

enum class InstitutionType(val label: String) { BANK("Bank account"), CARD("Credit card"), BROKER("Broker / demat"), FUND("Mutual funds (CAS)"), OTHER("Other") }

/** A bank, card issuer, broker or fund registrar whose e-mails and statements the app reads. */
@Entity(tableName = "institution")
data class InstitutionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: InstitutionType,
    /** Comma-separated sender addresses/domains (e-mail) and sender IDs (SMS), e.g. "hdfcbank.net, HDFCBK". */
    val senders: String,
    val last4: String = "",
    /** The statement password itself is in [com.kosh.app.service.SecretStore], never here. */
    val hasPassword: Boolean = false,
    val enabled: Boolean = true,
) {
    fun matches(sender: String): Boolean = senders.split(',').map { it.trim().lowercase() }.filter { it.length >= 3 }.any { sender.lowercase().contains(it) }
}

@Entity(tableName = "trade", indices = [Index(value = ["date", "key", "side", "qty", "price"], unique = true)])
data class TradeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: LocalDate, val key: String, val name: String, val kind: AssetKind, val side: Side,
    val qty: Double, val price: Double, val source: String,
) {
    fun core() = Trade(date, key, name, kind, side, qty, price, source)
}

/** Latest statement value of a holding (units the depository or fund registrar holds). */
@Entity(tableName = "holding")
data class HoldingEntity(
    @PrimaryKey val key: String,
    val name: String, val kind: AssetKind, val units: Double, val price: Double,
    val valuePaise: Long, val costPaise: Long?, val asOf: LocalDate,
)

/** Latest market price (NSE close or AMFI NAV). [symbol] is the NSE symbol, editable by the person. */
@Entity(tableName = "price")
data class PriceEntity(@PrimaryKey val key: String, val symbol: String, val price: Double?, val asOf: LocalDate?)

@Entity(tableName = "bill")
data class BillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String, val dueDate: LocalDate, val totalDuePaise: Long, val minDuePaise: Long?,
    val paid: Boolean = false, val reminded: Boolean = false,
)

@Entity(tableName = "budget")
data class BudgetEntity(@PrimaryKey val category: Category, val limitPaise: Long)

/** The person's own category for a merchant; applied to past and future payments. */
@Entity(tableName = "rule")
data class RuleEntity(@PrimaryKey val merchantKey: String, val category: Category)

/** A statement or attachment already read, so it isn't read twice. */
@Entity(tableName = "doc")
data class DocEntity(@PrimaryKey val hash: String, val name: String, val kind: String, val importedOn: LocalDate, val rows: Int)

class Converters {
    @TypeConverter fun toDate(v: Long?): LocalDate? = v?.let(LocalDate::ofEpochDay)
    @TypeConverter fun fromDate(d: LocalDate?): Long? = d?.toEpochDay()
}

@Dao
interface TxnDao {
    @Query("SELECT * FROM txn ORDER BY date DESC, id DESC") fun all(): Flow<List<TxnEntity>>
    @Query("SELECT * FROM txn WHERE id = :id") suspend fun get(id: Long): TxnEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(t: TxnEntity): Long
    @Update suspend fun update(t: TxnEntity)
    @Query("DELETE FROM txn WHERE id = :id") suspend fun delete(id: Long)
    /** Same payment already captured from another source (SMS + e-mail + statement)? */
    @Query("SELECT COUNT(*) FROM txn WHERE date BETWEEN :from AND :to AND amountPaise = :amount AND direction = :dir AND source != :source AND (:account IS NULL OR account IS NULL OR account = :account)")
    suspend fun twins(from: LocalDate, to: LocalDate, amount: Long, dir: Direction, source: Source, account: String?): Int
    @Query("SELECT COUNT(*) FROM txn WHERE ref = :ref AND amountPaise = :amount") suspend fun byRef(ref: String, amount: Long): Int
    @Query("UPDATE txn SET category = :cat WHERE merchant = :merchant") suspend fun recategorize(merchant: String, cat: Category)
}

@Dao
interface InvestDao {
    @Query("SELECT * FROM trade ORDER BY date") fun trades(): Flow<List<TradeEntity>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertTrades(t: List<TradeEntity>): List<Long>
    @Query("SELECT * FROM holding") fun holdings(): Flow<List<HoldingEntity>>
    @Query("SELECT * FROM holding") suspend fun holdingsNow(): List<HoldingEntity>
    @Query("SELECT * FROM holding WHERE `key` = :key") suspend fun holding(key: String): HoldingEntity?
    @Upsert suspend fun upsertHolding(h: HoldingEntity)
    @Query("SELECT * FROM price") fun prices(): Flow<List<PriceEntity>>
    @Query("SELECT * FROM price") suspend fun pricesNow(): List<PriceEntity>
    @Upsert suspend fun upsertPrice(p: PriceEntity)
    @Query("SELECT * FROM trade") suspend fun tradesNow(): List<TradeEntity>
}

@Dao
interface MiscDao {
    @Query("SELECT * FROM institution ORDER BY name") fun institutions(): Flow<List<InstitutionEntity>>
    @Query("SELECT * FROM institution") suspend fun institutionsNow(): List<InstitutionEntity>
    @Upsert suspend fun upsertInstitution(i: InstitutionEntity): Long
    @Query("DELETE FROM institution WHERE id = :id") suspend fun deleteInstitution(id: Long)

    @Query("SELECT * FROM bill ORDER BY paid, dueDate") fun bills(): Flow<List<BillEntity>>
    @Query("SELECT * FROM bill WHERE paid = 0") suspend fun openBills(): List<BillEntity>
    @Upsert suspend fun upsertBill(b: BillEntity)
    @Query("SELECT COUNT(*) FROM bill WHERE name = :name AND dueDate = :due") suspend fun billExists(name: String, due: LocalDate): Int

    @Query("SELECT * FROM budget") fun budgets(): Flow<List<BudgetEntity>>
    @Upsert suspend fun upsertBudget(b: BudgetEntity)
    @Query("DELETE FROM budget WHERE category = :c") suspend fun deleteBudget(c: Category)

    @Query("SELECT * FROM rule") suspend fun rules(): List<RuleEntity>
    @Upsert suspend fun upsertRule(r: RuleEntity)

    @Query("SELECT COUNT(*) FROM doc WHERE hash = :hash") suspend fun docSeen(hash: String): Int
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun addDoc(d: DocEntity)
}

@Database(
    entities = [TxnEntity::class, InstitutionEntity::class, TradeEntity::class, HoldingEntity::class, BillEntity::class, BudgetEntity::class, RuleEntity::class, DocEntity::class, PriceEntity::class],
    version = 1, exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class KoshDb : RoomDatabase() {
    abstract fun txns(): TxnDao
    abstract fun invest(): InvestDao
    abstract fun misc(): MiscDao

    companion object { const val NAME = "kosh.db" }
}
