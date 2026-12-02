package app.vulora

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Locale

data class DailyInterest(val day: LocalDate, val estimateSen: Long?, val creditedSen: Long?)

fun Wallet.isGoPlus(): Boolean =
    name.lowercase(Locale.ROOT).filterNot(Char::isWhitespace) in setOf("go+", "tnggo+", "touch’ngogo+")

fun estimatedInterest(wallet: Wallet, dailyBalance: Long, date: LocalDate): Long =
    BigDecimal.valueOf(dailyBalance.coerceAtLeast(0))
        .multiply(BigDecimal.valueOf(wallet.interestBasisPoints.toLong()))
        .divide(BigDecimal.valueOf((if (date.isLeapYear) 366L else 365L) * 10_000), 0, RoundingMode.HALF_UP)
        .longValueExact()

fun LedgerSnapshot.interestDays(wallet: Wallet, asOf: LocalDate = today()): List<DailyInterest> {
    val relevant = entries.filter { it.walletId == wallet.id || it.toId == wallet.id }
    val credited = relevant.filter { it.kind == Kind.INTEREST.name }
        .groupBy(Entry::day).mapValues { (_, rows) -> rows.sumOf(Entry::amount) }
    if (wallet.interestBasisPoints == 0 || wallet.isGoPlus()) {
        return credited.entries.sortedByDescending { it.key }
            .map { (day, amount) -> DailyInterest(LocalDate.ofEpochDay(day), null, amount) }
    }
    val lastActualDay = asOf.toEpochDay()
    val deltas = relevant.filter { it.day <= lastActualDay }.groupBy(Entry::day)
        .mapValues { (_, rows) -> rows.sumOf { it.delta(wallet.id) } }
    var balance = wallet.opening + deltas.filterKeys { it < wallet.interestStart }.values.sum()
    val estimates = List(wallet.interestDays) { offset ->
        val day = wallet.interestStart + offset
        val date = LocalDate.ofEpochDay(day)
        val actual = credited[day]
        balance += deltas[day] ?: 0L
        // A day's credited interest should not earn interest again on that same day.
        DailyInterest(date, estimatedInterest(wallet, balance - (actual ?: 0L), date), actual)
    }
    return (estimates + credited.filterKeys { it !in wallet.interestStart until wallet.interestStart + wallet.interestDays }
        .map { (day, amount) -> DailyInterest(LocalDate.ofEpochDay(day), null, amount) })
        .sortedByDescending(DailyInterest::day)
}
