package app.vulora

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ReconciliationTest {
    private val posted = Instant.parse("2026-12-06T16:01:00Z").toEpochMilli()
    private val date = dateAt(posted)
    private val walletId = "tng"
    private val rule = SourceRule("TNG", true, walletId, true, "", "", "")
    private val expense = InboxItem("notice", "TNG", 1_025, Kind.EXPENSE.name, -1, posted, walletId)
    private val entry = Entry("booked", Kind.EXPENSE.name, 1_025, walletId, null, date.toEpochDay(), "其他", "")

    @Test fun classifiesThreeReviewGroupsWithoutAffectingBookedAmounts() {
        val pending = expense.copy(id = "pending", amount = 555)
        val unmatched = expense.copy(id = "unknown", unmatched = true, direction = 0)
        val handled = pending.copy(id = "handled", handled = true)
        val reviews = notificationReviews(listOf(pending, unmatched, expense, handled), listOf(entry))
        assertEquals(listOf(ReviewGroup.PENDING, ReviewGroup.UNMATCHED, ReviewGroup.DUPLICATE), reviews.map { it.group })
        assertEquals(listOf(entry), reviews.last().duplicates)
        assertEquals(3, reviews.onDay(date).size)
        assertTrue(reviews.onDay(date.minusDays(1)).isEmpty())
        assertEquals(1_025L, LedgerSnapshot(emptyList(), listOf(entry)).dailySpending(date).amount)
    }

    @Test fun duplicateRequiresDateWalletAmountAndCompatibleDirection() {
        assertTrue(possibleLedgerDuplicate(expense, entry))
        assertFalse(possibleLedgerDuplicate(expense, entry.copy(walletId = "other")))
        assertFalse(possibleLedgerDuplicate(expense, entry.copy(amount = 1_050)))
        assertFalse(possibleLedgerDuplicate(expense, entry.copy(day = date.minusDays(1).toEpochDay())))
        assertFalse(possibleLedgerDuplicate(expense, entry.copy(kind = Kind.INCOME.name)))
        assertFalse(possibleLedgerDuplicate(expense.copy(walletHint = null), entry))
        val transfer = entry.copy(kind = Kind.TRANSFER.name, walletId = "bank", toId = walletId)
        val arrival = expense.copy(kind = Kind.TRANSFER.name, direction = 1)
        assertTrue(possibleLedgerDuplicate(arrival, transfer))
        assertFalse(possibleLedgerDuplicate(arrival.copy(direction = -1), transfer))
    }

    @Test fun unmatchedKeepsOnlyUnambiguousAmountsAndSkipsNonTransactions() {
        assertEquals(1_025L, unmatchedReviewAmount("Transaction details · RM10.25", rule))
        assertEquals(0L, unmatchedReviewAmount("Transaction RM10.25 · Balance RM300.00", rule))
        assertNull(unmatchedReviewAmount("OTP verification code 111111 for payment RM10.25", rule))
        assertNull(unmatchedReviewAmount("Payment failed RM10.25", rule))
        assertNull(unmatchedReviewAmount("Special offer on purchase RM10.25", rule))
        assertNull(unmatchedReviewAmount("You will receive RM10.25 for this purchase", rule))
        assertNull(unmatchedReviewAmount("Balance RM10.25", rule))
        assertNull(unmatchedReviewAmount("Transaction RM10.25", rule.copy(enabled = false)))
        assertNull(unmatchedReviewAmount("Transaction RM10.25", rule.copy(requiredText = "TNG")))
        assertNull(unmatchedReviewAmount("Transaction RM10.25", rule.copy(source = "PBB_SMS")))
        val key = unmatchedNotificationId(BankSource.TNG, "notice", posted)
        assertEquals(key, unmatchedNotificationId(BankSource.TNG, "notice", posted))
        assertNotEquals(key, unmatchedNotificationId(BankSource.TNG, "notice", posted + 1))
    }

    @Test fun tngAppReceiptWithJustReceivedEntersReviewWithoutAutomaticIncome() {
        val text = "Payment received\nYou've just received RM100.00."
        val receipt = requireNotNull(parseBankText(text, rule))
        assertEquals(10_000L, receipt.amount)
        assertEquals(Kind.TRANSFER, receipt.kind)
        assertEquals(1, receipt.direction)
        assertNull(directEntryKind(rule.copy(automaticTransfers = true), receipt))
        assertNull(parseBankText(text, rule.copy(source = "RYT")))
        assertNull(parseBankText("Payment pending\nYou've just received RM100.00.", rule))
        assertEquals(Kind.INCOME, parseBankText("You received RM100.00", rule)?.kind)
    }
}
