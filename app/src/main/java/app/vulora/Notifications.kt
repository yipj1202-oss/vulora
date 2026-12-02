package app.vulora

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

enum class BankSource(val packageName: String, val label: String) {
    MAE("com.maybank2u.life", "Maybank / MAE"),
    TNG("my.com.tngdigital.ewallet", "Touch ’n Go eWallet"),
    RYT("my.rytbank.app", "Ryt Bank")
}

data class BankMatch(
    val amount: Long, val kind: Kind, val direction: Int, val certain: Boolean,
    val reference: String?, val counterparty: String? = null
)

private val credential = Regex(
    """\b(?:otp|tac|passcode|password|verif(?:y|ication)\s+code|security\s+code|secure2u|pin|do\s+not\s+share|kod\s+pengesahan|kata\s+laluan)\b|验证码|交易密码|一次性密码""",
    RegexOption.IGNORE_CASE
)
private val nonTransaction = Regex(
    """\b(?:declined|failed|unsuccessful|pending|promotion|voucher|valid until|reward points|verify|approved limit|due|unpaid|rejected)\b|失败|待处理|请授权|請授權""",
    RegexOption.IGNORE_CASE
)
private val amountPattern = Regex("""\b(?:myr|rm)\s*((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)(?!\d|[.,]\d)""", RegexOption.IGNORE_CASE)
private val referencePattern = Regex("""\b(?:transaction id|reference(?: no\.?)?|rujukan)\s*[:#]\s*([a-z0-9-]{6,60})\b""", RegexOption.IGNORE_CASE)
private val interest = Regex("""\b(?:interest credited|interest received|faedah dikreditkan)\b|利息入账""")
private val refund = Regex("""\b(?:refund credited|refund received|refund successful|bayaran balik)\b|退款成功|退款到账""")
private val incomingTransfer = Regex("""\b(?:transfer received|incoming transfer|pindahan diterima|received from|credited from)\b|转入|转账到账""")
private val outgoingTransfer = Regex("""\b(?:transfer(?:red)? (?:to|successful)|outgoing transfer|sent to|pindahan berjaya)\b|转出|转账成功""")
private val spent = Regex("""\b(?:payment successful|paid to|purchase at|payment to|debited|bayaran berjaya|pembayaran berjaya)\b|付款成功|支付成功|消费成功|已支付|已付款|支付给|付款给""")
private val received = Regex("""\b(?:deposit successful|money received|credited|wang diterima|dikreditkan)\b|收款成功|入账成功""")
private val counterpartyPattern = Regex(
    """\b(?:transfer(?:red)? to|sent to|paid to|payment to|received from|credited from)\s+([^\r\n,;]+)|(?:转账给|转给|汇给|支付给|付款给|收款人[：:]?|付款方[：:]?|收到来自|来自于|来自|给)\s*([^\r\n，,。；;]+)""",
    RegexOption.IGNORE_CASE
)
private val counterpartyTail = Regex("""(?:支付给|付款给|点击|查看|详情|\s+(?:and|tap|click|view|on|at|ref(?:erence)?|transaction)\b)[\s\S]*$""", RegexOption.IGNORE_CASE)

private fun extractCounterparty(text: String): String? {
    val match = counterpartyPattern.find(text) ?: return null
    val candidate = match.groupValues.drop(1).firstOrNull(String::isNotBlank) ?: return null
    return candidate.replace(counterpartyTail, "").trim().trimEnd('.', ':', '-', '—')
        .take(100).takeIf(String::isNotBlank)
}

fun parseBankText(raw: String, rule: SourceRule): BankMatch? {
    val text = raw.lowercase(Locale.ROOT)
    if (credential.containsMatchIn(text) || nonTransaction.containsMatchIn(text)) return null
    if (rule.requiredText.isNotBlank() && !text.contains(rule.requiredText.trim().lowercase(Locale.ROOT))) return null
    val amounts = amountPattern.findAll(text).mapNotNull { parseSen(it.groupValues[1]) }.distinct().toList()
    val amount = amounts.singleOrNull()?.takeIf { it > 0 } ?: return null
    val reference = referencePattern.find(text)?.groupValues?.get(1)
    val counterparty = extractCounterparty(raw)
    val isOut = spent.containsMatchIn(text) || rule.expenseText.isNotBlank() && text.contains(rule.expenseText.trim().lowercase(Locale.ROOT))
    val isIn = received.containsMatchIn(text) || rule.incomeText.isNotBlank() && text.contains(rule.incomeText.trim().lowercase(Locale.ROOT))
    val transferIn = incomingTransfer.containsMatchIn(text)
    val transferOut = outgoingTransfer.containsMatchIn(text)
    val incomeInterest = interest.containsMatchIn(text)
    val incomeRefund = refund.containsMatchIn(text)
    return when {
        transferIn && transferOut -> BankMatch(amount, Kind.TRANSFER, 0, false, reference, counterparty)
        transferIn -> BankMatch(amount, Kind.TRANSFER, 1, false, reference, counterparty)
        transferOut -> BankMatch(amount, Kind.TRANSFER, -1, false, reference, counterparty)
        incomeInterest && !incomeRefund && !isOut -> BankMatch(amount, Kind.INTEREST, 1, true, reference, counterparty)
        incomeRefund && !incomeInterest && !isOut -> BankMatch(amount, Kind.REFUND, 1, true, reference, counterparty)
        isOut && !isIn && !incomeInterest && !incomeRefund -> BankMatch(amount, Kind.EXPENSE, -1, true, reference, counterparty)
        isIn && !isOut && !incomeInterest && !incomeRefund -> BankMatch(amount, Kind.INCOME, 1, true, reference, counterparty)
        else -> null
    }
}

fun notificationId(source: BankSource, key: String, posted: Long, match: BankMatch): String {
    val identity = match.reference ?: listOf(key, posted, match.kind, match.amount).joinToString("|")
    return MessageDigest.getInstance("SHA-256").digest("${source.name}|$identity".toByteArray())
        .joinToString("") { "%02x".format(it) }
}

fun suggestedTransfer(item: InboxItem, all: List<InboxItem>): InboxItem? {
    if (item.kind != Kind.TRANSFER.name || item.direction == 0 || item.walletHint == null) return null
    fun counterpart(candidate: InboxItem): InboxItem? = all.filter { other ->
        other.id != candidate.id && other.kind == Kind.TRANSFER.name && other.direction == -candidate.direction &&
            other.amount == candidate.amount && other.walletHint != null && other.walletHint != candidate.walletHint &&
            abs(other.received - candidate.received) <= 5 * 60 * 1000
    }.singleOrNull()
    val match = counterpart(item) ?: return null
    return match.takeIf { counterpart(it)?.id == item.id }
}

class BankNotificationService : NotificationListenerService() {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(item: StatusBarNotification) {
        val source = BankSource.entries.firstOrNull { it.packageName == item.packageName } ?: return
        if (item.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        worker.launch {
            // Malformed or redacted messages must never stop the service or expose their content in logs.
            runCatching {
                (application as VuloraApplication).ledger.capture(source, item.key, item.postTime) {
                    val extras = item.notification.extras
                    listOfNotNull(
                        extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                        (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
                    ).distinct().joinToString("\n")
                }
            }
        }
    }

    override fun onDestroy() {
        worker.cancel()
        super.onDestroy()
    }
}
