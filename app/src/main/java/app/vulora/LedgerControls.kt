package app.vulora

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.abs

internal val LocalDisplay = staticCompositionLocalOf { DisplayOption.entries.filter { it.initial }.toSet() }

@Composable
internal fun LedgerGlyph(kind: Kind) {
    val colors = MaterialTheme.colorScheme
    val ink = colors.onSecondaryContainer
    Box(Modifier.size(40.dp).background(colors.secondaryContainer, RoundedCornerShape(14.dp))
        .semantics { contentDescription = kind.label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(24.dp)) {
            val u = size.width / 24f
            fun line(x: Int, y: Int, xx: Int, yy: Int) =
                drawLine(ink, Offset(x*u, y*u), Offset(xx*u, yy*u), 1.9f*u, StrokeCap.Round)
            when (kind) {
                Kind.EXPENSE -> { line(5,19,19,5); line(8,5,19,5); line(19,5,19,16) }
                Kind.INCOME -> { line(19,5,5,19); line(5,8,5,19); line(5,19,16,19) }
                Kind.TRANSFER -> { line(4,8,20,8); line(16,4,20,8); line(20,16,4,16); line(4,16,8,20) }
                Kind.INTEREST -> {
                    line(6,18,18,6)
                    drawCircle(ink, 2.4f*u, Offset(7*u,7*u), style = Stroke(1.7f*u))
                    drawCircle(ink, 2.4f*u, Offset(17*u,17*u), style = Stroke(1.7f*u))
                }
                Kind.REFUND -> {
                    line(4,8,9,3); line(4,8,9,13); line(4,8,15,8); line(10,18,15,18)
                    drawArc(ink, -90f, 180f, false, Offset(10*u,8*u), Size(10*u,10*u),
                        style = Stroke(1.9f*u, cap = StrokeCap.Round))
                }
                Kind.ADJUST -> {
                    line(4,8,20,8); line(4,16,20,16)
                    for (o in listOf(Offset(8*u,8*u), Offset(16*u,16*u))) {
                        drawCircle(colors.secondaryContainer, 2.5f*u, o)
                        drawCircle(ink, 2.5f*u, o, style = Stroke(1.8f*u))
                    }
                }
            }
        }
    }
}

@Composable
internal fun DayHeading(day: Long, spaced: Boolean) {
    val date = LocalDate.ofEpochDay(day)
    val prefix = if (date == today()) "今天 · " else if (date == today().minusDays(1)) "昨天 · " else ""
    val title = "$prefix${date.monthValue}月${date.dayOfMonth}日  周" + "一二三四五六日"[date.dayOfWeek.value-1]
    Text(if (date.year != today().year) "${date.year}年$title" else title,
        Modifier.padding(top = if (spaced) 24.dp else 10.dp, bottom = 5.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun SelectionBar(selected: List<Entry>, busy: Boolean, cancel: () -> Unit, bill: () -> Unit, apply: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        Row(Modifier.padding(start = 14.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("已选 ${selected.size} 笔 · 金额合计", style = MaterialTheme.typography.labelMedium)
                Text(money(selected.sumOf { abs(it.amount) }), style = MaterialTheme.typography.titleMedium)
            }
            TextButton(onClick = cancel, enabled = !busy) { Text("取消") }
            TextButton(onClick = bill, enabled = !busy && selected.isNotEmpty()) { Text("账单") }
            FilledTonalButton(onClick = apply, enabled = !busy && selected.isNotEmpty()) { Text("整理") }
        }
    }
}

@Composable
internal fun BatchDialog(selected: List<Entry>, busy: Boolean, close: () -> Unit, save: (BatchChange) -> Unit) {
    var category by remember { mutableStateOf("") }
    var tag by remember { mutableStateOf("") }
    var clear by remember { mutableStateOf(false) }
    val canClassify = selected.isNotEmpty() && selected.all { it.kind == Kind.EXPENSE.name }
    val edit = selected.batchChange(category.takeIf { canClassify && it.isNotEmpty() },
        if (clear) "" else tag.trim().ifEmpty { null })
    val changed = edit.before.zip(edit.after).count { it.first != it.second }
    val replacing = selected.count { it.tag.isNotBlank() && (clear || tag.isNotBlank() && tag.trim() != it.tag) }
    VuloraDialog(onDismissRequest = { if (!busy) close() }, title = "整理 ${selected.size} 笔流水",
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(money(edit.total), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (canClassify) {
                    val choices = categories.filterNot { it in listOf("转账", "薪资", "退款", "利息") }
                    Choice("统一分类", category, listOf("" to "保留原分类") + choices.map { it to it }) { category = it }
                } else Muted("只有全选支出时才可统一分类。混合流水仍可一起加标签。")
                OutlinedTextField(tag, { if (it.length <= 40) tag = it }, enabled = !clear, singleLine = true,
                    label = { Text("活动标签") }, placeholder = { Text("例如：Pavilion 出游") }, modifier = Modifier.fillMaxWidth())
                if (selected.any { it.tag.isNotEmpty() }) {
                    FilterChip(selected = clear, onClick = { clear = !clear }, label = { Text("清除原标签") })
                }
                if (replacing > 0) Muted("会${if (clear) "清除" else "替换"} $replacing 笔的原标签。")
                Muted("留空即保留原值。只整理这次勾选的流水，不会更改金额或备注。")
            }
        },
        confirmButton = { MotionButton(onClick = { save(edit) }, enabled = !busy && changed > 0) { Text("应用到 $changed 笔") } },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("取消") } })
}
