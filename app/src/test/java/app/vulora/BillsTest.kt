package app.vulora

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class BillsTest {
    private val date = dateAt(Instant.parse("2026-12-11T16:00:00Z").toEpochMilli()).toEpochDay()
    private val meal = Entry("meal", "EXPENSE", 2500, "w", null, date, "餐饮", "Cafe", "原本的标签")
    private val train = meal.copy(id = "train", day = date - 1, amount = 480, category = "交通")
    private val credit = meal.copy(id = "incoming", kind = "INCOME", amount = 1500)
    private val internal = meal.copy(id = "move", kind = "TRANSFER", toId = "x", amount = 10000)
    private val auto = Bill("out", "出去玩", date, 5)
    private val manual = Bill("manual", "=出游, 家人", null, 3)
    private val wallets = listOf(Wallet("w","Demo","BANK",10000), Wallet("x","Demo 2","CASH",0))
    private val records = listOf(credit, meal, internal, train)
    private val book = BillBook(listOf(auto, manual), listOf(
        BillMark(auto.id, credit.id, false), BillMark(manual.id, meal.id, true), BillMark(manual.id, train.id, true)))

    @Test fun twoDaysSharedBillPreservesAmountsAndOriginalFields() {
        val ledger = LedgerSnapshot(wallets, records)
        val result = ledger.copy(book = book)
        val selected = result.book.resolve(records).last()
        assertEquals(2980L, selected.spent)
        assertEquals(listOf(meal, train), selected.rows)
        assertEquals("原本的标签", selected.rows.first().tag)
        assertEquals(ledger.total(), result.total())
        assertEquals(ledger.monthly(java.time.YearMonth.from(today())), result.monthly(java.time.YearMonth.from(today())))
    }

    @Test fun autoCoversTheWholeLocalDateButNeverTomorrow() {
        val overnight = dateAt(Instant.parse("2026-12-12T16:00:00Z").toEpochMilli()).toEpochDay()
        val last = dateAt(Instant.parse("2026-12-12T15:59:59.999Z").toEpochMilli()).toEpochDay()
        val daily = BillBook(listOf(auto))
        val late = meal.copy(id = "late", amount = 1100, day = last)
        val tomorrow = late.copy(id = "new", day = overnight)
        assertEquals(0L, daily.resolve(emptyList()).single().spent)
        assertEquals(2500L, daily.resolve(records).single().spent)
        val result = daily.resolve(records + late + tomorrow).single()
        assertEquals(3600L, result.spent)
        assertEquals(listOf(credit, meal, internal, late), result.rows)
        assertFalse(result.rows.contains(tomorrow))
        assertEquals(1100L, daily.resolve(records.filterNot { it == meal } + late).single().spent)
    }

    @Test fun excludedCanRejoinWithoutDuplicatingAnAutomaticMember() {
        val excluded = BillBook(listOf(auto), listOf(BillMark(auto.id, meal.id, false)))
        val result = excluded.resolve(records).single()
        assertEquals(0L, result.spent)
        assertEquals(listOf(meal), result.excluded)
        val restored = excluded.copy(marks = listOf(BillMark(auto.id, meal.id, true)))
        assertEquals(2500L, restored.resolve(records).single().spent)
        assertEquals(1, restored.resolve(records).single().rows.count { it == meal })
        assertEquals(2500L, excluded.copy(marks = emptyList()).resolve(records).single().spent)
    }

    @Test fun onlySpendingCountsEvenWhenCreditsAndAdjustmentsAreShown() {
        val extra = listOf("REFUND","INTEREST","ADJUST").map { credit.copy(id = it, kind = it) }
        val result = BillBook(listOf(auto)).resolve(records + extra).single()
        assertEquals(6, result.rows.size)
        assertEquals(2500L, result.spent)
    }

    @Test fun malformedBillsCannotSilentlyCorruptRestoredLedger() {
        val ids = records.map { it.id }.toSet()
        book.validate(ids)
        assertThrows(IllegalArgumentException::class.java) { book.validate(emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { book.copy(bills = book.bills + auto.copy(id = "dup")).validate(ids) }
        assertThrows(IllegalArgumentException::class.java) { book.copy(marks = book.marks + book.marks.first()).validate(ids) }
    }

    @Test fun csvPreservesDaysAndMembershipIncludingExclusionsAndOldTags() {
        val snapshot = LedgerSnapshot(wallets, records, book)
        val csv = encodeCsv(snapshot)
        assertTrue(csv.contains("vulora_v4_myr"))
        assertTrue(csv.contains("'=出游"))
        assertEquals(snapshot, decodeCsv(csv))
        val old = snapshot.copy(book = BillBook())
        assertTrue(encodeCsv(old).contains("vulora_v3_myr"))
        assertEquals(old, decodeCsv(encodeCsv(old)))
    }
}

class BillActionsTest {
    private val day = today().toEpochDay()
    private val bill = Bill("day", "今天", day, 1L)
    private val dao = object : BillsDao() {
        val all = mutableListOf<Bill>()
        val links = mutableMapOf<Pair<String,String>,BillMark>()
        val dates = mapOf("today" to day, "yesterday" to day - 1L)
        override fun bills(): kotlinx.coroutines.flow.Flow<List<Bill>> = error("not observed")
        override fun marks(): kotlinx.coroutines.flow.Flow<List<BillMark>> = error("not observed")
        override suspend fun listBills(): List<Bill> = all.toList()
        override suspend fun listMarks(): List<BillMark> = links.values.toList()
        override suspend fun onDate(day: Long) = all.find { it.autoDay == day }
        override suspend fun clearBills() { all.clear(); links.clear() }
        override suspend fun insertBills(rows: List<Bill>) { all.addAll(rows) }
        override suspend fun setMarks(rows: List<BillMark>) { rows.forEach { links[it.billId to it.entryId] = it } }
        override suspend fun existing(ids: List<String>) = ids.count { it in dates }
        override suspend fun deleteBill(billId: String) { all.removeAll { it.id == billId } }
        override suspend fun unmark(billId: String, entryId: String) { links.remove(billId to entryId) }
        override suspend fun byId(id: String) = all.find { it.id == id }
        override suspend fun sameDayIds(ids: List<String>, day: Long) = ids.filter { dates[it] == day }
    }
    @Test fun sameDayOverrideIsReversibleAndManualLinksAreIdempotent() = kotlinx.coroutines.runBlocking {
        dao.create(bill, emptyList())
        dao.remove(bill.id, "today")
        assertEquals(listOf(BillMark(bill.id,"today",false)),dao.listMarks())
        dao.add(bill.id, listOf("today","yesterday","yesterday"))
        dao.add(bill.id, listOf("yesterday"))
        assertEquals(listOf(BillMark(bill.id,"yesterday",true)),dao.listMarks())
        dao.remove(bill.id,"yesterday")
        assertTrue(dao.listMarks().isEmpty())
    }

    @Test fun staleSelectionsAndASecondAutomaticBillAreRejected() = kotlinx.coroutines.runBlocking {
        dao.create(bill, emptyList())
        assertTrue(runCatching { dao.create(bill.copy(id = "duplicate"), emptyList()) }.isFailure)
        assertTrue(runCatching { dao.add(bill.id, listOf("today","missing")) }.isFailure)
        assertTrue(dao.listMarks().isEmpty())
        assertEquals(listOf(bill), dao.listBills())
    }
}
