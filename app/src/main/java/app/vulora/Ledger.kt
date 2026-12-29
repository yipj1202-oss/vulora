package app.vulora

import android.app.Application
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

val malaysia = ZoneId.of("Asia/Kuala_Lumpur")
const val maxAmount = 99_999_999_999L
fun today() = LocalDate.now(malaysia)
fun dateAt(instant: Long) = Instant.ofEpochMilli(instant).atZone(malaysia).toLocalDate()
fun id() = UUID.randomUUID().toString()

fun parseSen(value: String): Long? {
    val text = value.trim()
    if (!Regex("""[+-]?(?:\d+|\d{1,3}(?:,\d{3})+)(?:\.\d{1,2})?""").matches(text)) return null
    return runCatching { BigDecimal(text.replace(",", "")).movePointRight(2).longValueExact() }
        .getOrNull()?.takeIf { it in -maxAmount..maxAmount }
}

fun amountText(value: Long): String = BigDecimal.valueOf(value, 2).toPlainString()
fun money(value: Long): String {
    val formatted = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))
        .format(BigDecimal.valueOf(value, 2).abs())
    return if (value < 0) "−RM $formatted" else "RM $formatted"
}

enum class WalletType(val label: String) { BANK("银行"), WALLET("电子钱包"), CASH("现金"), INVESTMENT("投资") }
enum class Kind(val label: String) {
    EXPENSE("支出"), INCOME("收入"), TRANSFER("内部转账"), INTEREST("利息"), REFUND("退款"), ADJUST("余额校准")
}
val categories = listOf(UNCLASSIFIED, "餐饮", "购物", "交通", "账单", "娱乐", "医疗", "教育", "薪资", "利息", "退款", "转账", "其他")

@Entity(tableName = "wallets", indices = [Index(value = ["name"], unique = true)])
data class Wallet(
    @PrimaryKey val id: String,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    val type: String,
    val opening: Long,
    @ColumnInfo(defaultValue = "0") val interestBasisPoints: Int = 0,
    @ColumnInfo(defaultValue = "0") val interestStart: Long = 0,
    @ColumnInfo(defaultValue = "0") val interestDays: Int = 0
)

@Entity(
    tableName = "entries",
    foreignKeys = [
        ForeignKey(entity = Wallet::class, parentColumns = ["id"], childColumns = ["walletId"]),
        ForeignKey(entity = Wallet::class, parentColumns = ["id"], childColumns = ["toId"])
    ],
    indices = [Index("walletId"), Index("toId"), Index("day")]
)
data class Entry(
    @PrimaryKey val id: String,
    val kind: String,
    val amount: Long,
    val walletId: String,
    val toId: String?,
    val day: Long,
    val category: String,
    val note: String,
    @ColumnInfo(defaultValue = "''") val tag: String = ""
) {
    fun delta(wallet: String): Long = when (wallet) {
        toId -> amount
        walletId -> if (kind == Kind.TRANSFER.name || kind == Kind.EXPENSE.name) -amount else amount
        else -> 0
    }
}

@Entity(tableName = "inbox")
data class InboxItem(
    @PrimaryKey val id: String,
    val source: String,
    val amount: Long,
    val kind: String,
    val direction: Int,
    val received: Long,
    val walletHint: String?,
    val handled: Boolean = false,
    @ColumnInfo(defaultValue = "''") val counterparty: String = "",
    @ColumnInfo(defaultValue = "0") val unmatched: Boolean = false
)

@Entity(tableName = "rules")
data class SourceRule(
    @PrimaryKey val source: String,
    val enabled: Boolean,
    val walletId: String?,
    val automatic: Boolean,
    val requiredText: String,
    val expenseText: String,
    val incomeText: String,
    @ColumnInfo(defaultValue = "0") val automaticTransfers: Boolean = false
)

data class DailySpending(val amount: Long, val count: Int)

fun LedgerSnapshot.dailySpending(day: LocalDate): DailySpending {
    val target = day.toEpochDay()
    val expenses = entries.filter { it.day == target && it.kind == Kind.EXPENSE.name }
    return DailySpending(expenses.sumOf(Entry::amount), expenses.size)
}

data class LedgerSnapshot(val wallets: List<Wallet>, val entries: List<Entry>, val book: BillBook = BillBook()) {
    fun balance(wallet: Wallet) = wallet.opening + entries.sumOf { it.delta(wallet.id) }
    fun total() = wallets.sumOf { balance(it) }

    fun monthly(month: YearMonth) = entries.filter {
        YearMonth.from(LocalDate.ofEpochDay(it.day)) == month
    }

    fun trend(month: YearMonth): List<Long> {
        val opening = wallets.sumOf(Wallet::opening)
        val first = month.atDay(1).toEpochDay()
        val daily = entries.groupBy(Entry::day).mapValues { (_, rows) -> rows.sumOf(Entry::net) }
        var balance = opening + daily.filterKeys { it < first }.values.sum()
        val days = if (month == YearMonth.from(today())) today().dayOfMonth else month.lengthOfMonth()
        return List(days) { offset ->
            balance += daily[first + offset] ?: 0L
            balance
        }
    }
}

fun Entry.net() = when (kind) {
    Kind.TRANSFER.name -> 0L
    Kind.EXPENSE.name -> -amount
    else -> amount
}
fun Entry.isIncome() = kind == Kind.INCOME.name || kind == Kind.INTEREST.name || kind == Kind.REFUND.name

@Dao
interface LedgerDao {
    @Query("SELECT * FROM wallets ORDER BY name COLLATE NOCASE") fun wallets(): Flow<List<Wallet>>
    @Query("SELECT * FROM entries ORDER BY day DESC, rowid DESC") fun entries(): Flow<List<Entry>>
    @Query("SELECT * FROM entries WHERE day = :day AND amount = :amount")
    suspend fun entriesWithAmount(day: Long, amount: Long): List<Entry>
    @Query("SELECT * FROM inbox WHERE handled = 0 ORDER BY received DESC") fun inbox(): Flow<List<InboxItem>>
    @Query("SELECT entries.id FROM entries JOIN inbox ON entries.id = 'auto_' || inbox.id WHERE inbox.handled = 1")
    fun reversibleEntries(): Flow<List<String>>
    @Query("SELECT * FROM payee_rules ORDER BY party") fun payees(): Flow<List<PayeeRule>>
    @Query("SELECT category FROM payee_rules WHERE party = :party") suspend fun categoryOf(party: String): String?
    @Upsert suspend fun rememberParty(rule: PayeeRule)
    @Query("DELETE FROM payee_rules WHERE party = :party") suspend fun forgetParty(party: String)
    @Query("SELECT * FROM entries WHERE id IN (:ids)") suspend fun byIds(ids: List<String>): List<Entry>
    @Update suspend fun updateBatch(rows: List<Entry>)
    @Query("SELECT * FROM rules") fun rules(): Flow<List<SourceRule>>
    @Query("SELECT * FROM wallets ORDER BY name COLLATE NOCASE") suspend fun walletList(): List<Wallet>
    @Query("SELECT * FROM entries ORDER BY day, rowid") suspend fun entryList(): List<Entry>
    @Query("SELECT * FROM inbox WHERE id = :id AND handled = 0") suspend fun pending(id: String): InboxItem?
    @Query("SELECT EXISTS(SELECT 1 FROM inbox WHERE id = :id AND handled = 1)") suspend fun isHandled(id: String): Boolean
    @Query("SELECT * FROM inbox WHERE handled = 0 AND kind = 'TRANSFER' AND received BETWEEN :start AND :end")
    suspend fun pendingTransfers(start: Long, end: Long): List<InboxItem>
    @Query("SELECT * FROM rules WHERE source = :source") suspend fun rule(source: String): SourceRule?
    @Query("SELECT EXISTS(SELECT 1 FROM wallets WHERE id = :id)") suspend fun hasWallet(id: String): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertInbox(item: InboxItem): Long
    @Upsert suspend fun saveWallet(wallet: Wallet)
    @Upsert suspend fun saveEntry(entry: Entry)
    @Upsert suspend fun saveRule(rule: SourceRule)
    @Insert suspend fun insertWallets(wallets: List<Wallet>)
    @Insert suspend fun insertEntries(entries: List<Entry>)
    @Query("UPDATE inbox SET handled = 1 WHERE id = :id") suspend fun handle(id: String)
    @Query("UPDATE inbox SET handled = 0 WHERE id = :id") suspend fun reopen(id: String)
    @Query("UPDATE rules SET walletId = NULL, automatic = 0, automaticTransfers = 0 WHERE walletId = :wallet") suspend fun resetRule(wallet: String)
    @Query("UPDATE rules SET walletId = NULL, automatic = 0, automaticTransfers = 0") suspend fun resetRules()
    @Query("UPDATE inbox SET walletHint = NULL WHERE walletHint = :wallet") suspend fun clearHint(wallet: String)
    @Query("UPDATE inbox SET walletHint = NULL") suspend fun clearHints()
    @Query("DELETE FROM wallets WHERE id = :id") suspend fun deleteWallet(id: String)
    @Query("DELETE FROM entries WHERE id = :id") suspend fun deleteEntry(id: String): Int
    @Query("DELETE FROM entries") suspend fun deleteEntries()
    @Query("DELETE FROM wallets") suspend fun deleteWallets()
}

@Database(entities = [Wallet::class, Entry::class, InboxItem::class, SourceRule::class, PayeeRule::class, Bill::class, BillMark::class], version = 7)
abstract class VuloraDb : RoomDatabase() {
    abstract fun dao(): LedgerDao
    abstract fun billsDao(): BillsDao
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE inbox ADD COLUMN counterparty TEXT NOT NULL DEFAULT ''")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE rules ADD COLUMN automaticTransfers INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE wallets ADD COLUMN interestBasisPoints INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE wallets ADD COLUMN interestStart INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE wallets ADD COLUMN interestDays INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE inbox ADD COLUMN unmatched INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE entries ADD COLUMN tag TEXT NOT NULL DEFAULT ''")
        db.execSQL("CREATE TABLE IF NOT EXISTS payee_rules (party TEXT NOT NULL, category TEXT NOT NULL, PRIMARY KEY(party))")
    }
}

class Ledger(private val db: VuloraDb, private val usePayees: () -> Boolean = { false }) {
    suspend fun applyBatch(edit: BatchChange) = db.withTransaction {
        val current = edit.before.map(Entry::id).chunked(500).flatMap { dao.byIds(it) }
        edit.validate(current)
        dao.updateBatch(edit.after)
    }

    val dao = db.dao()
    val billsDao = db.billsDao()
    private suspend fun readSnapshot() = LedgerSnapshot(dao.walletList(), dao.entryList(),
        BillBook(billsDao.listBills(), billsDao.listMarks()))
    suspend fun snapshot() = db.withTransaction { readSnapshot() }

    suspend fun saveWallet(wallet: Wallet) {
        validateWallet(wallet)
        dao.saveWallet(wallet)
    }

    suspend fun deleteWallet(wallet: Wallet) = db.withTransaction {
        require(dao.entryList().none { it.walletId == wallet.id || it.toId == wallet.id }) { "此账户还有流水，无法删除。" }
        dao.resetRule(wallet.id)
        dao.clearHint(wallet.id)
        dao.deleteWallet(wallet.id)
    }

    suspend fun saveRule(rule: SourceRule) = db.withTransaction {
        require(BankSource.entries.any { it.name == rule.source })
        require(!rule.automatic || rule.walletId != null)
        require(!rule.automaticTransfers || rule.automatic)
        require(listOf(rule.requiredText, rule.expenseText, rule.incomeText).all { it.length <= 80 })
        require(rule.walletId == null || dao.hasWallet(rule.walletId)) { "该账户已不存在。" }
        dao.saveRule(rule)
    }

    suspend fun post(entry: Entry, pendingIds: List<String> = emptyList(), rememberPayee: Boolean = false) = db.withTransaction {
        val wallets = dao.walletList()
        validateEntry(entry, wallets.map(Wallet::id).toSet())
        require(pendingIds.size <= 2 && pendingIds.distinct().size == pendingIds.size)
        val pending = pendingIds.map { id ->
            dao.pending(id) ?: error("该通知已经处理，请刷新后重试。")
        }
        if (pending.size == 2) {
            val (first, second) = pending.map {
                it.copy(walletHint = suggestedNotificationWallet(it, wallets, dao.rule(it.source)))
            }
            val (outgoing, incoming) = if (first.direction < 0) first to second else second to first
            require(possibleTransferPair(first, second) && entry.kind == Kind.TRANSFER.name &&
                entry.walletId == outgoing.walletHint && entry.toId == incoming.walletHint && entry.amount == outgoing.amount
            ) { "转账通知或对应账户已变更，请重新确认。" }
        }
        if (rememberPayee && usePayees() && entry.kind == Kind.EXPENSE.name) {
            val party = expenseParty(entry.note)
            if (party != null && entry.category !in listOf("", UNCLASSIFIED, "转账", "其他"))
                dao.rememberParty(PayeeRule(party, entry.category))
        }
        dao.saveEntry(entry)
        pendingIds.forEach { dao.handle(it) }
    }

    suspend fun undoAutomatic(entryId: String) = db.withTransaction {
        val fingerprint = entryId.removePrefix("auto_")
        require(fingerprint != entryId && dao.isHandled(fingerprint) && dao.deleteEntry(entryId) == 1) {
            "此流水已处理，请刷新后重试。"
        }
        dao.reopen(fingerprint)
    }

    suspend fun calibrate(wallet: Wallet, target: Long) = db.withTransaction {
        val current = dao.walletList().firstOrNull { it.id == wallet.id } ?: error("该账户已不存在。")
        val difference = target - (current.opening + dao.entryList().sumOf { it.delta(current.id) })
        if (difference != 0L) {
            val entry = Entry(id(), Kind.ADJUST.name, difference, current.id, null, today().toEpochDay(), "", "余额校准")
            validateEntry(entry, setOf(current.id))
            dao.saveEntry(entry)
        }
    }

    suspend fun capture(
        source: BankSource,
        key: String,
        posted: Long,
        allowAutomatic: Boolean,
        readText: () -> String
    ): CaptureResult = db.withTransaction {
        val rule = dao.rule(source.name)?.takeIf(SourceRule::enabled)
            ?: return@withTransaction CaptureResult(CaptureStatus.DISABLED)
        val text = readText()
        if (text.length > 2000) return@withTransaction CaptureResult(CaptureStatus.UNMATCHED)
        if (!containsMyrAmount(text)) return@withTransaction CaptureResult(CaptureStatus.NO_AMOUNT)
        val parsed = parseBankText(text, rule)
        if (parsed == null) {
            val amount = unmatchedReviewAmount(text, rule)
                ?: return@withTransaction CaptureResult(CaptureStatus.UNMATCHED)
            val observation = InboxItem(
                unmatchedNotificationId(source, key, posted), source.name, amount,
                Kind.EXPENSE.name, 0, posted, rule.walletId, unmatched = true
            )
            val stored = dao.insertInbox(observation) != -1L
            return@withTransaction CaptureResult(if (stored) CaptureStatus.UNMATCHED else CaptureStatus.DUPLICATE,
                addedToReview = stored)
        }
        val unmatchedId = unmatchedNotificationId(source, key, posted)
        if (dao.isHandled(unmatchedId)) return@withTransaction CaptureResult(CaptureStatus.DUPLICATE)
        dao.handle(unmatchedId) // A refreshed notification can now be classified.
        val fingerprint = notificationId(source, key, posted, parsed)
        val wallet = rule.walletId
        val candidate = InboxItem(
            fingerprint, source.name, parsed.amount, parsed.kind.name, parsed.direction, posted, wallet, false,
            parsed.counterparty.orEmpty()
        )
        var directKind = if (allowAutomatic) directEntryKind(rule, parsed) else null
        if (directKind != null && wallet != null &&
            dao.entriesWithAmount(dateAt(posted).toEpochDay(), parsed.amount).any { possibleLedgerDuplicate(candidate, it) }
        ) directKind = null
        if (directKind != null && parsed.kind == Kind.TRANSFER) {
            val recent = dao.pendingTransfers(posted - transferPairWindow, posted + transferPairWindow)
            if (recent.any { possibleTransferPair(candidate, it) }) directKind = null
        }
        val observation = candidate.copy(handled = directKind != null)
        if (dao.insertInbox(observation) == -1L) return@withTransaction CaptureResult(CaptureStatus.DUPLICATE)
        if (directKind != null && wallet != null) {
            val category = when {
                directKind == Kind.EXPENSE -> {
                    val party = normalizedParty(parsed.counterparty)
                    val saved = if (party != null && usePayees()) dao.categoryOf(party) else null
                    expenseSuggestion(source.name, parsed.counterparty, saved)
                }
                parsed.kind == Kind.TRANSFER -> "转账"
                directKind == Kind.INTEREST -> "利息"
                directKind == Kind.REFUND -> "退款"
                else -> notificationExpenseCategory(source.name, directKind, parsed.counterparty) ?: "其他"
            }
            val partyLabel = when {
                parsed.kind == Kind.TRANSFER && parsed.direction < 0 -> "转给"
                parsed.direction > 0 -> "来自"
                else -> "商户"
            }
            val note = parsed.counterparty?.let { "$partyLabel：$it · ${source.label}" } ?: source.label
            dao.saveEntry(Entry("auto_$fingerprint", directKind.name, parsed.amount, wallet, null,
                dateAt(posted).toEpochDay(), category, note))
        }
        CaptureResult(if (observation.handled) CaptureStatus.POSTED else CaptureStatus.PENDING, observation)
    }

    suspend fun restore(snapshot: LedgerSnapshot, savePrevious: (LedgerSnapshot) -> Unit) = db.withTransaction {
        validateSnapshot(snapshot)
        savePrevious(readSnapshot())
        billsDao.clearBills()
        dao.deleteEntries()
        dao.deleteWallets()
        dao.insertWallets(snapshot.wallets)
        dao.insertEntries(snapshot.entries)
        billsDao.insertBills(snapshot.book.bills)
        billsDao.setMarks(snapshot.book.marks)
        dao.resetRules()
        dao.clearHints()
    }
}

fun validateWallet(wallet: Wallet) {
    require(safeId.matches(wallet.id))
    require(wallet.name.isNotBlank() && wallet.name == wallet.name.trim() && wallet.name.length <= 60) { "请输入 1 至 60 字的账户名称。" }
    require(WalletType.entries.any { it.name == wallet.type })
    require(wallet.opening in -maxAmount..maxAmount)
    require(wallet.interestBasisPoints in 0..10_000)
    if (wallet.interestBasisPoints == 0) {
        require(wallet.interestStart == 0L && wallet.interestDays == 0)
    } else {
        require(wallet.interestDays in 1..365 &&
            wallet.interestStart in LocalDate.of(1900, 1, 1).toEpochDay()..today().toEpochDay())
    }
}

fun validateEntry(entry: Entry, wallets: Set<String>) {
    val kind = Kind.entries.firstOrNull { it.name == entry.kind } ?: error("无效的交易类型。")
    require(safeId.matches(entry.id))
    require(entry.walletId in wallets) { "请选择账户。" }
    require(entry.day in LocalDate.of(1900, 1, 1).toEpochDay()..today().toEpochDay()) { "请选择有效日期。" }
    require(entry.note.length <= 200 && entry.category.length <= 60 && entry.tag.length <= 40)
    if (kind == Kind.ADJUST) require(entry.amount != 0L && entry.amount in -maxAmount..maxAmount)
    else require(entry.amount in 1..maxAmount) { "金额必须大于零。" }
    if (kind == Kind.TRANSFER) {
        require(entry.toId != null && entry.toId in wallets && entry.walletId != entry.toId) { "请选择两个不同账户。" }
    } else require(entry.toId == null)
}

private val safeId = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")

fun validateSnapshot(snapshot: LedgerSnapshot) {
    val walletIds = snapshot.wallets.map(Wallet::id).toSet()
    require(walletIds.size == snapshot.wallets.size)
    require(snapshot.wallets.map { it.name.lowercase(Locale.ROOT) }.toSet().size == walletIds.size)
    require(snapshot.entries.map(Entry::id).toSet().size == snapshot.entries.size)
    snapshot.wallets.forEach(::validateWallet)
    snapshot.entries.forEach { validateEntry(it, walletIds) }
    snapshot.book.validate(snapshot.entries.map(Entry::id).toSet())
}

class VuloraApplication : Application() {
    val display by lazy { DisplayPreferences(this) }
    val ledger by lazy {
        Ledger(Room.databaseBuilder(this, VuloraDb::class.java, "vulora.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
            .build()) { display.enabled(DisplayOption.RULES) }
    }
}
