package app.vulora

import android.content.Context
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

const val UNCLASSIFIED = "未分类"
enum class DisplayOption(val title: String, val hint: String, val initial: Boolean = true) {
    SPENT("每日消费", "已入账的支出"),
    RECEIVED("每日进账", "实收金额，含已入账利息与退款"),
    // Keep the persisted 0.4.11 toggle key; this option now shows signed net flow.
    GROSS("每日净收支", "进账 − 消费，正数为结余，负数为超支"),
    DATES("流水按天分组", "在每天的流水上方显示日期"),
    BATCH("批量整理", "勾选多笔流水，统一分类或加标签"),
    RULES("记住收款方", "只应用你明确保存的规则，仅存本机", false),
    TAIL("狐狸摇尾巴", "狐火主题下，批量整理成功后摇一摇")
}
class DisplayPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("ledger_display", Context.MODE_PRIVATE)
    fun enabled(option: DisplayOption) = prefs.getBoolean(option.name, option.initial)
    fun update(option: DisplayOption, enabled: Boolean) = prefs.edit().putBoolean(option.name, enabled).apply()
}

data class DayTotals(val spent: DailySpending, val received: DailySpending) {
    val net get() = DailySpending(received.amount - spent.amount, spent.count + received.count)
}

internal fun DisplayOption.formatAmount(sen: Long): String =
    if (this == DisplayOption.GROSS && sen > 0) "+" + money(sen) else money(sen)

fun LedgerSnapshot.dayTotals(day: LocalDate): DayTotals {
    val incoming = entries.filter { it.day == day.toEpochDay() && it.isIncome() }
    return DayTotals(dailySpending(day), DailySpending(incoming.sumOf(Entry::amount), incoming.size))
}

fun Entry.displayCategory(): String = when {
    kind != Kind.EXPENSE.name -> category
    category.isBlank() || category == "转账" -> UNCLASSIFIED
    // Present old automatic catch-alls as unresolved without rewriting historical records.
    category == "其他" && (id.startsWith("auto_") || expenseParty(note) != null) -> UNCLASSIFIED
    else -> category
}

fun List<Entry>.expenseTotals() = filter { it.kind == Kind.EXPENSE.name }
    .groupBy(Entry::displayCategory).mapValues { (_, rows) -> rows.sumOf(Entry::amount) }

data class DayGroup(val day: Long?, val rows: List<Entry>)
fun List<Entry>.forDisplay(groupDates: Boolean): List<DayGroup> =
    if (groupDates) groupBy(Entry::day).map { DayGroup(it.key, it.value) } else listOf(DayGroup(null, this))

@Entity(tableName = "payee_rules")
data class PayeeRule(@PrimaryKey val party: String, val category: String)

fun normalizedParty(value: String?): String? = value?.trim()?.lowercase(Locale.ROOT)
    ?.replace(Regex("""\s+"""), " ")?.takeIf {
        it.length in 2..100 && it.any(Char::isLetter) &&
            it !in setOf("duitnow", "duitnow qr", "qr", "qr pay", "transfer", "unknown", "merchant", "转账", "商户")
    }

// The source marker is produced by our notification formatter. Never treat arbitrary notes as payees.
fun expenseParty(note: String): String? {
    if (!note.startsWith("商户：") && !note.startsWith("转给：")) return null
    val source = BankSource.entries.firstOrNull { note.endsWith(" · " + it.label) } ?: return null
    return normalizedParty(note.substringAfter('：').removeSuffix(" · " + source.label))
}

fun expenseSuggestion(source: String, party: String?, saved: String?): String {
    notificationExpenseCategory(source, Kind.EXPENSE, party)?.let { return it }
    val exact = normalizedParty(party) ?: return UNCLASSIFIED
    if (saved != null) return saved
    return when (exact) {
        "mcdonald's", "mcdonald’s", "kfc", "starbucks", "zus coffee", "tealive", "pizza hut" -> "餐饮"
        "rapid kl", "rapidkl" -> "交通"
        else -> UNCLASSIFIED
    }
}

data class BatchChange(val before: List<Entry>, val after: List<Entry>) {
    val total get() = before.sumOf { abs(it.amount) }
    fun reverse() = BatchChange(after, before)
    fun validate(current: List<Entry>) {
        require(before.isNotEmpty() && before.size == after.size && before.map { it.id }.distinct().size == before.size)
        val byId = current.associateBy(Entry::id)
        before.zip(after).forEach { (old, next) ->
            require(byId[old.id] == old) { "有流水已变动，请重新选择。" }
            require(next == old.copy(category = next.category, tag = next.tag))
            require(old.kind == Kind.EXPENSE.name || old.category == next.category)
            require(next.tag.length <= 40 && next.category.length <= 60)
        }
    }
}
fun List<Entry>.batchChange(category: String?, tag: String?): BatchChange {
    require(category == null || (category.isNotBlank() && all { it.kind == Kind.EXPENSE.name }))
    return BatchChange(this, map { it.copy(category = category ?: it.category, tag = tag?.trim() ?: it.tag) })
}

// Keep the persisted display keys independent of the order of the visible day summary.
internal fun dailyOrder(options: Set<DisplayOption>) =
    listOf(DisplayOption.GROSS, DisplayOption.SPENT, DisplayOption.RECEIVED).filter { it in options }
