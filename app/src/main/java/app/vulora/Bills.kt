package app.vulora

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

// A day is a Malaysia-local ledger date, not a rolling 24-hour interval.
// One automatic bill per date. Manual bills (autoDay = null) are unrestricted.
@Entity(tableName = "outings", indices = [Index(value = ["autoDay"], unique = true)])
data class Bill(
    @PrimaryKey val id: String,
    val title: String,
    val autoDay: Long?,
    val created: Long
)

@Entity(tableName = "outing_marks", primaryKeys = ["billId", "entryId"],
    foreignKeys = [
        ForeignKey(entity = Bill::class, parentColumns = ["id"], childColumns = ["billId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Entry::class, parentColumns = ["id"], childColumns = ["entryId"], onDelete = ForeignKey.CASCADE)
    ], indices = [Index("entryId")])
data class BillMark(val billId: String, val entryId: String, val included: Boolean)

data class BillContent(val bill: Bill, val rows: List<Entry>, val excluded: List<Entry>) {
    val spent = rows.filter { it.kind == Kind.EXPENSE.name }.sumOf(Entry::amount)
    fun caption() = bill.autoDay?.let { LocalDate.ofEpochDay(it).toString() + " · 整天" } ?: "自选流水"
}

// Manual inclusions and exclusions override the date rule. Resolve from the original
// ledger, never from a copied transaction or from the current month's filtered list.
data class BillBook(val bills: List<Bill> = emptyList(), val marks: List<BillMark> = emptyList()) {
    fun resolve(entries: List<Entry>): List<BillContent> {
        val byId = bills.associateBy(Bill::id)
        val auto = bills.filter { it.autoDay != null }.associateBy(Bill::autoDay)
        val overrides = marks.groupBy(BillMark::entryId)
        val members = bills.associate { it.id to arrayListOf<Entry>() }
        val removed = bills.associate { it.id to arrayListOf<Entry>() }
        for (row in entries) {
            val bucket = auto[row.day]?.id
            var defaultMember = bucket != null
            for (mark in overrides[row.id].orEmpty()) {
                if (mark.billId !in byId) continue
                if (mark.billId == bucket) defaultMember = false
                if (mark.included) members.getValue(mark.billId).add(row)
                else if (mark.billId == bucket) removed.getValue(mark.billId).add(row)
            }
            if (defaultMember) members.getValue(checkNotNull(bucket)).add(row)
        }
        return bills.map { BillContent(it, members.getValue(it.id), removed.getValue(it.id)) }
    }

    fun validate(entryIds: Set<String>) {
        val ids = bills.map { it.id }.toSet()
        val days = bills.mapNotNull { it.autoDay }
        require(ids.size == bills.size && days.distinct().size == days.size) { "账单编号或自动日期重复。" }
        bills.forEach { bill ->
            require(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}").matches(bill.id) &&
                bill.title.isNotBlank() && bill.title.length <= 40 && bill.created >= 0 &&
                (bill.autoDay == null || bill.autoDay in LocalDate.of(1900,1,1).toEpochDay()..today().toEpochDay())
            ) { "账单信息无效。" }
        }
        val pairs = mutableSetOf<Pair<String, String>>()
        require(marks.all { it.billId in ids && it.entryId in entryIds && pairs.add(it.billId to it.entryId) }) {
            "账单关联的流水不存在或重复。"
        }
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS outings (id TEXT NOT NULL, title TEXT NOT NULL, autoDay INTEGER, created INTEGER NOT NULL, PRIMARY KEY(id))")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_outings_autoDay ON outings(autoDay)")
        db.execSQL("CREATE TABLE IF NOT EXISTS outing_marks (billId TEXT NOT NULL, entryId TEXT NOT NULL, included INTEGER NOT NULL, PRIMARY KEY(billId, entryId), FOREIGN KEY(billId) REFERENCES outings(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(entryId) REFERENCES entries(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_outing_marks_entryId ON outing_marks(entryId)")
    }
}

@Dao
abstract class BillsDao {
    @Query("SELECT * FROM outings ORDER BY created DESC, id") abstract fun bills(): Flow<List<Bill>>
    @Query("SELECT * FROM outing_marks") abstract fun marks(): Flow<List<BillMark>>
    @Query("SELECT * FROM outings ORDER BY created DESC, id") abstract suspend fun listBills(): List<Bill>
    @Query("SELECT * FROM outing_marks") abstract suspend fun listMarks(): List<BillMark>
    @Query("SELECT * FROM outings WHERE autoDay = :day") abstract suspend fun onDate(day: Long): Bill?
    @Query("DELETE FROM outings") abstract suspend fun clearBills()
    @Insert abstract suspend fun insertBills(rows: List<Bill>)
    @Upsert abstract suspend fun setMarks(rows: List<BillMark>)
    @Query("SELECT COUNT(*) FROM entries WHERE id IN (:ids)") abstract suspend fun existing(ids: List<String>): Int
    @Query("DELETE FROM outings WHERE id = :billId") abstract suspend fun deleteBill(billId: String)
    @Query("DELETE FROM outing_marks WHERE billId = :billId AND entryId = :entryId")
    abstract suspend fun unmark(billId: String, entryId: String)
    @Query("SELECT * FROM outings WHERE id = :id") abstract suspend fun byId(id: String): Bill?

    @Transaction
    open suspend fun create(bill: Bill, ids: List<String>) {
        BillBook(listOf(bill)).validate(emptySet())
        if (bill.autoDay != null) {
            require(bill.autoDay == today().toEpochDay()) { "日期已变，请重新选择今天。" }
            require(onDate(bill.autoDay) == null) { "今天已有自动账单，请打开原账单。" }
        } else require(ids.isNotEmpty()) { "请至少选择一笔流水。" }
        insertBills(listOf(bill))
        if (ids.isNotEmpty()) add(bill.id, ids)
    }

    @Transaction
    open suspend fun add(billId: String, ids: List<String>) {
        val bill = requireNotNull(byId(billId)) { "账单已不存在。" }
        val selected = ids.distinct()
        require(selected.isNotEmpty() && selected.chunked(500).all { existing(it) == it.size }) {
            "流水已变化，请重新选择。"
        }
        // Don't pin an automatic member permanently just because it was selected again.
        val sameDay = if (bill.autoDay == null) emptySet() else
            selected.chunked(500).flatMap { sameDayIds(it, bill.autoDay) }.toSet()
        val additions = selected.filterNot { it in sameDay }.map { BillMark(billId, it, true) }
        if (additions.isNotEmpty()) setMarks(additions)
        sameDay.forEach { unmark(billId, it) }
    }

    @Query("SELECT id FROM entries WHERE id IN (:ids) AND day = :day")
    abstract suspend fun sameDayIds(ids: List<String>, day: Long): List<String>

    @Transaction
    open suspend fun remove(billId: String, entryId: String) {
        val bill = requireNotNull(byId(billId)) { "账单已不存在。" }
        if (bill.autoDay != null && sameDayIds(listOf(entryId), bill.autoDay).isNotEmpty())
            setMarks(listOf(BillMark(billId, entryId, false)))
        else unmark(billId, entryId)
    }
}
