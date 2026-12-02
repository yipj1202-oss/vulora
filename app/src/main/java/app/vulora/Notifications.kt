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

enum class BankSource(val packageName: String, val label: String, val walletNames: Set<String>) {
    MAE("com.maybank2u.life", "Maybank / MAE", setOf("maybank", "maybanksavings", "mae", "maewallet")),
    TNG("my.com.tngdigital.ewallet", "Touch ’n Go eWallet", setOf("tng", "tngewallet", "touchngoewallet")),
    RYT("my.rytbank.app", "Ryt Bank", setOf("ryt", "rytbank"))
}

fun suggestedNotificationWallet(item: InboxItem, wallets: List<Wallet>, rule: SourceRule?): String? {
    val saved = listOfNotNull(item.walletHint, rule?.walletId)
        .firstOrNull { id -> wallets.any { it.id == id } }
    if (saved != null) return saved
    val source = BankSource.entries.firstOrNull { it.name == item.source } ?: return null
    return wallets.singleOrNull { wallet ->
        wallet.name.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit) in source.walletNames
    }?.id
}

data class BankMatch(
    val amount: Long, val kind: Kind, val direction: Int, val certain: Boolean,
    val reference: String?, val counterparty: String? = null, val completedTransfer: Boolean = false
)

private val credential = Regex(
    """\b(?:otp|tac|passcode|password|verif(?:y|ication)\s+code|security\s+code|secure2u|pin|do\s+not\s+share|kod\s+pengesahan|kata\s+laluan)\b|验证码|交易密码|一次性密码""",
    RegexOption.IGNORE_CASE
)
private val nonTransaction = Regex(
    """\b(?:declined|failed|unsuccessful|pending|in progress|processing|cancelled|canceled|promotion|voucher|valid until|reward points|verify|approved limit|due|unpaid|rejected|marked as paid|payment request|gagal|ditolak|dibatalkan|sedang diproses|sila (?:sahkan|luluskan))\b|\b(?:please (?:approve|authori[sz]e)|(?:approve|authori[sz]e) (?:this|your|the) (?:transaction|payment|transfer))\b|失[败敗]|待[处處]理|[处處]理中|已取消|[请請](?:授[权權]|[确確][认認]|批准)|[优優]惠券|禮券|礼券""",
    RegexOption.IGNORE_CASE
)
private const val myrAmount = """(?<![a-z0-9_])(?:myr|rm)\s*((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)(?!\d|[.,]\d)"""
private val amountPattern = Regex(myrAmount, RegexOption.IGNORE_CASE)
private val futureReceipt = Regex("""\b(?:you (?:will|may) receive|anda akan menerima)\s+$myrAmount|[将將]收到\s*$myrAmount""")
private val referencePattern = Regex("""\b(?:transaction id|reference(?: no\.?)?|rujukan)\s*[:#]\s*([a-z0-9-]{6,60})\b""", RegexOption.IGNORE_CASE)
private val interest = Regex("""\b(?:interest credited|interest received|faedah dikreditkan)\b|利息入账""")
private val refund = Regex("""\b(?:refund credited|refund received|refund successful|bayaran balik)\b|退款成功|退款到账""")
private const val transferTo = """(?:[汇匯]款|[转轉][账帳賬])\s*(?:到|至|[给給])|[转轉汇匯][给給]"""
private const val outgoingPartyMarker =
    """(?:\b(?:transfer(?:red)?|sent|remitted)(?:\s+$myrAmount)?\s+to\b)|(?:\b(?:dipindahkan|dihantar)(?:\s+$myrAmount)?\s+kepada\b)|(?:$transferTo)"""
private const val incomingPartyMarker =
    """(?:\b(?:received|credited)(?:\s+(?:a (?:transfer|payment) of\s+)?$myrAmount)?\s+from\b)|(?:\b(?:diterima|menerima)(?:\s+$myrAmount)?\s+daripada\b)|(?:收到|已收)\s*(?:$myrAmount\s*)?[来來]自"""
private val incomingTransfer = Regex(
    """$incomingPartyMarker|\b(?:transfer received|incoming transfer|(?:pindahan|pemindahan) diterima)\b|[转轉]入|(?:[转轉][账帳賬]|[汇匯]款)到[账帳賬]|收到(?:[汇匯]款|[转轉][账帳賬])"""
)
private val outgoingTransfer = Regex(
    """$outgoingPartyMarker|\b(?:outgoing transfer|(?:pindahan|pemindahan) keluar)\b|[转轉]出"""
)
private val transferSuccess = Regex(
    """\b(?:transfer (?:successful|success|completed)|remittance (?:successful|completed)|(?:pindahan|pemindahan|penghantaran wang) berjaya)\b|(?:[汇匯]款|[转轉][账帳賬])成功|成功(?:[汇匯]款|[转轉][账帳賬])"""
)
private val spent = Regex("""\b(?:payment successful|paid to|purchase at|payment to|debited|bayaran berjaya|pembayaran berjaya|telah membayar)\b|付款成功|支付成功|消[费費]成功|已支付|已付款|支付[给給]|付款[给給]""")
private val received = Regex("""\b(?:deposit successful|money received|credited|wang diterima|dikreditkan)\b|\b(?:you (?:have )?received|anda (?:telah )?menerima)\s+$myrAmount|收款成功|入[账帳賬]成功|已收到\s*$myrAmount""")
private val counterpartyPattern = Regex(
    """(?:$outgoingPartyMarker|$incomingPartyMarker|\b(?:paid(?:\s+$myrAmount)?\s+to|payment to|purchase at|dibayar kepada)\b|支付[给給]|付款[给給]|收款人[：:]|付款方[：:]|$myrAmount\s*[给給])\s*(?<party>[^\r\n，,。；;]+)""",
    RegexOption.IGNORE_CASE
)
private val counterpartyTail = Regex(
    """(?:支付[给給]|付款[给給]|[点點][击擊]|查看|[详詳]情|用[于於]\s*(?:[资資]金\s*)?[转轉][账帳賬]|\s+(?:tap|click|view|ref(?:erence)?|transaction id)\b|\s+on\s+\d|\s*\([+*\d][+*\d -]{3,}\))[\s\S]*$""",
    RegexOption.IGNORE_CASE
)

private fun extractCounterparty(text: String): String? {
    return counterpartyPattern.findAll(text).mapNotNull { match ->
        val candidate = match.groups["party"]?.value.orEmpty()
        candidate.replace(counterpartyTail, "").trim().trimEnd('.', '…', ':', '-', '—').trimEnd()
            .take(100).takeIf { it.any(Char::isLetter) && !amountPattern.containsMatchIn(it) }
    }.firstOrNull()
}

fun parseBankText(raw: String, rule: SourceRule): BankMatch? {
    val text = raw.lowercase(Locale.ROOT)
    if (credential.containsMatchIn(text) || nonTransaction.containsMatchIn(text) || futureReceipt.containsMatchIn(text)) return null
    if (rule.requiredText.isNotBlank() && !text.contains(rule.requiredText.trim().lowercase(Locale.ROOT))) return null
    val amounts = amountPattern.findAll(text).mapNotNull { parseSen(it.groupValues[1]) }.distinct().toList()
    val amount = amounts.singleOrNull()?.takeIf { it > 0 } ?: return null
    val reference = referencePattern.find(text)?.groupValues?.get(1)
    val counterparty = extractCounterparty(raw)
    val builtInOut = spent.containsMatchIn(text)
    val builtInIn = received.containsMatchIn(text)
    val isOut = builtInOut || rule.expenseText.isNotBlank() && text.contains(rule.expenseText.trim().lowercase(Locale.ROOT))
    val isIn = builtInIn || rule.incomeText.isNotBlank() && text.contains(rule.incomeText.trim().lowercase(Locale.ROOT))
    val transferIn = incomingTransfer.containsMatchIn(text)
    val transferOut = outgoingTransfer.containsMatchIn(text)
    val successfulTransfer = transferSuccess.containsMatchIn(text)
    val incomeInterest = interest.containsMatchIn(text)
    val incomeRefund = refund.containsMatchIn(text)
    return when {
        transferIn && transferOut -> BankMatch(amount, Kind.TRANSFER, 0, false, reference, counterparty)
        incomeInterest && !incomeRefund && !isOut && !transferOut -> BankMatch(amount, Kind.INTEREST, 1, true, reference, counterparty)
        incomeRefund && !incomeInterest && !isOut && !transferOut -> BankMatch(amount, Kind.REFUND, 1, true, reference, counterparty)
        transferIn -> BankMatch(amount, Kind.TRANSFER, 1, false, reference, counterparty,
            completedTransfer = counterparty != null && !isOut)
        transferOut -> BankMatch(amount, Kind.TRANSFER, -1, false, reference, counterparty,
            completedTransfer = counterparty != null && successfulTransfer && !isIn)
        successfulTransfer && !isIn -> BankMatch(amount, Kind.TRANSFER, -1, false, reference, counterparty)
        isOut && !isIn && !incomeInterest && !incomeRefund -> BankMatch(amount, Kind.EXPENSE, -1, builtInOut || reference != null, reference, counterparty)
        isIn && !isOut && !incomeInterest && !incomeRefund -> BankMatch(amount, Kind.INCOME, 1, builtInIn || reference != null, reference, counterparty)
        else -> null
    }
}

fun notificationId(source: BankSource, key: String, posted: Long, match: BankMatch): String {
    val identity = match.reference ?: listOf(key, posted, match.kind, match.amount).joinToString("|")
    return MessageDigest.getInstance("SHA-256").digest("${source.name}|$identity".toByteArray())
        .joinToString("") { "%02x".format(it) }
}

const val transferPairWindow = 5 * 60 * 1000L

fun directEntryKind(rule: SourceRule, match: BankMatch): Kind? {
    if (!rule.enabled || !rule.automatic || rule.walletId == null) return null
    if (match.kind != Kind.TRANSFER) return match.kind.takeIf { match.certain }
    if (!rule.automaticTransfers || !match.completedTransfer) return null
    return when (match.direction) {
        -1 -> Kind.EXPENSE
        1 -> Kind.INCOME
        else -> null
    }
}

fun possibleTransferPair(item: InboxItem, other: InboxItem): Boolean =
    item.id != other.id && item.kind == Kind.TRANSFER.name && other.kind == Kind.TRANSFER.name &&
        item.direction != 0 && other.direction == -item.direction && item.amount == other.amount &&
        item.walletHint != null && other.walletHint != null && item.walletHint != other.walletHint &&
        abs(item.received - other.received) <= transferPairWindow

fun suggestedTransfer(item: InboxItem, all: List<InboxItem>): InboxItem? {
    if (item.kind != Kind.TRANSFER.name || item.direction == 0 || item.walletHint == null) return null
    fun counterpart(candidate: InboxItem): InboxItem? = all.filter { other ->
        possibleTransferPair(candidate, other)
    }.singleOrNull()
    val match = counterpart(item) ?: return null
    return match.takeIf { counterpart(it)?.id == item.id }
}

class BankNotificationService : NotificationListenerService() {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        val now = System.currentTimeMillis()
        activeNotifications.orEmpty()
            .filter { now - it.postTime in 0..86_400_000L }
            .forEach { capture(it, allowAutomatic = false) }
    }

    override fun onNotificationPosted(item: StatusBarNotification) = capture(item, allowAutomatic = true)

    private fun capture(item: StatusBarNotification, allowAutomatic: Boolean) {
        val source = BankSource.entries.firstOrNull { it.packageName == item.packageName } ?: return
        if (item.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        worker.launch {
            // Malformed or redacted messages must never stop the service or expose their content in logs.
            runCatching {
                val captured = (application as VuloraApplication).ledger.capture(source, item.key, item.postTime, allowAutomatic) {
                    val extras = item.notification.extras
                    val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.takeIf { it.isNotBlank() }
                        ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
                        ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n")
                    listOfNotNull(
                        extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                        body?.toString()
                    ).distinct().joinToString("\n")
                }
                if (allowAutomatic && captured != null) showTransactionAlert(this@BankNotificationService, source, captured)
            }
        }
    }

    override fun onDestroy() {
        worker.cancel()
        super.onDestroy()
    }
}
