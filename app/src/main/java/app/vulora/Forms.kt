package app.vulora

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import java.time.LocalDate
import java.time.Instant
import java.time.format.DateTimeFormatter

private val notificationTime = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(malaysia)
private val presets = listOf(
    "Maybank Savings" to WalletType.BANK, "Public Bank 学费账户" to WalletType.BANK,
    "MAE Wallet" to WalletType.WALLET, "MAE Tabung" to WalletType.BANK,
    "Ryt Bank" to WalletType.BANK, "Ryt Save Pocket" to WalletType.BANK, "TNG eWallet" to WalletType.WALLET,
    "TNG GO+" to WalletType.WALLET, "Cash" to WalletType.CASH
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Choice(label: String, selected: String, options: List<Pair<String, String>>, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            options.firstOrNull { it.first == selected }?.second.orEmpty(), {},
            readOnly = true, singleLine = true, shape = MaterialTheme.shapes.medium, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable)
        )
        val colors = MaterialTheme.colorScheme
        ExposedDropdownMenu(open, onDismissRequest = { open = false },
            modifier = Modifier.heightIn(max = 340.dp),
            shape = MaterialTheme.shapes.large, containerColor = colors.surfaceContainerHigh,
            tonalElevation = 0.dp, shadowElevation = 6.dp) {
            options.forEach { (value, title) ->
                val active = value == selected
                DropdownMenuItem(
                    text = { Text(title, color = if (active) colors.primary else colors.onSurface,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal) },
                    modifier = Modifier.padding(horizontal = 8.dp)
                        .semantics { this.selected = active }
                        .then(if (active) Modifier.background(colors.primaryContainer, RoundedCornerShape(13.dp)) else Modifier),
                    trailingIcon = { if (active) Icon(Icons.Default.Check, null, tint = colors.primary) },
                    onClick = { open = false; select(value) }
                )
            }
        }
    }
}

@Composable
fun VuloraDialog(
    onDismissRequest: () -> Unit,
    title: String,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect {
                if (window != null && window.attributes.windowAnimations != R.style.VuloraDialogAnimation) {
                    window.setWindowAnimations(R.style.VuloraDialogAnimation)
                }
            }
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        },
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = 0.dp,
        text = text,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    )
}

@Composable
private fun Editor(
    title: String,
    enabled: Boolean,
    busy: Boolean,
    close: () -> Unit,
    save: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    VuloraDialog(
        onDismissRequest = { if (!busy) close() },
        title = title,
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        },
        confirmButton = { MotionButton(onClick = save, enabled = enabled && !busy) { Text(if (busy) "正在保存…" else "保存") } },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("取消") } }
    )
}

@Composable
fun Confirm(title: String, body: String, action: String, busy: Boolean, close: () -> Unit, run: () -> Unit) {
    VuloraDialog(onDismissRequest = { if (!busy) close() }, title = title, text = { Text(body) },
        confirmButton = { MotionButton(onClick = run, enabled = !busy) { Text(action) } },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("取消") } })
}

@Composable
private fun AmountField(value: String, label: String, change: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 20) change(it) }, label = { Text(label) }, prefix = { Text("RM ") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
        isError = value.isNotBlank() && parseSen(value) == null, modifier = Modifier.fillMaxWidth())
}

@Composable
fun LedgerDateRange(start: Long, end: Long, close: () -> Unit, select: (Long, Long) -> Unit) {
    var first by rememberSaveable { mutableStateOf(LocalDate.ofEpochDay(start).toString()) }
    var last by rememberSaveable { mutableStateOf(LocalDate.ofEpochDay(end).toString()) }
    val from = ledgerDate(first)
    val through = ledgerDate(last)
    Editor("筛选日期范围", from != null && through != null && from <= through, false, close, {
        if (from != null && through != null) select(from.toEpochDay(), through.toEpochDay())
    }) {
        DateText("开始日期", first) { first = it }
        DateText("结束日期", last) { last = it }
    }
}

private fun ledgerDate(value: String): LocalDate? =
    runCatching { LocalDate.parse(value) }.getOrNull()?.takeIf {
        it in LocalDate.of(1900, 1, 1)..today()
    }

@Composable
private fun DateText(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 10) change(it) }, label = { Text(label) },
        placeholder = { Text("YYYY-MM-DD") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
}

@Composable
fun AccountEditor(wallet: Wallet?, busy: Boolean, close: () -> Unit, save: (Wallet) -> Unit) {
    var name by rememberSaveable { mutableStateOf(wallet?.name.orEmpty()) }
    var type by rememberSaveable { mutableStateOf(wallet?.type ?: WalletType.BANK.name) }
    var opening by rememberSaveable { mutableStateOf(wallet?.opening?.let(::amountText) ?: "0.00") }
    var preset by rememberSaveable { mutableStateOf("") }
    val amount = parseSen(opening)
    Editor(if (wallet == null) "添加账户" else "编辑账户", name.isNotBlank() && amount != null, busy, close, {
        if (amount != null) {
            val updated = wallet?.copy(name = name.trim(), type = type, opening = amount)
                ?: Wallet(id(), name.trim(), type, amount)
            save(updated)
        }
    }) {
        if (wallet == null) {
            Choice("账户模板", preset, listOf("" to "自定义") + presets.map { it.first to it.first }) { selected ->
                preset = selected
                presets.firstOrNull { it.first == selected }?.let { (label, kind) -> name = label; type = kind.name }
            }
        }
        OutlinedTextField(name, { if (it.length <= 60) name = it }, singleLine = true, label = { Text("账户名称") },
            modifier = Modifier.fillMaxWidth())
        Choice("账户类型", type, WalletType.entries.map { it.name to it.label }) { type = it }
        AmountField(opening, "期初余额") { opening = it }
        if (wallet != null) Muted("期初余额是开始记账时的金额。要匹配今天的实际余额，可使用账户里的「校准余额」。")
    }
}

@Composable
fun InterestEditor(wallet: Wallet, busy: Boolean, close: () -> Unit, save: (Wallet) -> Unit) {
    var rate by rememberSaveable { mutableStateOf(wallet.interestBasisPoints.takeIf { it > 0 }?.let { amountText(it.toLong()) }.orEmpty()) }
    var first by rememberSaveable { mutableStateOf(wallet.interestStart.takeIf { wallet.interestDays > 0 }
        ?.let(LocalDate::ofEpochDay)?.toString() ?: today().toString()) }
    var duration by rememberSaveable { mutableStateOf((wallet.interestDays.takeIf { it > 0 } ?: 30).toString()) }
    val basisPoints = parseSen(rate)?.takeIf { it in 0..10_000 }?.toInt()
    val start = ledgerDate(first)
    val days = duration.toIntOrNull()?.takeIf { it in 1..365 }
    Editor("设置利息估算", basisPoints == 0 || basisPoints != null && start != null && days != null, busy, close, {
        if (basisPoints == 0) save(wallet.copy(interestBasisPoints = 0, interestStart = 0, interestDays = 0))
        else if (basisPoints != null && start != null && days != null) {
            save(wallet.copy(interestBasisPoints = basisPoints, interestStart = start.toEpochDay(), interestDays = days))
        }
    }) {
        OutlinedTextField(rate, { if (it.length <= 6) rate = it }, label = { Text("年利率") }, suffix = { Text("%") },
            supportingText = { Text("填 0 可关闭估算") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        DateText("生效日期", first) { first = it }
        OutlinedTextField(duration, { if (it.length <= 3) duration = it }, label = { Text("估算天数（1–365）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        Muted("根据每日账面余额估算。请按银行当期利率填写，实际利息可记为「利息」流水。")
    }
}

@Composable
fun InterestStatement(
    wallet: Wallet, days: List<DailyInterest>, now: LocalDate,
    preview: InterestBalancePreview?, close: () -> Unit, edit: () -> Unit
) {
    val ordered = days.filter { it.day <= now } + days.filter { it.day > now }.asReversed()
    VuloraDialog(onDismissRequest = close, title = "${wallet.name} · 每日利息", text = {
        if (days.isEmpty()) {
            Text(if (wallet.isGoPlus()) "GO+ 收益每天浮动，可通过「记一笔 → 利息」登记已收到的收益。"
                else "输入年利率可查看每日估算。已记入账本的利息也会显示在这里。")
        } else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            if (preview != null) item {
                Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("含预估利息 ${money(preview.balanceWithEstimateSen)}", style = MaterialTheme.typography.titleLarge)
                    Muted("账本余额 ${money(preview.bookedSen)} · 预估利息 ${money(preview.uncreditedSen)}")
                    Muted("累计至今日，含今天的估算；未入账的利息不计入收入。")
                }
                HorizontalDivider()
            }
            items(ordered, key = { it.day.toEpochDay() }) { day ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(day.day.toString(), style = MaterialTheme.typography.titleSmall)
                    day.estimateSen?.let { Muted("${if (day.day > now) "预估" else "估算"} ${money(it)}") }
                    day.creditedSen?.let { Muted("已入账 ${money(it)}") }
                }
                HorizontalDivider()
            }
        }
    }, confirmButton = {
        if (wallet.isGoPlus()) TextButton(onClick = close) { Text("关闭") }
        else Button(onClick = edit) { Text("设置估算") }
    }, dismissButton = if (wallet.isGoPlus()) null else {
        { TextButton(onClick = close) { Text("关闭") } }
    })
}

@Composable
fun CalibrationEditor(wallet: Wallet, balance: Long, busy: Boolean, close: () -> Unit, save: (Long) -> Unit) {
    var current by rememberSaveable { mutableStateOf(if (balance in -maxAmount..maxAmount) amountText(balance) else "") }
    val amount = parseSen(current)
    Editor("校准余额", amount != null, busy, close, { amount?.let(save) }) {
        Text(wallet.name)
        Muted("当前账面余额 ${money(balance)}。差额会写入一笔余额校准记录。")
        AmountField(current, "实际余额") { current = it }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryEditor(
    existing: Entry?, pending: InboxItem?, paired: InboxItem?, wallets: List<Wallet>, busy: Boolean,
    close: () -> Unit, delete: (Entry) -> Unit, undo: ((Entry) -> Unit)?,
    payees: List<PayeeRule>, save: (Entry, Boolean) -> Unit
) {
    val incomingTransfer = pending?.kind == Kind.TRANSFER.name && pending.direction == 1
    val fromHint = if (incomingTransfer && paired != null) paired.walletHint else pending?.walletHint
    val toHint = if (incomingTransfer) pending?.walletHint else paired?.walletHint
    val suggestedKind = when {
        pending?.kind == Kind.TRANSFER.name && paired == null && pending.direction < 0 -> Kind.EXPENSE.name
        pending?.kind == Kind.TRANSFER.name && paired == null && pending.direction > 0 -> Kind.INCOME.name
        else -> pending?.kind ?: Kind.EXPENSE.name
    }
    var kind by rememberSaveable { mutableStateOf(Kind.valueOf(existing?.kind ?: suggestedKind)) }
    var kindChosen by rememberSaveable { mutableStateOf(pending?.unmatched != true) }
    var from by rememberSaveable {
        mutableStateOf(existing?.walletId ?: fromHint ?: if (pending == null) wallets.firstOrNull()?.id.orEmpty() else "")
    }
    var to by rememberSaveable { mutableStateOf(existing?.toId ?: toHint.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf((existing?.amount ?: pending?.amount?.takeIf { it > 0L })?.let(::amountText).orEmpty()) }
    val known = normalizedParty(pending?.counterparty)
    val memory = DisplayOption.RULES in LocalDisplay.current
    val saved = if (memory) payees.firstOrNull { it.party == known }?.category else null
    var rememberParty by rememberSaveable { mutableStateOf(false) }
    var tag by rememberSaveable { mutableStateOf(existing?.tag.orEmpty()) }
    var category by rememberSaveable {
        val suggested = when {
            pending == null -> null
            kind == Kind.EXPENSE -> expenseSuggestion(pending.source, pending.counterparty, saved)
            pending.kind == Kind.TRANSFER.name && pending.direction != 0 && paired == null -> "转账"
            else -> notificationExpenseCategory(pending.source, kind, pending.counterparty)
        }
        mutableStateOf(existing?.category ?: suggested ?: defaultCategory(kind))
    }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: pendingNote(pending, paired)) }
    var day by rememberSaveable {
        mutableStateOf(existing?.day ?: pending?.received?.let { dateAt(it).toEpochDay() } ?: today().toEpochDay())
    }
    var datePicker by remember { mutableStateOf(false) }
    val value = parseSen(amount)
    val validAmount = if (kind == Kind.ADJUST) value != null && value != 0L else value != null && value > 0
    val fromValid = wallets.any { it.id == from }
    val toValid = kind != Kind.TRANSFER || from != to && wallets.any { it.id == to }

    Editor(if (existing != null) "编辑流水" else if (pending != null) "确认交易" else "记一笔",
        kindChosen && validAmount && fromValid && toValid, busy, close, {
            if (value != null) save(Entry(existing?.id ?: id(), kind.name, value, from, to.takeIf { kind == Kind.TRANSFER },
                day, category.takeUnless { kind == Kind.TRANSFER || kind == Kind.ADJUST }.orEmpty(), note.trim(), tag.trim()), rememberParty)
        }) {
        if (pending?.unmatched == true) Muted("这条通知未能确认交易类型。请核对原通知，再选择交易类型和金额。")
        if (paired != null) Muted("保存后，两条通知会合并为一笔内部转账。")
        if (pending?.kind == Kind.TRANSFER.name && paired == null) {
            Muted(when (pending.direction) {
                -1 -> "默认按转账支出记账。自己账户互转可改选「内部转账」。"
                1 -> "默认按转账收入记账。自己账户互转可改选「内部转账」。"
                else -> "请核对转账方向并选择交易类型。"
            })
        }
        if (paired != null) {
            Text(money(paired.amount), style = MaterialTheme.typography.titleLarge)
            val names = wallets.associateBy(Wallet::id)
            Text("${names[from]?.name.orEmpty()} → ${names[to]?.name.orEmpty()}")
        } else {
            val kinds = if (existing?.kind == Kind.ADJUST.name) listOf(Kind.ADJUST) else Kind.entries.filter { it != Kind.ADJUST }
            Choice("交易类型", if (kindChosen) kind.name else "", kinds.map { it.name to it.label }) { next ->
                kindChosen = true
                val previous = kind
                kind = Kind.valueOf(next)
                if (category == defaultCategory(previous)) category = defaultCategory(kind)
                if (incomingTransfer) {
                    if (kind == Kind.TRANSFER && from == to) from = ""
                    if (previous == Kind.TRANSFER && kind != Kind.TRANSFER) from = to
                }
            }
            AmountField(amount, "金额") { amount = it }
            Choice(if (kind == Kind.TRANSFER) "转出账户" else "账户", from, wallets.map { it.id to it.name }) { from = it }
            if (pending != null && from.isBlank() && kind != Kind.TRANSFER) {
                Muted("有多个可能的账户时，请选择这笔交易对应的账户。")
            }
            if (kind == Kind.TRANSFER) {
                Choice("转入账户", to, wallets.filter { it.id != from }.map { it.id to it.name }) { to = it }
                if (wallets.size < 2) Muted("内部转账需要两个账户。")
            } else if (kind != Kind.ADJUST) {
                Choice("分类", category, (categories + category).filter(String::isNotBlank).distinct().map { it to it }) { category = it }
            }
        }
        if (memory && kind == Kind.EXPENSE && paired == null) {
            val party = expenseParty(note)
            val knownCategory = payees.firstOrNull { it.party == party }?.category
            if (party != null && category !in listOf("", "转账", "其他", UNCLASSIFIED)) {
                if (knownCategory == category) Muted("已使用本机的收款方规则")
                else Toggle("以后都归到「$category」", "$party · 只影响以后的支出", rememberParty) { rememberParty = it }
            }
        }
        if (existing?.tag?.isNotEmpty() == true || DisplayOption.BATCH in LocalDisplay.current) {
            OutlinedTextField(tag, { if (it.length <= 40) tag = it }, label = { Text("活动标签（可选）") },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        OutlinedTextField(note, { if (it.length <= 200) note = it }, label = { Text("备注") },
            modifier = Modifier.fillMaxWidth(), maxLines = 3)
        OutlinedButton(onClick = { datePicker = true }) { Text("日期  ${LocalDate.ofEpochDay(day)}") }
        if (existing != null) {
            if (undo != null) ActionRow("撤销自动入账", destructive = true) { undo(existing) }
            else ActionRow("删除此流水", destructive = true) { delete(existing) }
        }
    }
    if (datePicker) {
        val dateState = rememberDatePickerState(initialSelectedDateMillis = day * 86_400_000,
            yearRange = 1900..today().year, selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / 86_400_000 <= today().toEpochDay()
            })
        DatePickerDialog(onDismissRequest = { datePicker = false },
            confirmButton = { TextButton(onClick = {
                dateState.selectedDateMillis?.let { day = it / 86_400_000 }
                datePicker = false
            }) { Text("确定") } },
            dismissButton = { TextButton(onClick = { datePicker = false }) { Text("取消") } }) {
            DatePicker(dateState, showModeToggle = false)
        }
    }
}

private fun defaultCategory(kind: Kind) = when (kind) {
    Kind.REFUND -> "退款"
    Kind.INTEREST -> "利息"
    Kind.TRANSFER -> "转账"
    Kind.EXPENSE -> UNCLASSIFIED
    else -> "其他"
}

private fun pendingNote(item: InboxItem?, paired: InboxItem?): String {
    if (item == null) return ""
    val source = BankSource.valueOf(item.source).label
    if (paired != null) return "内部转账 · $source / ${BankSource.valueOf(paired.source).label}"
    val party = item.counterparty.takeIf(String::isNotBlank) ?: return source
    val description = when {
        item.kind == Kind.TRANSFER.name && item.direction < 0 -> "转给：$party"
        item.kind == Kind.TRANSFER.name -> "来自：$party"
        item.direction < 0 -> "商户：$party"
        else -> "对方：$party"
    }
    return "$description · $source".take(200)
}

@Composable
fun SettingsPage(
    model: LedgerViewModel, wallets: List<Wallet>, rules: List<SourceRule>, access: Boolean,
    requestNotifications: () -> Unit, alertsEnabled: Boolean, requestAlerts: () -> Unit,
    lockEnabled: Boolean, changeLock: (Boolean) -> Unit, darkMode: Boolean,
    darkModePreference: Boolean?, changeTheme: ThemeChange,
    foxTheme: Boolean, changeFoxTheme: (Boolean) -> Unit,
    backup: (Boolean, BackupFormat, CharArray) -> Unit
) {
    val ruleMap = rules.associateBy(SourceRule::source)
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val monitor by BankNotificationService.state.collectAsState()
    var sourceEditor by remember { mutableStateOf<BankSource?>(null) }
    var format by rememberSaveable { mutableStateOf(BackupFormat.ENCRYPTED) }
    var pendingChoice by remember { mutableStateOf<Boolean?>(null) }
    var restore by remember { mutableStateOf(false) }
    var restorePrevious by remember { mutableStateOf(false) }

    fun pick(importing: Boolean) {
        if (format == BackupFormat.ENCRYPTED) pendingChoice = importing
        else backup(importing, format, charArrayOf())
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 24.dp)) {
        Section("外观")
        if (!foxTheme) {
            val themeOrigin = remember { ThemeOrigin() }
            Toggle("深色模式", if (darkMode) "松林深色" else "米绿浅色", darkMode,
                change = { changeTheme(it, themeOrigin.take()) }, hitArea = themeOrigin.modifier(), softMotion = true)
            if (darkModePreference != null) {
                TextButton(onClick = { changeTheme(null, null) }) { Text("跟随系统") }
            } else {
                Muted("目前跟随系统外观。")
            }
        }
        Toggle("狐火主题", "琥珀暖夜 · 切页时狐狸会跟着你", foxTheme,
            change = changeFoxTheme, hitArea = Modifier, softMotion = true)
        HorizontalDivider()
        Section("每日概览")
        DisplayOption.entries.forEach { option ->
            if (option == DisplayOption.DATES) {
                HorizontalDivider()
                Section("流水整理")
            }
            Toggle(option.title, option.hint, option in model.options) { model.change(option, it) }
            if (option == DisplayOption.RULES && option in model.options) {
                val payees by model.payees.collectAsState(emptyList())
                payees.forEach { rule ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(rule.party + " → " + rule.category, Modifier.weight(1f))
                        TextButton(onClick = { model.forget(rule) }, enabled = !model.busy) { Text("移除") }
                    }
                }
            }
        }
        HorizontalDivider()
        Section("通知记账")
        Muted("允许读取银行通知后，点下方要记账的 App，开启「处理交易通知」。")
        ActionRow(if (access) "读取银行通知 · 已开启" else "允许读取银行通知", click = requestNotifications)
        if (access) {
            Muted(if (monitor.connected) "通知监听 · 已连接" else "通知监听 · 未连接")
            TextButton(
                onClick = { BankNotificationService.scanOrReconnect(context) },
                enabled = !monitor.scanRunning
            ) {
                Text(when {
                    monitor.scanRunning -> "正在读取…"
                    monitor.connected -> "重读通知栏"
                    else -> "重新连接通知监听"
                })
            }
            monitor.scanMessage?.let { Muted(it) }
        }
        HorizontalDivider()
        ActionRow(if (alertsEnabled) "记账提醒 · 已开启" else "开启记账提醒", click = requestAlerts)
        HorizontalDivider()
        BankSource.entries.forEach { source ->
            val rule = ruleMap[source.name]
            Row(Modifier.fillMaxWidth().clickable { sourceEditor = source }.padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(source.label, style = MaterialTheme.typography.titleSmall)
                    wallets.firstOrNull { it.id == rule?.walletId }?.let { Muted(it.name) }
                    val latest = monitor.sources[source]
                    if (access && rule?.enabled == true) {
                        if (latest != null) {
                            val time = notificationTime.format(Instant.ofEpochMilli(latest.posted))
                            Muted("$time · ${latest.status.label}")
                        } else {
                            Muted("本次运行尚未读到通知")
                        }
                    }
                }
                Muted(if (rule?.enabled != true) "未启用" else if (source != BankSource.PBB_SMS && rule.automatic) "直接入账" else "手动确认")
            }
            HorizontalDivider()
        }
        Section("隐私与备份")
        Toggle("生物识别应用锁", "也可使用系统屏幕锁解锁。", lockEnabled, changeLock)
        Choice("备份格式", format.name, BackupFormat.entries.map { it.name to it.label }) { format = BackupFormat.valueOf(it) }
        if (format != BackupFormat.ENCRYPTED) Muted("JSON 和 CSV 是明文文件。请选择你信任的保存位置。")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
            Button(onClick = { pick(false) }, enabled = !model.busy) { Text("导出备份") }
            OutlinedButton(onClick = { restore = true }, enabled = !model.busy) { Text("恢复备份") }
        }
        if (model.backups.hasPrevious()) {
            TextButton(onClick = { restorePrevious = true }, enabled = !model.busy) { Text("恢复导入前的账本") }
        }
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 14.dp))
        Section("应用更新")
        Muted("当前版本 ${BuildConfig.VERSION_NAME}")
        if (model.checkingUpdate) Muted("正在检查更新…")
        else ActionRow("检查更新") { model.checkUpdate(manual = true) }
        ActionRow("在 GitHub 查看新版") {
            runCatching { uriHandler.openUri("https://github.com/yipj1202-oss/vulora/releases/latest") }
                .onFailure { model.message("无法打开 GitHub，请检查手机是否有可用浏览器。") }
        }
    }

    if (restore) Confirm("恢复备份？", "恢复将替换现有账户和流水，并保留一个加密的本机回退副本。",
        "选择文件", model.busy, { restore = false }) { restore = false; pick(true) }
    if (restorePrevious) Confirm("恢复导入前的账本？", "当前账本会成为新的回退副本。",
        "恢复", model.busy, { restorePrevious = false }) {
        model.run("已恢复导入前的账本", { restorePrevious = false }) { model.backups.restorePrevious() }
    }
    pendingChoice?.let { importing ->
        var draftPassword by remember { mutableStateOf("") }
        VuloraDialog(
            onDismissRequest = { pendingChoice = null },
            title = if (importing) "输入备份密码" else "设置备份密码",
            text = {
                OutlinedTextField(draftPassword, { if (it.length <= 128) draftPassword = it }, label = { Text("密码 · 至少 8 个字符") },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                Button(onClick = {
                    val secret = draftPassword.toCharArray()
                    draftPassword = ""
                    pendingChoice = null
                    backup(importing, BackupFormat.ENCRYPTED, secret)
                }, enabled = draftPassword.length >= 8) { Text("继续") }
            },
            dismissButton = { TextButton(onClick = { pendingChoice = null }) { Text("取消") } }
        )
    }
    sourceEditor?.let { source ->
        RuleEditor(source, ruleMap[source.name], wallets, model.busy, { sourceEditor = null }) {
            model.save(it) { sourceEditor = null }
        }
    }
}

@Composable
private fun Toggle(title: String, body: String, checked: Boolean, change: (Boolean) -> Unit) {
    Toggle(title, body, checked, change, Modifier)
}

@Composable
private fun Toggle(
    title: String, body: String, checked: Boolean, change: (Boolean) -> Unit, hitArea: Modifier,
    softMotion: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().ledgerTile().heightIn(min = 64.dp).then(hitArea)
        .toggleable(checked, interactionSource = interaction, indication = ripple(),
            role = Role.Switch, onValueChange = change)
        .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleSmall); Muted(body) }
        if (softMotion) ThemeSwitchThumb(checked, interaction) else Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun RuleEditor(source: BankSource, rule: SourceRule?, wallets: List<Wallet>, busy: Boolean, close: () -> Unit, save: (SourceRule) -> Unit) {
    var enabled by rememberSaveable { mutableStateOf(rule?.enabled ?: false) }
    var wallet by rememberSaveable { mutableStateOf(rule?.walletId.orEmpty()) }
    var automatic by rememberSaveable { mutableStateOf(rule?.automatic ?: false) }
    var automaticTransfers by rememberSaveable { mutableStateOf(rule?.automaticTransfers ?: false) }
    var required by rememberSaveable { mutableStateOf(rule?.requiredText.orEmpty()) }
    var expense by rememberSaveable { mutableStateOf(rule?.expenseText.orEmpty()) }
    var income by rememberSaveable { mutableStateOf(rule?.incomeText.orEmpty()) }
    val reviewOnly = source == BankSource.PBB_SMS || source == BankSource.MYPB
    Editor(source.label, true, busy, close, {
        val direct = !reviewOnly && enabled && wallet.isNotEmpty() && automatic
        save(SourceRule(source.name, enabled, wallet.ifBlank { null }, direct,
            required.trim(), expense.trim(), income.trim(), direct && automaticTransfers))
    }) {
        Toggle("处理交易通知", if (source == BankSource.PBB_SMS) "只识别默认短信应用中的 Public Bank 刷卡提醒。"
            else "只处理这个 App 的候选交易。", enabled, { enabled = it })
        Choice("对应账户", wallet, listOf("" to "按名称预选") + wallets.map { it.id to it.name }) {
            wallet = it
            if (wallet.isBlank()) { automatic = false; automaticTransfers = false }
        }
        if (enabled && source == BankSource.MYPB) {
            Muted("只识别 MyPB 的交易通知，先进入待确认。忽略验证码、登录提醒与审批请求。")
        } else if (enabled && source == BankSource.PBB_SMS) {
            Muted("刷卡短信只进入待确认，不会直接入账。")
        } else if (enabled && wallet.isNotBlank()) {
            Toggle("直接入账", "符合规则的收支会直接写入所选账户。", automatic) {
                automatic = it
                if (!it) automaticTransfers = false
            }
            if (automatic) {
                Toggle("汇款也直接入账", "明确的汇款按支出或收入入账。常在自己的账户间转账时，建议关闭此项。",
                    automaticTransfers, { automaticTransfers = it })
            }
        } else if (enabled) {
            Muted("选择对应账户后可开启直接入账。")
        }
        if (enabled && !reviewOnly) {
            Muted("关键词按原文匹配，留空可使用内置规则。")
            Keyword("通知必须包含", required) { required = it }
            Keyword("额外的支出关键词", expense) { expense = it }
            Keyword("额外的收入关键词", income) { income = it }
        }
    }
}

@Composable
private fun Keyword(label: String, value: String, set: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 80) set(it) }, label = { Text(label) },
        singleLine = true, modifier = Modifier.fillMaxWidth())
}
