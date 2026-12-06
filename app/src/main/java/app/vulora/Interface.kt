package app.vulora

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

private val paper = Color(0xFFFAF6EE)
private val ink = Color(0xFF2A211C)
private val coffee = Color(0xFF38271F)
private val peach = Color(0xFFFFBD82)
private val cream = Color(0xFFFFEBDB)
private val almond = Color(0xFFEDE0D4)
private val brown = Color(0xFF8B411E)
private val light = lightColorScheme(
    primary = brown, onPrimary = Color.White, primaryContainer = cream, onPrimaryContainer = coffee,
    secondaryContainer = almond, onSecondaryContainer = ink,
    surface = paper, background = paper, onBackground = ink, onSurface = ink,
    surfaceVariant = almond, surfaceContainerHigh = Color(0xFFF1E6DB),
    onSurfaceVariant = Color(0xFF65554A), outline = Color(0xFF857166)
)
private val dark = darkColorScheme(
    primary = peach, onPrimary = Color(0xFF4A2411), primaryContainer = Color(0xFF643617),
    onPrimaryContainer = cream, background = Color(0xFF201A17), surface = Color(0xFF201A17),
    onSurface = cream, onBackground = cream, surfaceVariant = Color(0xFF493A32), surfaceContainerHigh = Color(0xFF352923),
    onSurfaceVariant = Color(0xFFDBC5B4), secondaryContainer = Color(0xFF4C392D),
    onSecondaryContainer = cream, outline = Color(0xFFAA9181)
)

@Composable
fun VuloraTheme(darkMode: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalVuloraDark provides darkMode) {
        MaterialTheme(colorScheme = if (darkMode) dark else light, content = content)
    }
}

private enum class Page(val title: String, val icon: ImageVector) {
    HOME("概览", Icons.Filled.Home), ENTRIES("流水", Icons.AutoMirrored.Filled.List),
    INBOX("待确认", Icons.Filled.Notifications), SETTINGS("设置", Icons.Filled.Settings)
}

private data class EntryDraft(val existing: Entry? = null, val pending: InboxItem? = null, val paired: InboxItem? = null)

@Composable
fun VuloraApp(
    model: LedgerViewModel,
    notificationAccess: Boolean,
    requestNotifications: () -> Unit,
    alertsEnabled: Boolean,
    requestAlerts: () -> Unit,
    lockEnabled: Boolean,
    darkMode: Boolean,
    darkModePreference: Boolean?,
    changeTheme: ThemeChange,
    backup: (Boolean, BackupFormat, CharArray) -> Unit,
    changeLock: (Boolean) -> Unit
) {
    val wallets by model.wallets.collectAsState(emptyList())
    val entries by model.entries.collectAsState(emptyList())
    val inbox by model.inbox.collectAsState(emptyList())
    val reversibleEntries by model.reversibleEntries.collectAsState(emptyList())
    val rules by model.rules.collectAsState(emptyList())
    val snapshot = remember(wallets, entries) { LedgerSnapshot(wallets, entries) }
    val localDay by produceState(today()) {
        while (true) {
            value = today()
            delay(30_000)
        }
    }
    val reviewItems = remember(inbox, wallets, rules) {
        val rulesBySource = rules.associateBy(SourceRule::source)
        inbox.map { item ->
            item.copy(walletHint = suggestedNotificationWallet(item, wallets, rulesBySource[item.source]))
        }
    }
    val reviews = remember(reviewItems, entries) { notificationReviews(reviewItems, entries) }
    var reviewDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var reviewGroup by rememberSaveable { mutableStateOf<ReviewGroup?>(null) }
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var walletFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf<EntryDraft?>(null) }
    var walletMenu by remember { mutableStateOf<Wallet?>(null) }
    var walletEdit by remember { mutableStateOf<Wallet?>(null) }
    var accountEditor by remember { mutableStateOf(false) }
    var calibration by remember { mutableStateOf<Wallet?>(null) }
    var interestWallet by remember { mutableStateOf<Wallet?>(null) }
    var interestEditor by remember { mutableStateOf<Wallet?>(null) }
    var deleteEntry by remember { mutableStateOf<Entry?>(null) }
    var undoEntry by remember { mutableStateOf<Entry?>(null) }
    var deleteWallet by remember { mutableStateOf<Wallet?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val pageState = rememberSaveableStateHolder()

    LaunchedEffect(model) { model.messages.collect { snackbar.showSnackbar(it) } }
    BackHandler(page != Page.HOME && draft == null && !accountEditor) { page = Page.HOME }

    fun openNewEntry() {
        if (wallets.isEmpty()) {
            walletEdit = null
            accountEditor = true
        } else draft = EntryDraft()
    }
    fun selectPage(next: Page) {
        if (next == Page.ENTRIES && page != Page.ENTRIES) walletFilter = null
        if (next == Page.INBOX) {
            reviewDay = null
            reviewGroup = null
        }
        page = next
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val expanded = maxWidth >= 720.dp
        Row(Modifier.fillMaxSize()) {
            if (expanded) NavigationRail {
                Page.entries.forEach { item ->
                    NavigationRailItem(selected = item == page, onClick = { selectPage(item) },
                        icon = { DestinationIcon(item, inbox.size) }, label = { Text(item.title) })
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.surface,
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    if (!expanded) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        Page.entries.forEach { item ->
                            NavigationBarItem(selected = item == page, onClick = { selectPage(item) },
                                icon = { DestinationIcon(item, inbox.size) }, label = { Text(item.title) })
                        }
                    }
                },
                floatingActionButton = {
                    if (page == Page.HOME || page == Page.ENTRIES) {
                        val press = remember { MutableInteractionSource() }
                        ExtendedFloatingActionButton(
                            modifier = Modifier.pressMotion(press),
                            interactionSource = press,
                            onClick = ::openNewEntry,
                            icon = { Icon(Icons.Default.Add, null) },
                            text = { Text("记一笔") },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                    AnimatedContent(
                        targetState = page,
                        contentAlignment = Alignment.TopCenter,
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                        transitionSpec = {
                            val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
                            (fadeIn(tween(190, delayMillis = 25)) + slideInHorizontally(tween(235)) { it / 26 * direction })
                                .togetherWith(fadeOut(tween(130)) + slideOutHorizontally(tween(170)) { -it / 34 * direction })
                        },
                        label = "Ledger tab"
                    ) { destination ->
                        pageState.SaveableStateProvider(destination.name) {
                            Column(Modifier.fillMaxSize()) {
                                Header(destination)
                                when (destination) {
                                    Page.HOME -> Overview(snapshot, localDay, reviews, notificationAccess, { day, group ->
                                        reviewDay = day.toEpochDay()
                                        reviewGroup = group
                                        page = Page.INBOX
                                    }, { page = Page.SETTINGS }, {
                                        walletEdit = null
                                        accountEditor = true
                                    }, { walletMenu = it }, {
                                        walletFilter = null
                                        page = Page.ENTRIES
                                    }, { draft = EntryDraft(existing = it) })
                                    Page.ENTRIES -> EntriesPage(snapshot, walletFilter, { walletFilter = it }, {
                                        draft = EntryDraft(existing = it)
                                    })
                                    Page.INBOX -> InboxPage(reviews, wallets, notificationAccess, reviewDay?.let(LocalDate::ofEpochDay),
                                        reviewGroup, { page = Page.SETTINGS }, { reviewDay = null; reviewGroup = null },
                                        { item, pair -> draft = EntryDraft(pending = item, paired = pair) },
                                        { draft = EntryDraft(existing = it) }, { item, duplicate -> model.ignore(item, duplicate) })
                                    Page.SETTINGS -> SettingsPage(
                                        model, wallets, rules, notificationAccess, requestNotifications, alertsEnabled, requestAlerts,
                                        lockEnabled, changeLock, darkMode, darkModePreference, changeTheme, backup
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (accountEditor) AccountEditor(walletEdit, model.busy, { accountEditor = false }) {
        model.save(it) { accountEditor = false }
    }
    draft?.let { current ->
        EntryEditor(current.existing, current.pending, current.paired, wallets, model.busy, { draft = null }, {
            draft = null
            deleteEntry = it
        }, undo = if (current.existing?.id in reversibleEntries) {
            { entry -> draft = null; undoEntry = entry }
        } else null) { entry ->
            model.save(entry, listOfNotNull(current.pending?.id, current.paired?.id)) { draft = null }
        }
    }
    undoEntry?.let { entry ->
        Confirm("撤销自动入账？", "这笔流水会移除，账户余额会恢复，通知会回到待确认。", "撤销入账",
            model.busy, { undoEntry = null }) {
            model.undoAutomatic(entry) { undoEntry = null; selectPage(Page.INBOX) }
        }
    }
    walletMenu?.let { wallet ->
        VuloraDialog(onDismissRequest = { walletMenu = null }, title = wallet.name,
            text = {
                Column {
                    ActionRow("查看此账户的流水") {
                        walletMenu = null
                        walletFilter = wallet.id
                        page = Page.ENTRIES
                    }
                    ActionRow("编辑账户") {
                        walletMenu = null
                        walletEdit = wallet
                        accountEditor = true
                    }
                    ActionRow("校准余额") { walletMenu = null; calibration = wallet }
                    ActionRow("每日利息") { walletMenu = null; interestWallet = wallet }
                    ActionRow("删除账户", destructive = true) { walletMenu = null; deleteWallet = wallet }
                }
            }, confirmButton = { TextButton(onClick = { walletMenu = null }) { Text("关闭") } })
    }
    calibration?.let { wallet ->
        CalibrationEditor(wallet, snapshot.balance(wallet), model.busy, { calibration = null }) {
            model.calibrate(wallet, it) { calibration = null }
        }
    }
    interestWallet?.let { wallet ->
        val days = remember(snapshot, wallet, localDay) { snapshot.interestDays(wallet, localDay) }
        val preview = remember(snapshot, wallet, localDay, days) {
            days.balancePreview(wallet, snapshot.balance(wallet), localDay)
        }
        InterestStatement(wallet, days, localDay, preview, { interestWallet = null }) {
            interestWallet = null
            interestEditor = wallet
        }
    }
    interestEditor?.let { wallet ->
        InterestEditor(wallet, model.busy, { interestEditor = null }) { updated ->
            model.save(updated) { interestEditor = null; interestWallet = updated }
        }
    }
    deleteEntry?.let { entry ->
        Confirm("删除这笔流水？", "账户余额会根据剩余流水重新计算。", "删除", model.busy, { deleteEntry = null }) {
            model.delete(entry) { deleteEntry = null }
        }
    }
    deleteWallet?.let { wallet ->
        Confirm("删除 ${wallet.name}？", "仍有流水记录的账户无法删除。", "删除", model.busy, { deleteWallet = null }) {
            model.delete(wallet) { deleteWallet = null }
        }
    }
    model.error?.let { error ->
        VuloraDialog(onDismissRequest = model::clearError, title = "操作未完成",
            text = { Text(error) }, confirmButton = { TextButton(onClick = model::clearError) { Text("知道了") } })
    }
}

@Composable
private fun DestinationIcon(page: Page, pending: Int) {
    BadgedBox(badge = {
        if (page == Page.INBOX && pending > 0) Badge { Text(if (pending > 99) "99+" else pending.toString()) }
    }) { Icon(page.icon, contentDescription = null) }
}

@Composable
private fun Header(page: Page) {
    Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (page == Page.HOME) {
            Image(painterResource(R.drawable.fox_logo), null, Modifier.size(38.dp))
            Column {
                Text("vulora", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("个人账本", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium)
            }
        } else {
            Text(page.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun Overview(
    snapshot: LedgerSnapshot, day: LocalDate, reviews: List<NotificationReview>, notificationAccess: Boolean,
    showReview: (LocalDate, ReviewGroup?) -> Unit, settings: () -> Unit, addWallet: () -> Unit,
    openWallet: (Wallet) -> Unit, more: () -> Unit, edit: (Entry) -> Unit
) {
    val month = YearMonth.from(day)
    val monthly = remember(snapshot, month) { snapshot.monthly(month) }
    val trend = remember(snapshot, month) { snapshot.trend(month) }
    LazyColumn(contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = 100.dp)) {
        item { BalancePanel(snapshot.total(), trend, monthly, month) }
        item { DailySpendingPanel(snapshot, day, reviews, notificationAccess, showReview, settings) }
        item { Section("我的账户", "添加账户", addWallet) }
        if (snapshot.wallets.isEmpty()) item {
            EmptyBlock("还没有账户", "添加一个银行账户或电子钱包，即可开始记录余额和流水。")
        }
        items(snapshot.wallets, key = { it.id }) { wallet ->
            val booked = remember(snapshot, wallet) { snapshot.balance(wallet) }
            val days = remember(snapshot, wallet, day) { snapshot.interestDays(wallet, day) }
            val preview = remember(wallet, days, booked, day) { days.balancePreview(wallet, booked, day) }
            val press = remember { MutableInteractionSource() }
            Row(Modifier.fillMaxWidth().pressMotion(press)
                .clickable(interactionSource = press, indication = ripple()) { openWallet(wallet) }
                .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val type = WalletType.valueOf(wallet.type)
                val token = when (type) {
                    WalletType.BANK -> "银"
                    WalletType.WALLET -> "包"
                    WalletType.CASH -> "现"
                    WalletType.INVESTMENT -> "投"
                }
                Monogram(token)
                Column(Modifier.weight(1f)) {
                    Text(wallet.name, style = MaterialTheme.typography.titleSmall)
                    Muted(type.label)
                    val interest = days.firstOrNull { it.day == day }
                    val credited = interest?.creditedSen
                    val estimate = interest?.estimateSen
                    if (credited != null) Muted("今日利息已入账 ${money(credited)}")
                    else if (estimate != null) Muted("今日利息估算 ${money(estimate)}")
                    if (preview != null) Muted("含预估利息 ${money(preview.balanceWithEstimateSen)}")
                }
                Text(money(booked), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        item { Section("最近流水", if (snapshot.entries.isEmpty()) null else "全部流水", more) }
        if (snapshot.entries.isEmpty()) item { EmptyBlock("还没有流水", "支出、收入和内部转账会显示在这里。") }
        items(snapshot.entries.take(5), key = { it.id }) { entry -> EntryRow(entry, snapshot.wallets, edit) }
    }
}

@Composable
private fun DailySpendingPanel(
    snapshot: LedgerSnapshot, today: LocalDate, reviews: List<NotificationReview>, notificationAccess: Boolean,
    openReview: (LocalDate, ReviewGroup?) -> Unit, settings: () -> Unit
) {
    var daysBack by rememberSaveable { mutableStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val day = today.minusDays(daysBack.toLong())
    val reviewCounts = remember(reviews, day) { reviews.onDay(day).groupingBy { it.group }.eachCount() }
    val reviewTotal = reviewCounts.values.sum()
    val arrow by animateFloatAsState(if (expanded) 180f else 0f, tween(270), label = "Daily review arrow")
    Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text("每日消费", style = MaterialTheme.typography.titleSmall)
            SpendingDayStrip(snapshot, day, today) { daysBack = (daysBack + it).coerceAtLeast(0) }
            HorizontalDivider()
            val headerPress = remember { MutableInteractionSource() }
            Row(Modifier.fillMaxWidth().heightIn(min = 49.dp).pressMotion(headerPress)
                .semantics { stateDescription = if (expanded) "已展开" else "已折叠" }
                .clickable(interactionSource = headerPress, indication = ripple()) { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("每日对账", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(when {
                    reviewTotal > 0 -> "$reviewTotal 条需核对"
                    day == today && !notificationAccess -> "通知权限未开启"
                    else -> "无待核对通知"
                }, color = if (reviewTotal > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium)
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null,
                    modifier = Modifier.size(20.dp).rotate(arrow))
            }
            AnimatedVisibility(expanded,
                enter = expandVertically(tween(270), expandFrom = Alignment.Top) + fadeIn(tween(200, delayMillis = 50)),
                exit = shrinkVertically(tween(270), shrinkTowards = Alignment.Top) + fadeOut(tween(140))) {
                Column(Modifier.fillMaxWidth()) {
                    ReviewGroup.entries.forEach { group ->
                        val count = reviewCounts[group] ?: 0
                        val press = remember(group) { MutableInteractionSource() }
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).pressMotion(press, count > 0)
                            .clickable(interactionSource = press, indication = ripple(), enabled = count > 0) {
                                openReview(day, group)
                            }, verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(group.label, style = MaterialTheme.typography.bodyMedium)
                            Text("$count 条", style = MaterialTheme.typography.bodyMedium,
                                color = if (count > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (day == today && !notificationAccess) {
                        TextButton(onClick = settings) { Text("设置通知权限") }
                    } else if (reviewCounts.isEmpty()) {
                        Muted("未收到的通知无法检查。")
                    }
                }
            }
        }
    }
}

@Composable
private fun BalancePanel(value: Long, trend: List<Long>, monthly: List<Entry>, month: YearMonth) {
    val darkMode = LocalVuloraDark.current
    val start by animateColorAsState(if (darkMode) Color(0xFF34261F) else Color(0xFF523323),
        tween(220), label = "Balance gradient start")
    val end by animateColorAsState(if (darkMode) Color(0xFF211916) else Color(0xFF2E2019),
        tween(220), label = "Balance gradient end")
    Surface(color = end, contentColor = Color.White, shape = RoundedCornerShape(23.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.background(Brush.linearGradient(listOf(start, end))).padding(21.dp)) {
            Text("账面总资产", style = MaterialTheme.typography.labelLarge, color = cream)
            Text(money(value), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(16.dp))
            if (trend.size > 1 && trend.any { it != trend.first() }) {
                TrendLine(trend)
                Spacer(Modifier.height(6.dp))
            }
            Text("${month.monthValue} 月收支", color = cream, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(9.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("收入", color = cream, style = MaterialTheme.typography.bodySmall)
                    Text(money(monthly.filter(Entry::isIncome).sumOf(Entry::amount)), style = MaterialTheme.typography.titleMedium)
                }
                Column(Modifier.weight(1f)) {
                    Text("支出", color = cream, style = MaterialTheme.typography.bodySmall)
                    Text(money(monthly.filter { it.kind == Kind.EXPENSE.name }.sumOf(Entry::amount)),
                        style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun TrendLine(values: List<Long>) {
    Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        val min = values.min()
        val range = (values.max() - min).coerceAtLeast(1).toFloat()
        drawLine(cream.copy(alpha = 0.22f), Offset(0f, size.height - 3.dp.toPx()), Offset(size.width, size.height - 3.dp.toPx()))
        val path = Path()
        values.forEachIndexed { index, value ->
            val x = index * size.width / (values.size - 1).coerceAtLeast(1)
            val y = 3.dp.toPx() + (size.height - 6.dp.toPx()) * (1f - (value - min) / range)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, peach, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun EntriesPage(snapshot: LedgerSnapshot, selected: String?, select: (String?) -> Unit, edit: (Entry) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var monthOffset by rememberSaveable { mutableStateOf(0) }
    var showReport by rememberSaveable { mutableStateOf(false) }
    var allMonths by rememberSaveable { mutableStateOf(false) }
    var rangeStart by rememberSaveable { mutableStateOf<Long?>(null) }
    var rangeEnd by rememberSaveable { mutableStateOf<Long?>(null) }
    var choosingRange by rememberSaveable { mutableStateOf(false) }
    val month = YearMonth.from(today()).plusMonths(monthOffset.toLong())
    val wallets = snapshot.wallets.associateBy(Wallet::id)
    val range = rangeStart?.let { start -> rangeEnd?.let { end -> start..end } }
    val rows = when {
        range != null -> snapshot.entries.filter { it.day in range }
        allMonths -> snapshot.entries
        else -> snapshot.monthly(month)
    }
    val filtered = rows.filter { entry ->
        val accountMatch = selected == null || entry.walletId == selected || entry.toId == selected
        val haystack = listOf(entry.category, entry.note, wallets[entry.walletId]?.name.orEmpty(),
            wallets[entry.toId]?.name.orEmpty(), Kind.valueOf(entry.kind).label, amountText(entry.amount))
        accountMatch && (category.isEmpty() || entry.category == category) &&
            haystack.any { it.contains(query.trim(), ignoreCase = true) }
    }
    LazyColumn(contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = 100.dp)) {
        item {
            OutlinedTextField(query, { query = it }, label = { Text("搜索收付款方、备注或金额") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Choice("账户", selected.orEmpty(), listOf("" to "所有账户") + snapshot.wallets.map { it.id to it.name }) {
                select(it.ifEmpty { null })
            }
            val choices = (categories + snapshot.entries.map(Entry::category)).filter(String::isNotBlank).distinct()
            Choice("分类", category, listOf("" to "所有分类") + choices.map { it to it }) { category = it }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                if (range != null) {
                    Text("${LocalDate.ofEpochDay(range.first)} 至 ${LocalDate.ofEpochDay(range.last)}",
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { rangeStart = null; rangeEnd = null }) { Text("清除") }
                } else {
                    Text(if (allMonths) "全部月份" else "${month.year} 年 ${month.monthValue} 月",
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { allMonths = false; monthOffset-- }, enabled = month.year > 1900) { Text("上月") }
                    TextButton(onClick = { monthOffset++ }, enabled = !allMonths && monthOffset < 0) { Text("下月") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                FilterChip(selected = range == null && allMonths, onClick = {
                    allMonths = range != null || !allMonths
                    rangeStart = null
                    rangeEnd = null
                }, label = { Text("全部月份") })
                FilterChip(selected = range != null, onClick = { choosingRange = true }, label = { Text("日期范围") })
                FilterChip(selected = showReport, onClick = { showReport = !showReport }, label = { Text("收支报告") })
            }
            if (showReport) Report(filtered)
            if (filtered.isEmpty()) EmptyBlock("没有符合条件的流水", "可以更改筛选条件，或添加一笔交易。")
        }
        items(filtered, key = { it.id }) { EntryRow(it, snapshot.wallets, edit) }
    }
    if (choosingRange) LedgerDateRange(
        start = range?.first ?: month.atDay(1).toEpochDay(),
        end = range?.last ?: minOf(month.atEndOfMonth(), today()).toEpochDay(),
        close = { choosingRange = false }
    ) { start, end ->
        rangeStart = start
        rangeEnd = end
        choosingRange = false
    }
}

@Composable
private fun Report(entries: List<Entry>) {
    val expenses = entries.filter { it.kind == Kind.EXPENSE.name }
    val spending = expenses.sumOf(Entry::amount)
    val income = entries.filter(Entry::isIncome).sumOf(Entry::amount)
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("收入 ${money(income)}     支出 ${money(spending)}", style = MaterialTheme.typography.titleSmall)
        val totals = expenses.groupBy { it.category.ifBlank { "其他" } }.mapValues { (_, group) -> group.sumOf(Entry::amount) }
        totals.entries.sortedByDescending { it.value }.forEach { (category, amount) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Muted(category); Muted(money(amount)) }
            LinearProgressIndicator(progress = { (amount.toDouble() / spending).toFloat() }, modifier = Modifier.fillMaxWidth())
        }
        HorizontalDivider(Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun EntryRow(entry: Entry, wallets: List<Wallet>, edit: (Entry) -> Unit) {
    val kind = Kind.valueOf(entry.kind)
    val name = wallets.firstOrNull { it.id == entry.walletId }?.name.orEmpty()
    val to = wallets.firstOrNull { it.id == entry.toId }?.name
    val date = LocalDate.ofEpochDay(entry.day)
    Row(Modifier.fillMaxWidth().clickable { edit(entry) }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Monogram(kind.label.take(1))
        Column(Modifier.weight(1f)) {
            Text(entry.note.ifBlank { entry.category.ifBlank { kind.label } }, style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Muted(listOfNotNull("${date.monthValue}/${date.dayOfMonth}", name.takeIf(String::isNotEmpty), to?.let { "至 $it" }).joinToString(" · "))
        }
        val amount = when {
            kind == Kind.TRANSFER -> money(entry.amount)
            kind == Kind.EXPENSE -> money(-entry.amount)
            entry.amount > 0 -> "+${money(entry.amount)}"
            else -> money(entry.amount)
        }
        Text(amount, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun InboxPage(
    reviews: List<NotificationReview>, wallets: List<Wallet>, hasAccess: Boolean,
    day: LocalDate?, group: ReviewGroup?, settings: () -> Unit, showAll: () -> Unit,
    confirm: (InboxItem, InboxItem?) -> Unit, edit: (Entry) -> Unit, ignore: (InboxItem, Boolean) -> Unit
) {
    val allItems = remember(reviews) { reviews.map(NotificationReview::item) }
    val filtered = remember(reviews, day, group) {
        (day?.let { reviews.onDay(it) } ?: reviews).filter { group == null || it.group == group }
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = 22.dp, vertical = 2.dp)) {
        if (day != null || group != null) item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(listOfNotNull(day?.toString(), group?.label).joinToString(" · "), Modifier.weight(1f))
                TextButton(onClick = showAll) { Text("查看全部") }
            }
        }
        if (!hasAccess) item {
            EmptyBlock("通知权限未开启", "你可以从设置授权，并选择要处理的金融 App。")
            TextButton(onClick = settings) { Text("前往设置") }
        }
        if (filtered.isEmpty()) item {
            EmptyBlock("暂无需核对的通知", "只显示 Vulora 实际收到并需要核对的通知。")
        }
        items(filtered, key = { it.item.id }) { review ->
            val item = review.item
            val source = BankSource.valueOf(item.source)
            val pair = suggestedTransfer(item, allItems)
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(source.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text(if (item.amount > 0) money(item.amount) else "金额待核对", fontWeight = FontWeight.SemiBold)
                }
                val wallet = wallets.firstOrNull { it.id == item.walletHint }?.name
                val kindLabel = when {
                    item.unmatched -> "未识别"
                    item.kind != Kind.TRANSFER.name -> Kind.valueOf(item.kind).label
                    item.direction < 0 -> "转出"
                    item.direction > 0 -> "转入"
                    else -> "转账"
                }
                val time = Instant.ofEpochMilli(item.received).atZone(malaysia).toLocalTime().withSecond(0).withNano(0)
                Muted(listOfNotNull(kindLabel, "${dateAt(item.received)} $time", wallet).joinToString(" · "))
                if (item.counterparty.isNotBlank()) Muted("交易对象：${item.counterparty}")
                if (item.unmatched) Muted("只保留金额、来源和时间。请核对原通知；非交易可忽略。")
                if (review.duplicates.isNotEmpty()) {
                    Muted("疑似重复 · 同日同账户已有 ${review.duplicates.size} 笔同金额流水。")
                    review.duplicates.take(3).forEachIndexed { index, entry ->
                        TextButton(onClick = { edit(entry) }) {
                            Text("查看原流水 ${index + 1}" + entry.note.takeIf(String::isNotBlank)?.let { " · ${it.take(24)}" }.orEmpty(),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (pair != null) {
                    val other = wallets.firstOrNull { it.id == pair.walletHint }?.name.orEmpty()
                    val path = if (item.direction < 0) "$wallet → $other" else "$other → $wallet"
                    Muted("可能是账户互转 · $path")
                    TextButton(onClick = { confirm(item, pair) }) { Text("核对并合并") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MotionButton(onClick = { confirm(item, null) }, enabled = wallets.isNotEmpty()) {
                        Text(when {
                            item.unmatched -> "手动补记"
                            review.duplicates.isNotEmpty() || pair != null -> "单独入账"
                            else -> "查看并入账"
                        })
                    }
                    TextButton(onClick = { ignore(item, review.duplicates.isNotEmpty()) }) {
                        Text(if (review.duplicates.isNotEmpty()) "已记过" else "忽略")
                    }
                }
                if (wallets.isEmpty()) Muted("请先在概览添加账户。")
            }
            HorizontalDivider()
        }
    }
}

@Composable
fun LockedPage(busy: Boolean, error: String, unlock: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.fox_logo), null, Modifier.size(80.dp))
            Text("vulora", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(top = 14.dp))
            Text("账本已锁定", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 20.dp))
            Button(onClick = unlock, enabled = !busy) { Text("解锁账本") }
            if (error.isNotBlank()) Muted(error)
        }
    }
}

@Composable
fun Muted(value: String) {
    Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Section(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 3.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
fun EmptyBlock(title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 4.dp))
        Muted(body)
    }
}

@Composable
private fun Monogram(value: String) {
    Box(Modifier.size(42.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center) {
        Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
fun ActionRow(text: String, destructive: Boolean = false, click: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable(onClick = click).padding(vertical = 12.dp),
        contentAlignment = Alignment.CenterStart) {
        Text(text, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
}
