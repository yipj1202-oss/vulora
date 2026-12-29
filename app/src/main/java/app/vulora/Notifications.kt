package app.vulora

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

enum class BankSource(val packageName: String?, val label: String, val walletNames: Set<String>) {
    MAE("com.maybank2u.life", "Maybank / MAE", setOf("maybank", "maybanksavings", "mae", "maewallet")),
    TNG("my.com.tngdigital.ewallet", "Touch ’n Go eWallet", setOf("tng", "tngewallet", "touchngoewallet")),
    RYT("my.rytbank.app", "Ryt Bank", setOf("ryt", "rytbank")),
    MYPB("com.pbb.mypb", "Public Bank · MyPB", setOf("publicbank", "publicbank学费账户", "pbb", "pibb", "mypb")),
    PBB_SMS(null, "Public Bank 刷卡短信", setOf("publicbank", "publicbank学费账户", "pbb", "pibb"))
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

private val tngPhysicalCardReload = Regex(
    """^(?:Touch\s*['’]?\s*n\s*['’]?\s*Go\s+Sdn\.?\s+Bhd\.?\s*[-–—]\s*)?EV2\s+OTA\s+Reload$""",
    RegexOption.IGNORE_CASE
)

fun notificationExpenseCategory(source: String, kind: Kind, counterparty: String?): String? =
    "交通".takeIf {
        source == BankSource.TNG.name && kind == Kind.EXPENSE &&
            counterparty?.trim()?.let(tngPhysicalCardReload::matches) == true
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
// RM0 is the SMS service prefix, not the card charge.
private val publicBankSmsPrefix = Regex("""^RM0\s+PBB/PIBB:""", RegexOption.IGNORE_CASE)
private val publicBankCardSms = Regex(
    """^RM0\s+PBB/PIBB:\s*TQ for using your card ending [0-9]{4}\s+at\s+(?<merchant>[^\r\n]{1,160}?)\s+$myrAmount\s+[0-9]{2}/[0-9]{2}/[0-9]{2,4}\s+[0-9]{2}:[0-9]{2}:[0-9]{2}\.?\s*(?:For enquiry,?\s+pls call Public Bank\.?\s*)?$""",
    RegexOption.IGNORE_CASE
)

private fun parsePublicBankCardSms(raw: String): BankMatch? {
    val match = publicBankCardSms.matchEntire(raw.trim()) ?: return null
    val merchant = match.groups["merchant"]?.value?.trim()?.takeIf {
        it.any(Char::isLetter) && !amountPattern.containsMatchIn(it)
    } ?: return null
    val amount = parseSen(match.groupValues[2])?.takeIf { it > 0 } ?: return null
    return BankMatch(amount, Kind.EXPENSE, -1, false, null, merchant)
}

fun containsMyrAmount(text: String) = amountPattern.containsMatchIn(text)
private val futureReceipt = Regex("""\b(?:you (?:will|may) receive|anda akan menerima)\s+$myrAmount|[将將]收到\s*$myrAmount""")
private val referencePattern = Regex("""\b(?:transaction id|reference(?: no\.?)?|rujukan)\s*[:#]\s*([a-z0-9-]{6,60})\b""", RegexOption.IGNORE_CASE)
private val interest = Regex("""\b(?:interest credited|interest received|faedah dikreditkan)\b|利息入账""")
private val refund = Regex("""\b(?:refund credited|refund received|refund successful|bayaran balik)\b|退款成功|退款到账""")
private const val transferTo = """(?:[汇匯]款|[转轉][账帳賬])\s*(?:到|至|[给給])|[转轉汇匯][给給]"""
private const val outgoingPartyMarker =
    """(?:\b(?:transfer(?:red)?|sent|remitted)(?:\s+$myrAmount)?\s+to\b)|(?:\b(?:dipindahkan|dihantar)(?:\s+$myrAmount)?\s+kepada\b)|(?:$transferTo)"""
private const val incomingPartyMarker =
    """(?:\b(?:received|credited)(?:\s+payment|\s+(?:a (?:transfer|payment) of\s+)?$myrAmount)?\s+from\b)|(?:\b(?:diterima|menerima)(?:\s+$myrAmount)?\s+daripada\b)|(?:收到|已收)\s*(?:$myrAmount\s*)?[来來]自"""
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
// MAE Scan & Pay uses the reversed subject "Successful payment of".
private val maeScanAndPay = Regex(
    """^maybank2u:[ \t]*scan[ \t]*&[ \t]*pay[ \t]*\r?\n[ \t]*successful\s+payment\s+of\s+$myrAmount\s+to\s+(?<party>[^\r\n，,。；;]+)""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
)
// Completed merchant debits and account credits, not rewards or balance notices.
private val tngMerchantDebit = Regex(
    """^(?<party>[^\r\n]{1,120}?)[：:]\s*$myrAmount\s*已[从從]您?的?\s*TNG\s+eWallet\s*中?扣除(?:[。.]|$)""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
)
private val tngAppReceipt = Regex(
    """\b(?:payment received|you(?:['’]ve| have)? just received\s+$myrAmount)\b""",
    RegexOption.IGNORE_CASE
)
private val maeFundsReceived = Regex(
    """^maybank2u:\s*funds received[ \t]*\r?\n[ \t]*you['’]ve just received\s+$myrAmount\s+in your account ending\s+[*•x\d]+\b""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
)
private val counterpartyTail = Regex(
    """(?:\s*[:：]\s*$myrAmount|支付[给給]|付款[给給]|[点點][击擊]|查看|[详詳]情|用[于於]\s*(?:[资資]金\s*)?[转轉][账帳賬]|\s+(?:tap|click|view|ref(?:erence)?|transaction id)\b|\s+on\s+\d|\s*\([+*\d][+*\d -]{3,}\))[\s\S]*$""",
    RegexOption.IGNORE_CASE
)

private fun extractCounterparty(text: String, pattern: Regex = counterpartyPattern): String? {
    return pattern.findAll(text).mapNotNull { match ->
        val candidate = match.groups["party"]?.value.orEmpty()
        candidate.replace(counterpartyTail, "").trim().trimEnd('.', '…', ':', '-', '—').trimEnd()
            .take(100).takeIf { it.any(Char::isLetter) && !amountPattern.containsMatchIn(it) }
    }.firstOrNull()
}

// MyPB is opt-in and review-only. No fallback for balances, security prompts or promotions.
private val pbIgnore = Regex("""\b(?:secure\s*sign|pb\s*secure\s*sign|secure\s*token|otp|pac|approval|approve|authori[sz]ation|authori[sz]e|log[ -]?in|sign[ -]?in|device|code|request|offer|earn|up to|cashback|reminder|reward|limit|scheduled|will|may receive|not debited|not credited|tidak|sahkan|pengesahan|permintaan|promosi)\b|登录|授权|验证|優惠|优惠|请求""")
private val pbOutgoing = Regex("""\b(?:debited|payment (?:successful|completed)|successful payment|purchase (?:of|at)|paid\s+(?:rm|myr|to)|telah didebitkan|bayaran berjaya|pembayaran berjaya)\b|已扣款|支付成功""")
private val pbIncoming = Regex("""\b(?:credited|payment received|money received|you (?:have )?received|wang diterima|telah dikreditkan|anda (?:telah )?menerima)\b|已到账|收款成功""")
private val pbParty = Regex("""(?:\b(?:at|to|from|kepada|daripada)\s+|(?:merchant|beneficiary|payee)\s*[:：]\s*)(?<party>[^\r\n,;]{2,100})""", RegexOption.IGNORE_CASE)
private fun parseMyPb(raw: String, text: String, rule: SourceRule): BankMatch? {
    if (!rule.enabled || text.length > 2000 || pbIgnore.containsMatchIn(text)) return null
    val amount = amountPattern.findAll(text).map { it.groupValues[1] }.distinct().singleOrNull()
        ?.let(::parseSen)?.takeIf { it > 0L } ?: return null
    val out = pbOutgoing.containsMatchIn(text) || transferSuccess.containsMatchIn(text) || outgoingTransfer.containsMatchIn(text)
    val incoming = pbIncoming.containsMatchIn(text) || incomingTransfer.containsMatchIn(text)
    val isRefund = refund.containsMatchIn(text) || Regex("""\b(?:refund|reversal) (?:of|processed|successful)\b""").containsMatchIn(text)
    val isInterest = interest.containsMatchIn(text)
    if (out && (incoming || isRefund || isInterest) || (isRefund && isInterest)) return null
    val kind = when {
        isRefund -> Kind.REFUND
        isInterest -> Kind.INTEREST
        !out && !incoming -> return null
        incomingTransfer.containsMatchIn(text) || outgoingTransfer.containsMatchIn(text) ||
            transferSuccess.containsMatchIn(text) || "transfer" in text || "pindahan" in text -> Kind.TRANSFER
        out -> Kind.EXPENSE
        else -> Kind.INCOME
    }
    val party = (extractCounterparty(raw) ?: extractCounterparty(raw, pbParty))?.takeUnless {
        Regex("""\d{4,}|\*{2,}|\b(?:account|card|acct|ending|a/c|akaun)\b""", RegexOption.IGNORE_CASE).containsMatchIn(it)
    }
    val ref = referencePattern.find(text)?.groupValues?.get(1)
    return BankMatch(amount, kind, if (out) -1 else 1, false, ref, party)
}

fun parseBankText(raw: String, rule: SourceRule): BankMatch? {
    val text = raw.lowercase(Locale.ROOT)
    if (credential.containsMatchIn(text) || nonTransaction.containsMatchIn(text) || futureReceipt.containsMatchIn(text)) return null
    if (rule.requiredText.isNotBlank() && !text.contains(rule.requiredText.trim().lowercase(Locale.ROOT))) return null
    if (rule.source == BankSource.PBB_SMS.name) return parsePublicBankCardSms(raw)
    if (rule.source == BankSource.MYPB.name) return parseMyPb(raw, text, rule)
    val amounts = amountPattern.findAll(text).mapNotNull { parseSen(it.groupValues[1]) }.distinct().toList()
    val amount = amounts.singleOrNull()?.takeIf { it > 0 } ?: return null
    val reference = referencePattern.find(text)?.groupValues?.get(1)
    val isMaeScanAndPay = rule.source == BankSource.MAE.name && maeScanAndPay.containsMatchIn(raw)
    val hasMaeReceiptFormat = maeFundsReceived.containsMatchIn(raw)
    if (rule.source == BankSource.TNG.name && hasMaeReceiptFormat) return null
    val isMaeFundsReceived = rule.source == BankSource.MAE.name && hasMaeReceiptFormat
    val isTngReceipt = rule.source == BankSource.TNG.name && tngAppReceipt.containsMatchIn(raw)
    val tngMerchant = if (rule.source == BankSource.TNG.name) extractCounterparty(raw, tngMerchantDebit) else null
    val counterparty = if (isMaeScanAndPay) extractCounterparty(raw, maeScanAndPay)
        else tngMerchant ?: extractCounterparty(raw)
    val builtInOut = isMaeScanAndPay || tngMerchant != null || spent.containsMatchIn(text)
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
        isTngReceipt && !isOut && !transferOut -> BankMatch(amount, Kind.TRANSFER, 1, false, reference, counterparty)
        successfulTransfer && !isIn -> BankMatch(amount, Kind.TRANSFER, -1, false, reference, counterparty)
        // An unlabeled credit could be an internal move. Do not post it as income automatically.
        isMaeFundsReceived && !isOut -> BankMatch(amount, Kind.TRANSFER, 1, false, reference)
        isOut && !isIn && !incomeInterest && !incomeRefund -> BankMatch(amount, Kind.EXPENSE, -1, builtInOut || reference != null, reference, counterparty)
        isIn && !isOut && !incomeInterest && !incomeRefund -> BankMatch(amount, Kind.INCOME, 1, builtInIn || reference != null, reference, counterparty)
        else -> null
    }
}

private val reviewTransactionWords = Regex(
    """\b(?:payment|purchase|transfer|credited|received|deposit|reload|top[ -]?up|debit(?:ed)?|transaction|bayaran|pindahan|diterima)\b|收款|收到|付款|支付|入[账帳賬]|扣[款除]|[转轉][账帳賬]|充值|交易""",
    RegexOption.IGNORE_CASE
)

// Only keep minimal metadata for a transaction-like notification we cannot classify.
// Do not keep offers, credentials, requests, future receipts, or whole unparsed messages.
fun unmatchedReviewAmount(raw: String, rule: SourceRule): Long? {
    if (!rule.enabled || raw.length > 2000 || rule.source == BankSource.PBB_SMS.name || rule.source == BankSource.MYPB.name) return null
    val text = raw.lowercase(Locale.ROOT)
    if (credential.containsMatchIn(text) || nonTransaction.containsMatchIn(text) ||
        futureReceipt.containsMatchIn(text) || !reviewTransactionWords.containsMatchIn(text) ||
        Regex("""\b(?:offer|cashback offer|discount|earn up to|eligible|reminder|request)\b""").containsMatchIn(text)) return null
    if (rule.requiredText.isNotBlank() && !text.contains(rule.requiredText.trim().lowercase(Locale.ROOT))) return null
    val amounts = amountPattern.findAll(text).mapNotNull { parseSen(it.groupValues[1]) }.filter { it > 0 }.distinct().toList()
    return if (amounts.isEmpty()) null else amounts.singleOrNull() ?: 0L
}

private fun notificationDigest(identity: String): String =
    MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") { "%02x".format(it) }

fun unmatchedNotificationId(source: BankSource, key: String, posted: Long): String =
    notificationDigest("unmatched|${source.name}|$key|$posted")

fun notificationId(source: BankSource, key: String, posted: Long, match: BankMatch): String {
    val identity = match.reference ?: listOf(key, posted, match.kind, match.amount).joinToString("|")
    return notificationDigest("${source.name}|$identity")
}

const val transferPairWindow = 5 * 60 * 1000L

fun directEntryKind(rule: SourceRule, match: BankMatch): Kind? {
    if (rule.source == BankSource.PBB_SMS.name || rule.source == BankSource.MYPB.name || !rule.enabled || !rule.automatic || rule.walletId == null) return null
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

enum class CaptureStatus(val label: String) {
    DISABLED("来源未启用"), NO_AMOUNT("通知中未读到 RM 金额"), UNMATCHED("未识别为已完成交易"),
    DUPLICATE("已处理过"), PENDING("已放入待确认"), POSTED("已直接入账"), FAILED("读取或记账失败")
}

data class CaptureResult(
    val status: CaptureStatus, val item: InboxItem? = null,
    val addedToReview: Boolean = status == CaptureStatus.PENDING
)
data class SourceNotificationStatus(val posted: Long, val status: CaptureStatus)
data class NotificationMonitorState(
    val connected: Boolean = false,
    val scanRunning: Boolean = false,
    val scanMessage: String? = null,
    val sources: Map<BankSource, SourceNotificationStatus> = emptyMap()
)

class BankNotificationService : NotificationListenerService() {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    companion object {
        private val monitor = MutableStateFlow(NotificationMonitorState())
        val state = monitor.asStateFlow()
        private var connectedService: BankNotificationService? = null

        // Entry points are called on the main thread, like the Android listener callbacks.
        fun reconnect(context: Context) {
            if (connectedService != null) return
            runCatching { NotificationListenerService.requestRebind(ComponentName(context, BankNotificationService::class.java)) }
        }

        fun scanOrReconnect(context: Context) {
            val service = connectedService
            if (service != null) {
                service.scanActive(showResult = true)
            } else {
                monitor.value = monitor.value.copy(scanMessage = "正在请求连接。连接成功后会补读最近通知。")
                reconnect(context)
            }
        }
    }

    override fun onListenerConnected() {
        val showResult = !monitor.value.connected && monitor.value.scanMessage != null
        connectedService = this
        monitor.value = monitor.value.copy(connected = true, scanRunning = false, scanMessage = null)
        scanActive(showResult)
    }

    override fun onListenerDisconnected() {
        clearConnection()
    }

    override fun onNotificationPosted(item: StatusBarNotification) {
        val source = sourceFor(item) ?: return
        worker.launch {
            val result = capture(source, item, allowAutomatic = true)
            result.item?.let { captured -> runCatching { showTransactionAlert(this@BankNotificationService, source, captured) } }
        }
    }

    private fun scanActive(showResult: Boolean) {
        if (monitor.value.scanRunning) return
        monitor.value = monitor.value.copy(scanRunning = true, scanMessage = null)
        val now = System.currentTimeMillis()
        val active = runCatching { activeNotifications.orEmpty() }.getOrNull()
        if (active == null) {
            monitor.value = monitor.value.copy(scanRunning = false, scanMessage = "暂时读不到通知栏，可稍后重试。")
            return
        }
        worker.launch {
            var seen = 0
            var added = 0
            for (item in active) {
                if (connectedService !== this@BankNotificationService) break
                val source = sourceFor(item) ?: continue
                if (now - item.postTime !in 0..86_400_000L) continue
                seen++
                if (capture(source, item, allowAutomatic = false).addedToReview) added++
            }
            if (connectedService === this@BankNotificationService) {
                val message = if (showResult) "读到 $seen 条受支持 App 的通知，新增 $added 条需核对的通知。" else null
                monitor.value = monitor.value.copy(scanRunning = false, scanMessage = message)
            }
        }
    }

    private fun sourceFor(item: StatusBarNotification): BankSource? {
        if (item.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        BankSource.entries.firstOrNull { it.packageName == item.packageName }?.let { return it }
        // Only the default SMS app is eligible; never request SMS inbox access.
        if (item.packageName != Telephony.Sms.getDefaultSmsPackage(this)) return null
        return BankSource.PBB_SMS.takeIf {
            notificationBody(item).trimStart().let(publicBankSmsPrefix::containsMatchIn)
        }
    }

    private fun notificationBody(item: StatusBarNotification): String {
        val extras = item.notification.extras
        return (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n"))
            ?.toString().orEmpty()
    }

    private suspend fun capture(source: BankSource, item: StatusBarNotification, allowAutomatic: Boolean): CaptureResult {
        val result = try {
            (application as VuloraApplication).ledger.capture(source, item.key, item.postTime, allowAutomatic) {
                val body = notificationBody(item)
                if (source == BankSource.PBB_SMS) body
                else listOfNotNull(item.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                    body.takeIf { it.isNotBlank() }).distinct().joinToString("\n")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            CaptureResult(CaptureStatus.FAILED)
        }
        // The report contains a source, time and outcome, without retaining any notification text.
        val statuses = monitor.value.sources
        val previous = statuses[source]
        val replace = previous == null || item.postTime > previous.posted ||
            (item.postTime == previous.posted && result.status != CaptureStatus.DUPLICATE)
        if (replace) {
            val newest = SourceNotificationStatus(item.postTime, result.status)
            monitor.value = monitor.value.copy(sources = statuses + (source to newest))
        }
        return result
    }

    private fun clearConnection() {
        if (connectedService === this) {
            connectedService = null
            monitor.value = monitor.value.copy(connected = false, scanRunning = false, scanMessage = null)
        }
    }

    override fun onDestroy() {
        clearConnection()
        worker.cancel()
        super.onDestroy()
    }
}
