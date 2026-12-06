package app.vulora

import java.time.LocalDate

enum class ReviewGroup(val label: String) {
    PENDING("待确认"), UNMATCHED("未识别"), DUPLICATE("疑似重复")
}

data class NotificationReview(
    val item: InboxItem,
    val duplicates: List<Entry>
) {
    val group: ReviewGroup get() = when {
        item.unmatched -> ReviewGroup.UNMATCHED
        duplicates.isNotEmpty() -> ReviewGroup.DUPLICATE
        else -> ReviewGroup.PENDING
    }
}

fun possibleLedgerDuplicate(item: InboxItem, entry: Entry): Boolean {
    val wallet = item.walletHint ?: return false
    if (item.unmatched || item.direction == 0 || item.amount <= 0 || entry.amount != item.amount ||
        entry.day != dateAt(item.received).toEpochDay()) return false
    return when (item.kind) {
        Kind.EXPENSE.name -> entry.kind == Kind.EXPENSE.name && entry.walletId == wallet
        Kind.INCOME.name -> entry.kind == Kind.INCOME.name && entry.walletId == wallet
        Kind.INTEREST.name -> entry.kind == Kind.INTEREST.name && entry.walletId == wallet
        Kind.REFUND.name -> entry.kind == Kind.REFUND.name && entry.walletId == wallet
        Kind.TRANSFER.name -> when {
            entry.kind == Kind.TRANSFER.name -> (if (item.direction < 0) entry.walletId else entry.toId) == wallet
            item.direction < 0 -> entry.kind == Kind.EXPENSE.name && entry.walletId == wallet
            else -> entry.kind == Kind.INCOME.name && entry.walletId == wallet
        }
        else -> false
    }
}

fun notificationReviews(items: List<InboxItem>, entries: List<Entry>): List<NotificationReview> {
    val indexed = entries.groupBy { it.day to it.amount }
    return items.filterNot(InboxItem::handled).map { item ->
        val candidates = indexed[dateAt(item.received).toEpochDay() to item.amount].orEmpty()
        NotificationReview(item, candidates.filter { possibleLedgerDuplicate(item, it) })
    }
}

fun List<NotificationReview>.onDay(day: LocalDate) = filter { dateAt(it.item.received) == day }
