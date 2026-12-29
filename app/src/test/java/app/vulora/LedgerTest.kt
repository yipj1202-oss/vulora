package app.vulora

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import javax.crypto.AEADBadTagException

class LedgerTest {
    private val day = today().toEpochDay()
    private val bank = Wallet("bank", "Maybank Savings", "BANK", 100_000L)
    private val wallet = Wallet("wallet", "TNG eWallet", "WALLET", 4_000L)
    private val rule = SourceRule("TNG", true, wallet.id, false, "", "", "")

    @Test fun categorizesTngPhysicalCardReloadAsTransportButNotEwalletReload() {
        val merchant = "Touch 'n Go Sdn Bhd - EV2 OTA Reload"
        val debit = requireNotNull(parseBankText(
            "付款至：$merchant\n$merchant: RM12.00 已从您的TNG eWallet中扣除。", rule
        ))
        assertEquals(1200L, debit.amount)
        assertEquals(Kind.EXPENSE, debit.kind)
        assertEquals("交通", notificationExpenseCategory(rule.source, debit.kind, debit.counterparty))
        assertEquals("交通", notificationExpenseCategory(rule.source, Kind.EXPENSE, "EV2 OTA Reload"))
        assertNull(notificationExpenseCategory(rule.source, Kind.TRANSFER, merchant))
        assertNull(notificationExpenseCategory(BankSource.MAE.name, Kind.EXPENSE, merchant))
        assertNull(notificationExpenseCategory(rule.source, Kind.EXPENSE, "Touch 'n Go eWallet Reload"))
        assertNull(notificationExpenseCategory(rule.source, Kind.EXPENSE, "EV2 OTA Reload Refund"))
    }

    @Test fun dailySpendingCountsOnlyPostedExpensesOnTheSelectedDay() {
        val selected = LocalDate.of(2026, 7, 18)
        val key = selected.toEpochDay()
        val meal = Entry("meal", Kind.EXPENSE.name, 1400, bank.id, null, key, "餐饮", "")
        val snapshot = LedgerSnapshot(listOf(bank, wallet), listOf(
            meal,
            meal.copy(id = "coffee", walletId = wallet.id, amount = 625),
            meal.copy(id = "previous", day = key - 1, amount = 200),
            meal.copy(id = "reload", kind = Kind.TRANSFER.name, toId = wallet.id, amount = 1000),
            meal.copy(id = "refund", kind = Kind.REFUND.name, amount = 200),
            meal.copy(id = "income", kind = Kind.INCOME.name, amount = 100),
            meal.copy(id = "adjust", kind = Kind.ADJUST.name, amount = -35),
        ))
        assertEquals(DailySpending(2025, 2), snapshot.dailySpending(selected))
        assertEquals(DailySpending(200, 1), snapshot.dailySpending(selected.minusDays(1)))
        assertEquals(DailySpending(0, 0), snapshot.dailySpending(selected.plusDays(1)))
        val malaysiaMidnight = java.time.Instant.parse("2026-07-17T16:00:00Z").toEpochMilli()
        assertEquals(selected, dateAt(malaysiaMidnight))
    }

    @Test fun recognizesTngChineseMerchantDebitOnlyOnMatchingSource() {
        val text = "付款至：SAMPLE SHOP\nSAMPLE SHOP: RM21.35 已从您的TNG eWallet中扣除。 商家参考编号123ABC"
        val match = requireNotNull(parseBankText(text, rule))
        assertEquals(2135L, match.amount)
        assertEquals(Kind.EXPENSE, match.kind)
        assertEquals("SAMPLE SHOP", match.counterparty)
        assertTrue(match.certain)
        assertNull(parseBankText(text, rule.copy(source = "MAE")))
        assertNull(parseBankText(text.replace("中扣除", "中扣除失败"), rule))
        assertNull(parseBankText("You've just earned 25 points! You paid RM21.35.", rule))
    }

    @Test fun recognizesMaeFundsReceivedButDoesNotAutoPostAnUnlabeledCredit() {
        val mae = rule.copy(source = "MAE", walletId = bank.id, automatic = true, automaticTransfers = true)
        val text = "Maybank2u: Funds Received\nYou've just received RM 12.35 in your account ending ***1234. REF: ABC123"
        val match = requireNotNull(parseBankText(text, mae))
        assertEquals(1235L, match.amount)
        assertEquals(Kind.TRANSFER, match.kind)
        assertEquals(1, match.direction)
        assertNull(match.counterparty)
        assertNull(directEntryKind(mae, match))
        assertNull(parseBankText(text, rule))
        assertNull(parseBankText(text.replace("You've just received", "You may receive"), mae))
        assertNull(parseBankText("$text\nBalance: RM55.00", mae))
    }

    @Test fun publicBankCardSmsUsesChargeRatherThanSmsPrefixAndRequiresReview() {
        val smsRule = rule.copy(source = BankSource.PBB_SMS.name, automatic = true)
        val parsed = parseBankText(
            "RM0 PBB/PIBB:TQ for using your card ending 1234 at SAMPLE CAFE-MY KUALA LUMPUR RM47.80 05/02/26 17:05:24. For enquiry, pls call Public Bank.",
            smsRule
        )!!
        assertEquals(4780L, parsed.amount)
        assertEquals(Kind.EXPENSE, parsed.kind)
        assertEquals("SAMPLE CAFE-MY KUALA LUMPUR", parsed.counterparty)
        assertEquals(-1, parsed.direction)
        assertNull(directEntryKind(smsRule, parsed.copy(certain = true)))
    }

    @Test fun publicBankCardSmsRejectsTruncatedNonTransactionAndAmbiguousMessages() {
        val smsRule = rule.copy(source = BankSource.PBB_SMS.name)
        val complete = "RM0 PBB/PIBB:TQ for using your card ending 1234 at SAMPLE CAFE RM1,234.56 05/02/26 17:05:24."
        assertEquals(123456L, parseBankText(complete, smsRule)?.amount)
        assertNull(parseBankText(complete.substringBefore("17:05"), smsRule))
        assertNull(parseBankText(complete.replace("SAMPLE CAFE", "SAMPLE CAFE RM20"), smsRule))
        assertNull(parseBankText("RM0 PBB/PIBB:Your OTP is 112233 for RM47.80.", smsRule))
        assertNull(parseBankText("Forwarded: " + complete, smsRule))
        assertNull(parseBankText(complete.replace("RM1,234.56", "RM0.00"), smsRule))
        assertNull(parseBankText(complete, rule))
    }

    @Test fun parsesSenWithoutFloatingPointOrSilentRounding() {
        assertEquals(123_456L, parseSen("1,234.56"))
        assertEquals(-1L, parseSen("-0.01"))
        assertNull(parseSen("0.001"))
        assertNull(parseSen("12,3"))
        assertNull(parseSen("1E3"))
    }

    @Test fun transferChangesBothWalletsWithoutChangingAssetsOrIncome() {
        val transfer = Entry("move", Kind.TRANSFER.name, 7_000L, bank.id, wallet.id, day, "", "转入钱包")
        val snapshot = LedgerSnapshot(listOf(bank, wallet), listOf(transfer))
        assertEquals(93_000L, snapshot.balance(bank))
        assertEquals(11_000L, snapshot.balance(wallet))
        assertEquals(104_000L, snapshot.total())
        assertEquals(104_000L, snapshot.trend(YearMonth.from(today())).last())
        assertEquals(0L, transfer.net())
        assertFalse(transfer.isIncome())
    }

    @Test fun handlesIncomeRefundInterestAndAdjustmentSeparately() {
        val rows = listOf(
            Entry("coffee", "EXPENSE", 1_250L, bank.id, null, day, "餐饮", "咖啡"),
            Entry("salary", "INCOME", 8_000L, bank.id, null, day, "薪资", ""),
            Entry("interest", "INTEREST", 11L, bank.id, null, day, "利息", ""),
            Entry("refund", "REFUND", 500L, bank.id, null, day, "退款", ""),
            Entry("correction", "ADJUST", -1L, bank.id, null, day, "", "")
        )
        val snapshot = LedgerSnapshot(listOf(bank), rows)
        validateSnapshot(snapshot)
        assertEquals(107_260L, snapshot.total())
        assertEquals(8_511L, rows.filter(Entry::isIncome).sumOf(Entry::amount))
    }

    @Test fun notificationRejectsCredentialsAndAmbiguousAmounts() {
        assertNull(parseBankText("OTP to complete Payment successful RM12.50", rule))
        assertNull(parseBankText("Payment successful RM12.50. Remaining RM45.00", rule))
        assertNull(parseBankText("Payment failed RM12.50", rule))
        assertNull(parseBankText("Payment successful RM12.500", rule))
        val parsed = parseBankText("Payment successful RM12.50. Reference: A9Z551", rule)!!
        assertEquals(1_250L, parsed.amount)
        assertEquals(Kind.EXPENSE, parsed.kind)
        assertEquals(
            notificationId(BankSource.TNG, "first", 123L, parsed),
            notificationId(BankSource.TNG, "updated", 124L, parsed)
        )
    }

    @Test fun recognizesMaeScanAndPayAsAnOutgoingExpense() {
        val mae = rule.copy(source = "MAE", walletId = bank.id)
        val alert = "Maybank2u: Scan & Pay\nSuccessful payment of RM 13.45 to SAMPLE SHOP"
        val match = requireNotNull(parseBankText(alert, mae))
        assertEquals(1_345L, match.amount)
        assertEquals(Kind.EXPENSE, match.kind)
        assertEquals(-1, match.direction)
        assertEquals("SAMPLE SHOP", match.counterparty)
        assertNull(directEntryKind(mae, match))
        assertEquals(Kind.EXPENSE, directEntryKind(mae.copy(automatic = true), match))
        assertNull(parseBankText(alert, rule))
        assertNull(parseBankText(alert.replace("Scan & Pay", "Notice"), mae))
    }

    @Test fun maeScanAndPayDoesNotAcceptNonfinalOrAmbiguousAlerts() {
        val mae = rule.copy(source = "MAE", walletId = bank.id)
        val title = "Maybank2u: Scan & Pay\n"
        val success = "Successful payment of RM 13.45 to SAMPLE SHOP"
        assertNull(parseBankText(title + "Unsuccessful payment of RM 13.45 to SAMPLE SHOP", mae))
        assertNull(parseBankText(title + "Pending payment of RM 13.45 to SAMPLE SHOP", mae))
        assertNull(parseBankText(title + success + "\nPlease approve this transaction via Secure2u", mae))
        assertNull(parseBankText(title + success + "\nBalance: RM 50.00", mae))
        assertNull(parseBankText(title + success.replace("13.45", "13.456"), mae))
    }

    @Test fun recognizesDirectionalTransfersAndRequiresAnUnambiguousPair() {
        val incoming = parseBankText("Transfer received RM20.00", rule)!!
        val outgoing = parseBankText("Transfer successful RM20.00", rule)!!
        assertEquals(1, incoming.direction)
        assertEquals(-1, outgoing.direction)
        val debit = InboxItem("a", "MAE", 2_000L, "TRANSFER", -1, 100L, bank.id)
        val credit = InboxItem("b", "TNG", 2_000L, "TRANSFER", 1, 101L, wallet.id)
        assertEquals(credit, suggestedTransfer(debit, listOf(debit, credit)))
        assertNull(suggestedTransfer(debit, listOf(debit, credit, credit.copy(id = "c"))))
        assertNull(suggestedTransfer(credit, listOf(debit, credit, credit.copy(id = "c"))))
        assertNull(suggestedTransfer(debit, listOf(debit, credit.copy(received = 600_000L))))
    }

    @Test fun recognizesTngRemittancesAndPreservesRecipient() {
        val samples = listOf(
            "汇款成功\nRM 0.01已成功汇款到 DEMO RECIPIENT。",
            "匯款成功\n已成功匯款MYR 0.01。收款人：DEMO RECIPIENT。",
            "Transfer success\nYou have successfully transferred RM 0.01 to DEMO RECIPIENT."
        )
        for (sample in samples) {
            val transaction = requireNotNull(parseBankText(sample, rule))
            assertEquals(1L, transaction.amount)
            assertEquals(Kind.TRANSFER, transaction.kind)
            assertEquals(-1, transaction.direction)
            assertEquals("DEMO RECIPIENT", transaction.counterparty)
            assertFalse(transaction.certain)
        }
    }

    @Test fun transferVariantsPreserveDirectionAndRejectNonFinalAlerts() {
        assertEquals(1, parseBankText("Transfer Successful\nYou received RM 10.00 from SAMPLE PAYER.", rule)?.direction)
        assertEquals("SAMPLE PAYER", parseBankText("Pemindahan diterima\nRM 10.00 diterima daripada SAMPLE PAYER.", rule)?.counterparty)
        assertEquals(Kind.REFUND, parseBankText("收到退款：RM 10.00。退款到账", rule)?.kind)
        assertEquals(Kind.EXPENSE, parseBankText("付款\n您已支付了RM30.00给示例商户。", rule)?.kind)
        assertNull(parseBankText("汇款处理中\nRM 0.01拟汇款到 DEMO RECIPIENT。", rule))
        assertNull(parseBankText("Secure2u\nApprove your transfer to DEMO RECIPIENT for RM 10.00", rule.copy(source = "MAE")))
        assertNull(parseBankText("Bill marked as paid\nRM 10.00 sent to DEMO RECIPIENT", rule.copy(source = "RYT")))
    }

    @Test fun recognizesIncomingMoneyWithAmountBeforePayer() {
        val tng = requireNotNull(parseBankText(
            "收款提醒\n您已收到RM 0.01 来自 SAMPLE PAYER 用于 资金转账。", rule
        ))
        assertEquals(1L, tng.amount)
        assertEquals(Kind.TRANSFER, tng.kind)
        assertEquals(1, tng.direction)
        assertEquals("SAMPLE PAYER", tng.counterparty)
        assertNull(directEntryKind(rule.copy(automatic = true), tng))
        assertEquals(Kind.INCOME, directEntryKind(rule.copy(automatic = true, automaticTransfers = true), tng))

        val english = parseBankText("You received a transfer of RM 15.00 from SAMPLE PAYER.", rule.copy(source = "MAE"))
        assertEquals(1, english?.direction)
        assertEquals("SAMPLE PAYER", english?.counterparty)
        val malay = parseBankText("Anda telah menerima RM 20.00 daripada SAMPLE PAYER.", rule.copy(source = "RYT"))
        assertEquals(1, malay?.direction)
        assertEquals("SAMPLE PAYER", malay?.counterparty)

        assertEquals(Kind.REFUND, parseBankText("Refund received RM 12.00 from SAMPLE SHOP.", rule)?.kind)
        assertNull(parseBankText("您已收到RM 10.00 来自 SAMPLE SHOP 的优惠券。", rule))
        assertNull(parseBankText("汇款处理中\n您已收到RM 0.01 来自 SAMPLE PAYER。", rule))
        assertNull(parseBankText("您将收到RM 0.01 来自 SAMPLE PAYER。", rule))
    }

    @Test fun directPostingRequiresAnAssignedWalletAndExplicitTransferOptIn() {
        val direct = rule.copy(automatic = true)
        val spend = requireNotNull(parseBankText("Payment successful RM12.50", rule))
        val transfer = requireNotNull(parseBankText("汇款成功\nRM 0.01已成功汇款到 DEMO RECIPIENT。", rule))
        val transfersEnabled = direct.copy(automaticTransfers = true)
        assertNull(directEntryKind(rule, spend))
        assertNull(directEntryKind(direct.copy(walletId = null), spend))
        assertEquals(Kind.EXPENSE, directEntryKind(direct, spend))
        assertNull(directEntryKind(direct, transfer))
        assertEquals(Kind.EXPENSE, directEntryKind(transfersEnabled, transfer))
        val incoming = requireNotNull(parseBankText("Transfer received RM15.00 from SAMPLE PAYER.", rule))
        assertEquals(Kind.INCOME, directEntryKind(transfersEnabled, incoming))
        val ambiguous = requireNotNull(parseBankText("Transfer successful RM15.00", rule))
        assertNull(directEntryKind(transfersEnabled, ambiguous))
    }

    @Test fun reviewSuggestsTheBoundOrOnlyMatchingWallet() {
        val pending = InboxItem("alert", "TNG", 1L, "TRANSFER", -1, 100L, null)
        val mae = Wallet("mae", "MAE Wallet", "WALLET", 0)
        val pocket = Wallet("save", "Ryt Save Pocket", "BANK", 0)
        val wallets = listOf(bank, wallet, mae, pocket)
        assertEquals(wallet.id, suggestedNotificationWallet(pending, wallets, null))
        assertEquals(bank.id, suggestedNotificationWallet(pending, wallets, rule.copy(walletId = bank.id)))
        assertEquals(wallet.id, suggestedNotificationWallet(pending.copy(walletHint = wallet.id), wallets, null))
        assertNull(suggestedNotificationWallet(pending.copy(source = "MAE"), wallets, null))
        assertEquals(mae.id, suggestedNotificationWallet(pending.copy(source = "MAE"), listOf(mae, wallet), null))
        assertNull(suggestedNotificationWallet(pending.copy(source = "RYT"), wallets, null))
    }

    @Test fun csvRetainsQuotesNewlinesAndNonAsciiText() {
        val note = "=餐饮, \"午饭\"\n第二行"
        val entry = Entry("meal", "EXPENSE", 1_250L, bank.id, null, day, "餐饮", note)
        val snapshot = LedgerSnapshot(listOf(bank, wallet), listOf(entry))
        val csv = encodeCsv(snapshot)
        assertTrue(csv.contains("'=餐饮"))
        assertEquals(snapshot, decodeCsv(csv))
        assertThrows(IllegalArgumentException::class.java) { decodeCsv(csv + "\"unterminated") }
    }

    @Test fun recognizesTngOfficialEnglishPaymentPattern() {
        val rule = SourceRule("TNG", true, wallet.id, true, "", "", "", true)
        val match = parseBankText("You have received payment from Example Sdn Bhd : RM1,234.56", rule)
        assertEquals(123_456L, match?.amount)
        assertEquals(Kind.TRANSFER, match?.kind)
        assertEquals("Example Sdn Bhd", match?.counterparty)
        assertEquals(Kind.INCOME, match?.let { directEntryKind(rule, it) })
    }

    @Test fun interestUsesDatedWalletBalancesAndDoesNotPostEstimates() {
        val account = bank.copy(opening = 100_000, interestBasisPoints = 365, interestStart = day, interestDays = 3)
        val savings = wallet.copy(opening = 0)
        val transfer = Entry("move", "TRANSFER", 40_000, bank.id, wallet.id, day + 1, "", "")
        val credit = Entry("credit", "INTEREST", 10, bank.id, null, day, "利息", "")
        val snapshot = LedgerSnapshot(listOf(account, savings), listOf(transfer, credit))
        val projection = snapshot.interestDays(account, LocalDate.ofEpochDay(day + 1)).associateBy { it.day.toEpochDay() }
        assertEquals(10L, projection[day]?.estimateSen)
        assertEquals(10L, projection[day]?.creditedSen)
        assertEquals(6L, projection[day + 1]?.estimateSen)
        assertEquals(6L, projection[day + 2]?.estimateSen)
        assertEquals(100_010L, snapshot.total())
        assertEquals(snapshot, decodeCsv(encodeCsv(snapshot)))
        assertNull(snapshot.interestDays(account.copy(name = "TNG GO+")).single().estimateSen)
    }

    @Test fun interestPreviewGrowsAndOffsetsNextDayCreditsWithoutPostingIncome() {
        val account = bank.copy(opening = 100_000, interestBasisPoints = 475, interestStart = day, interestDays = 3)
        val first = LocalDate.ofEpochDay(day)
        val empty = LedgerSnapshot(listOf(account), emptyList())
        fun preview(snapshot: LedgerSnapshot, offset: Long): InterestBalancePreview? {
            val date = first.plusDays(offset)
            return snapshot.interestDays(account, date).balancePreview(account, snapshot.balance(account), date)
        }
        assertNull(preview(empty, -1))
        assertEquals(100_013L, preview(empty, 0)?.balanceWithEstimateSen)
        assertEquals(100_026L, preview(empty, 1)?.balanceWithEstimateSen)
        assertEquals(100_039L, preview(empty, 9)?.balanceWithEstimateSen)
        assertEquals(100_000L, empty.total())
        val credited = empty.copy(entries = listOf(Entry("interest", Kind.INTEREST.name, 13, account.id, null, day + 1, "利息", "")))
        assertEquals(InterestBalancePreview(100_013, 13), preview(credited, 1))
        assertEquals(100_026L, preview(credited, 1)?.balanceWithEstimateSen)
        val settled = credited.copy(entries = credited.entries + Entry("final", Kind.INTEREST.name, 26, account.id, null, day + 3, "利息", ""))
        assertEquals(InterestBalancePreview(100_039, 0), preview(settled, 3))
        assertEquals(39L, settled.entries.filter(Entry::isIncome).sumOf(Entry::amount))
    }

    @Test fun totalInterestPreviewOnlyAddsUncreditedAmountAcrossWallets() {
        val first = LocalDate.ofEpochDay(day)
        val account = bank.copy(opening = 100_000, interestBasisPoints = 475, interestStart = day, interestDays = 3)
        val other = wallet.copy(opening = 100_000, interestBasisPoints = 475, interestStart = day + 1, interestDays = 3)
        val credited = Entry("credit", Kind.INTEREST.name, 13, account.id, null, day + 1, "", "")
        val snapshot = LedgerSnapshot(listOf(account, other), listOf(credited))
        assertEquals(26L, snapshot.totalUncreditedInterest(first.plusDays(1)))
        assertEquals(200_013L, snapshot.total())
        assertEquals(13L, snapshot.entries.filter(Entry::isIncome).sumOf(Entry::amount))
    }

    @Test fun totalInterestPreviewDoesNotInventEstimatesForUnconfiguredOrManualAccounts() {
        val goPlus = bank.copy(name = "TNG GO+", interestBasisPoints = 475, interestStart = day, interestDays = 3)
        val later = wallet.copy(interestBasisPoints = 475, interestStart = day + 1, interestDays = 3)
        val snapshot = LedgerSnapshot(listOf(goPlus, later), emptyList())
        assertNull(snapshot.totalUncreditedInterest(LocalDate.ofEpochDay(day)))
    }

    @Test fun updaterUsesReleaseAssetBeforeApiAndFallsBackOnUnavailableManifest() {
        kotlinx.coroutines.runBlocking {
            val digest = "a".repeat(64)
            val next = validatedUpdate("0.3.3", 100, digest)
            assertEquals(next, checkPublishedVersion("0.3.2", { next }, { error("API not needed") }))
            assertNull(checkPublishedVersion("0.3.3", { next }, { error("API not needed") }))
            assertEquals(next, checkPublishedVersion("0.3.2", { throw java.io.IOException("Unavailable") }, { next }))
            assertEquals(next, checkPublishedVersion("0.3.2", { validatedUpdate("0.3.3", 100, "bad") }, { next }))
        }
    }

    @Test fun updateComparisonIsNumericAndExcludesPrereleases() {
        assertTrue(newerVersion("0.10.0", "0.3.0"))
        assertFalse(newerVersion("0.3.0", "0.3.0"))
        assertFalse(newerVersion("0.2.99", "0.3.0"))
        assertFalse(newerVersion("0.4.0-beta", "0.3.0"))
    }

    @Test fun encryptedBackupAuthenticatesHeaderAndContents() {
        val password = "a-portable-vault".toCharArray()
        val data = "vulora 加密备份".encodeToByteArray()
        val encrypted = PortableBackup.encrypt(data, password)
        assertArrayEquals(data, PortableBackup.decrypt(encrypted, password))
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        assertThrows(AEADBadTagException::class.java) { PortableBackup.decrypt(encrypted, password) }
    }
}
