package app.vulora

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate

private enum class BillRoute { LIST, DETAIL, CHOOSE }
private enum class BillDraft { DAY, MANUAL }

// Invoked from the existing 流水 screen; no new navigation destination or change
// to the fox's tab indices. The origin list stays composed underneath the dialog.
@Composable
internal fun BillLaunch(model: LedgerViewModel, snapshot: LedgerSnapshot, edit: (Entry) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.padding(end = 16.dp)) {
        Text("活动账单")
        Icon(Icons.Default.KeyboardArrowRight, null, Modifier.size(18.dp))
    }
    if (open) BillScreen(model, snapshot, emptyList(), {}, { open = false }, edit)
}

@Composable
internal fun BillScreen(model: LedgerViewModel, snapshot: LedgerSnapshot, selection: List<Entry>,
    clearSelection: () -> Unit, close: () -> Unit, edit: (Entry) -> Unit) {
    var chosen by remember { mutableStateOf(selection) }
    val dao = model.billsDao
    val bills by remember(dao) { dao.bills() }.collectAsState(emptyList())
    val marks by remember(dao) { dao.marks() }.collectAsState(emptyList())
    val groups = remember(bills, marks, snapshot.entries) { BillBook(bills, marks).resolve(snapshot.entries) }
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf<BillDraft?>(null) }
    var deleting by remember { mutableStateOf<Bill?>(null) }
    val group = groups.firstOrNull { it.bill.id == focus }
    val route = when {
        chosen.isNotEmpty() -> BillRoute.CHOOSE
        group != null -> BillRoute.DETAIL
        else -> BillRoute.LIST
    }
    fun dismiss() { close() }
    fun back() { if (route == BillRoute.DETAIL) focus = null else dismiss() }
    fun saved(id: String) {
        if (chosen.isNotEmpty()) clearSelection()
        chosen = emptyList()
        draft = null
        focus = id
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (!model.busy) back() },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize().ledgerSky(), color = androidx.compose.ui.graphics.Color.Transparent) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()
                .padding(horizontal = 18.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { back() }, enabled = !model.busy) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                    Text(when (route) {
                        BillRoute.LIST -> "活动账单"
                        BillRoute.DETAIL -> "账单明细"
                        BillRoute.CHOOSE -> "加入账单"
                    }, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (group != null) {
                        TextButton(onClick = { deleting = group.bill }, enabled = !model.busy) { Text("解散") }
                    }
                }
                if (group != null) {
                    BillDetail(group, snapshot.wallets, model.busy, { row ->
                        // Close this dialog before opening the existing transaction editor.
                        dismiss()
                        edit(row)
                    }) { row, restoring ->
                        model.run(if (restoring) "已加回账单" else "已从账单移出，流水仍保留") {
                            if (restoring) dao.add(group.bill.id, listOf(row.id)) else dao.remove(group.bill.id, row.id)
                        }
                    }
                } else {
                    val ids = chosen.map(Entry::id)
                    val day by produceState(today()) {
                        while (true) { value = today(); kotlinx.coroutines.delay(30_000L) }
                    }
                    val auto = groups.firstOrNull { it.bill.autoDay == day.toEpochDay() }
                    val choosing = route == BillRoute.CHOOSE
                    LazyColumn(contentPadding = PaddingValues(bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            if (choosing) {
                                val spending = chosen.filter { it.kind == Kind.EXPENSE.name }.sumOf(Entry::amount)
                                Text("已选 " + chosen.size + " 笔 · 支出 " + money(spending),
                                    style = MaterialTheme.typography.titleMedium)
                                Button(onClick = { draft = BillDraft.MANUAL }, enabled = !model.busy,
                                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("新建账单") }
                                if (groups.isNotEmpty()) Muted("或加入已有账单，重复勾选不会重复计算。")
                            } else {
                                if (auto == null) {
                                    Button(onClick = { draft = BillDraft.DAY }, enabled = !model.busy,
                                        modifier = Modifier.fillMaxWidth()) { Text("今天出去玩 · 自动收录整天") }
                                } else {
                                    FilledTonalButton(onClick = { focus = auto.bill.id }, modifier = Modifier.fillMaxWidth()) {
                                        Text("今天正在收录 · " + auto.bill.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                OutlinedButton(onClick = { dismiss() }, modifier = Modifier.fillMaxWidth()) {
                                    Text("回到流水挑选")
                                }
                                Muted("在流水里多选后点「账单」，可合并多天的消费。若没有多选按钮，请先在设置启用批量整理。")
                            }
                        }
                        items(groups, key = { it.bill.id }) { item ->
                            val adding = if (choosing) ids.toSet() - item.rows.map(Entry::id).toSet() else emptySet()
                            val title = if (choosing) {
                                if (adding.isEmpty()) "已全部收录" else "加入 " + adding.size + " 笔"
                            } else "查看"
                            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth().clickable(
                                    enabled = !model.busy && (!choosing || adding.isNotEmpty()), onClickLabel = title
                                ) {
                                    if (!choosing) focus = item.bill.id
                                    else model.run("已加入账单", { saved(item.bill.id) }) { dao.add(item.bill.id, ids) }
                                }) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(item.bill.title, style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Muted(item.caption() + " · " + item.rows.size + " 笔")
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text("支出 " + money(item.spent), Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                                        if (choosing) Text(title, style = MaterialTheme.typography.labelLarge)
                                        else Icon(Icons.Default.KeyboardArrowRight, "查看明细")
                                    }
                                }
                            }
                        }
                        if (!choosing && groups.isEmpty()) item {
                            EmptyBlock("还没有活动账单", "创建后，这里会列出每次出游的总花费和明细。")
                        }
                    }
                }
            }
        }
    }
    draft?.let { mode ->
        val automatic = mode == BillDraft.DAY
        val day = remember { today().toEpochDay() }
        val preview = if (automatic) snapshot.entries.filter { it.day == day } else chosen
        var name by rememberSaveable { mutableStateOf(if (automatic) "出去玩" else "") }
        VuloraDialog(onDismissRequest = { if (!model.busy) draft = null },
            title = if (automatic) "今天的账单" else "新建账单",
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { if (it.length <= 40) name = it }, label = { Text("账单名称") },
                        placeholder = { Text("例如：Pavilion 出游") }, singleLine = true)
                    Text("共 " + preview.size + " 笔 · 支出 " + money(preview.filter { it.kind == Kind.EXPENSE.name }.sumOf(Entry::amount)))
                    if (automatic) Muted(LocalDate.ofEpochDay(day).toString() +
                        "（马来西亚时间）。今天已记、稍后新增和日后补记的流水都会收录，明天不会。可单独移出无关流水。")
                    Muted("只汇总支出，不改变原流水、分类、标签或余额。")
                }
            }, confirmButton = {
                MotionButton(onClick = {
                    val bill = Bill(id(), name.trim(), day.takeIf { automatic }, System.currentTimeMillis())
                    val ids = chosen.map(Entry::id)
                    model.run("已创建账单", { saved(bill.id) }) { dao.create(bill, ids) }
                }, enabled = !model.busy && name.isNotBlank()) { Text("创建") }
            }, dismissButton = { TextButton(onClick = { draft = null }, enabled = !model.busy) { Text("取消") } })
    }
    deleting?.let { target ->
        Confirm("解散这份账单？", "不再汇总「" + target.title + "」。原流水、分类和余额全部保留。",
            "解散", model.busy, { deleting = null }) {
            model.run("账单已解散，原流水已保留", { focus = null; deleting = null }) { dao.deleteBill(target.id) }
        }
    }
}

@Composable
private fun BillDetail(group: BillContent, wallets: List<Wallet>, busy: Boolean, edit: (Entry) -> Unit,
    change: (Entry, Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val grouped = remember(group.rows) { group.rows.groupBy(Entry::day) }
    LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(group.bill.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(group.caption() + " · " + group.rows.size + " 笔流水")
                    Text("总支出", style = MaterialTheme.typography.labelLarge)
                    Text(money(group.spent), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(10.dp))
            Muted("只统计支出。点击流水可查看原记录，移出账单不会删除流水。")
            if (group.rows.isEmpty()) Muted("还没有收录流水。")
        }
        grouped.forEach { (day, entries) ->
            item(key = "day:" + day) { DayHeading(day, true) }
            items(entries, key = { it.id }) { entry ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { EntryRow(entry, wallets, edit) }
                    IconButton(onClick = { change(entry, false) }, enabled = !busy) {
                        Icon(Icons.Default.Close, "移出账单：" + entry.note.ifBlank { entry.category })
                    }
                }
            }
        }
        if (group.excluded.isNotEmpty()) {
            item { Section("已移出 · 不计入总额") }
            items(group.excluded, key = { "removed:" + it.id }) { row ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.note.ifBlank { row.category } + " · " + money(row.amount), Modifier.weight(1f))
                    TextButton(onClick = { change(row, true) }, enabled = !busy) { Text("加回") }
                }
            }
        }
    }
}
