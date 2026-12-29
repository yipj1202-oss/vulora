package app.vulora

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class LedgerOptionsTest {
    private val day = LocalDate.of(2026, 11, 3)
    private val w = Wallet("w", "Demo", "BANK", 50000)
    private val x = Wallet("x", "Other", "CASH", 0)
    private val expense = Entry("a", "EXPENSE", 3000, w.id, null, day.toEpochDay(), "餐饮", "Demo")
    private val earlier = expense.copy(id = "b", amount = 700, day = expense.day - 1, category = "购物")
    private val credit = expense.copy(id = "c", amount = 2000, kind = "INCOME", category = "薪资")
    private val pb = SourceRule("MYPB", true, w.id, true, "", "", "", true)

    @Test fun netIsSignedAndInternalMovementsDoNotCount() {
        val transfer = expense.copy(id = "d", kind = "TRANSFER", toId = x.id)
        val adjustment = expense.copy(id = "e", kind = "ADJUST", amount = -600L)
        val s = LedgerSnapshot(listOf(w, x), listOf(expense, credit, transfer, adjustment, earlier))
        val d = s.dayTotals(day)
        assertEquals(DailySpending(3000, 1), d.spent)
        assertEquals(DailySpending(2000, 1), d.received)
        assertEquals(DailySpending(-1000, 2), d.net)
        assertEquals(47700L, s.total())
        assertEquals(-700L, s.dayTotals(day.minusDays(1)).net.amount)
        assertEquals(0L, s.dayTotals(day.plusDays(1)).net.amount)
    }

    @Test fun netUsesTheExistingToggleAndShowsASignExceptForZero() {
        val option = DisplayOption.valueOf("GROSS")
        val incomeOnly = LedgerSnapshot(listOf(w), listOf(credit))
        val balanced = incomeOnly.copy(entries = listOf(credit, expense.copy(amount = credit.amount)))
        val deficit = incomeOnly.copy(entries = listOf(credit, expense))
        assertEquals("+RM 20.00", option.formatAmount(incomeOnly.dayTotals(day).net.amount))
        assertEquals("RM 0.00", option.formatAmount(balanced.dayTotals(day).net.amount))
        assertEquals("−RM 10.00", option.formatAmount(deficit.dayTotals(day).net.amount))
        assertEquals("RM 30.00", DisplayOption.SPENT.formatAmount(expense.amount))
        assertEquals("RM 20.00", DisplayOption.RECEIVED.formatAmount(credit.amount))
    }

    @Test fun countsActualRefundAndCreditedInterestButNotPreview() {
        val s = LedgerSnapshot(listOf(w.copy(interestBasisPoints = 450, interestStart = day.toEpochDay(), interestDays = 20)),
            listOf(credit.copy(kind = "INTEREST", amount = 13), expense.copy(kind = "REFUND", amount = 36)))
        assertEquals(DailySpending(49, 2), s.dayTotals(day).received)
        assertEquals(DailySpending(49, 2), s.dayTotals(day).net)
        assertEquals(0L, s.dayTotals(day.plusDays(1)).net.amount)
        assertEquals(0L, s.dayTotals(day.plusDays(1)).received.amount)
    }

    @Test fun dateGroupsKeepOrderAndNeverIntroduceLedgerRows() {
        val rows = listOf(expense, credit, earlier)
        val groups = rows.forDisplay(true)
        assertEquals(listOf(expense.day, earlier.day), groups.map { it.day })
        assertEquals(rows, groups.flatMap { it.rows })
        assertEquals(rows, rows.forDisplay(false).single().rows)
        assertEquals(day, dateAt(day.atStartOfDay(malaysia).toInstant().toEpochMilli()))
        assertEquals(day.minusDays(1), dateAt(day.atStartOfDay(malaysia).toInstant().toEpochMilli() - 1))
    }

    @Test fun selectingAcrossDaysPreservesAmountsAndOriginalsAndIsReversible() {
        val rows = listOf(expense, earlier)
        val tag = rows.batchChange(null, "Pavilion 出游")
        tag.validate(rows)
        assertEquals(3700L, tag.total)
        assertEquals(listOf("餐饮", "购物"), tag.after.map { it.category })
        assertEquals(listOf("Pavilion 出游", "Pavilion 出游"), tag.after.map { it.tag })
        val both = tag.after.batchChange("娱乐", null)
        assertEquals(1, both.after.map { it.category }.distinct().size)
        assertEquals(tag.after.map { it.note }, both.after.map { it.note })
        assertEquals(tag.total, both.total)
        both.reverse().validate(both.after)
        assertEquals(rows, tag.reverse().after)
        assertEquals(rows, tag.after.batchChange(null, "").after)
    }

    @Test fun staleOrDestructiveBatchNeverCommits() {
        val rows = listOf(expense, earlier)
        val batch = rows.batchChange("交通", null)
        assertThrows(IllegalArgumentException::class.java) { batch.validate(listOf(expense)) }
        assertThrows(IllegalArgumentException::class.java) { batch.validate(listOf(expense.copy(amount = 6), earlier)) }
        assertThrows(IllegalArgumentException::class.java) { batch.copy(after = listOf(expense.copy(amount = 9), earlier)).validate(rows) }
        assertThrows(IllegalArgumentException::class.java) { listOf(expense, credit).batchChange("餐饮", null) }
        assertThrows(IllegalArgumentException::class.java) { batch.reverse().validate(rows) }
    }

    @Test fun oldAndTaggedCsvRoundTrip() {
        val legacy = LedgerSnapshot(listOf(w), listOf(expense))
        assertTrue(encodeCsv(legacy).contains("vulora_v1_myr"))
        assertEquals(legacy, decodeCsv(encodeCsv(legacy)))
        val tagged = LedgerSnapshot(listOf(w), listOf(expense.copy(tag = "=a,出游"), earlier.copy(tag = "聚会")))
        assertTrue(encodeCsv(tagged).contains("vulora_v3_myr"))
        assertEquals(tagged, decodeCsv(encodeCsv(tagged)))
    }

    @Test fun reportsExposeUncertainQrWithoutCallingItFoodOrDroppingIt() {
        val qr = expense.copy(category = "转账", note = "转给：A Person · Maybank / MAE")
        assertEquals("a person", expenseParty(qr.note))
        assertNull(expenseParty("A Person"))
        assertEquals(UNCLASSIFIED, expenseSuggestion("MAE", "A Person", null))
        assertEquals("餐饮", expenseSuggestion("MAE", "A Person", "餐饮"))
        assertEquals(UNCLASSIFIED, expenseSuggestion("MAE", "KFC Friends", null))
        assertEquals("餐饮", expenseSuggestion("MAE", "KFC", null))
        assertEquals("交通", expenseSuggestion("TNG", "EV2 OTA Reload", "餐饮"))
        assertNull(normalizedParty("DUITNOW QR"))
        assertEquals(mapOf(UNCLASSIFIED to 3000L, "购物" to 700L), listOf(qr, earlier, credit).expenseTotals())
        assertEquals("转账", qr.category)
    }

    @Test fun myPbIsSourceBoundAndRequiresManualReview() {
        assertEquals("com.pbb.mypb", BankSource.MYPB.packageName)
        val text = "MyPB\nPayment successful: RM30.00 paid to Example Cafe. Reference: ABC12345"
        val debit = requireNotNull(parseBankText(text, pb))
        assertEquals(3000L, debit.amount)
        assertEquals(-1, debit.direction)
        assertEquals(Kind.EXPENSE, debit.kind)
        assertEquals("Example Cafe", debit.counterparty)
        assertNull(directEntryKind(pb, debit))
        assertNull(parseBankText(text, pb.copy(enabled = false)))
        assertEquals(notificationId(BankSource.MYPB, "a", 100, debit), notificationId(BankSource.MYPB, "b", 200, debit))
        assertNotEquals(notificationId(BankSource.MYPB, "a", 100, debit), notificationId(BankSource.MAE, "a", 100, debit))
        val credit = requireNotNull(parseBankText("MyPB\nRM20.00 has been credited to your account", pb))
        assertEquals(1, credit.direction)
        assertNull(credit.counterparty)
        assertNull(directEntryKind(pb, credit))
        assertEquals(Kind.REFUND, parseBankText("Refund of RM7.00 has been credited", pb)?.kind)
        assertEquals(Kind.TRANSFER, parseBankText("DuitNow transfer successful: RM5.00", pb)?.kind)
        assertEquals(Kind.EXPENSE, parseBankText("Bayaran berjaya RM9.00", pb)?.kind)
    }

    @Test fun myPbRejectsIrrelevantAlertsAndDoesNotRetainThemForFallback() {
        listOf("Your OTP for payment of RM5.00", "PB SecureSign: approve payment RM50",
            "Login successful. Balance RM60", "MyPB: RM20 credited if you sign in", "Purchase at Demo RM30 failed",
            "Payment of RM30 pending", "Earn up to RM30 cashback", "RM50 reward credited",
            "Payment successful RM50, balance RM600", "Payment successful RM0.00",
            "RM10 payment request", "RM5.00 available balance", "RM10 debited RM10 credited",
            "Please approve your transfer of RM8", "Deposit RM30 will be credited",
            "MyPB 验证码，支付成功 RM10").forEach {
            assertNull(it, parseBankText(it, pb))
            assertNull(it, unmatchedReviewAmount(it, pb))
        }
    }
}
