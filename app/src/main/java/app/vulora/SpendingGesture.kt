package app.vulora

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.abs

/** Positive result goes to the previous date; leftward goes to the next date. */
internal fun spendingSwipeStep(
    displacement: Float, width: Float, velocity: Float, flingThreshold: Float, hasPrevious: Boolean, hasNext: Boolean
): Int {
    if (width <= 0f || displacement == 0f) return 0
    val sameDirection = (velocity > 0f) == (displacement > 0f)
    val travelled = abs(displacement)
    if (travelled < width * 0.25f &&
        !(travelled >= width * 0.07f && sameDirection && abs(velocity) >= flingThreshold)
    ) return 0
    return when {
        displacement > 0f && hasPrevious -> 1
        displacement < 0f && hasNext -> -1
        else -> 0
    }
}

@Composable
internal fun SpendingDayStrip(snapshot: LedgerSnapshot, day: LocalDate, today: LocalDate, onStep: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    val currentStep by rememberUpdatedState(onStep)
    val minDay = LocalDate.of(1900, 1, 1)
    val hasNext = day < today
    val hasPrevious = day > minDay
    val flingThreshold = with(LocalDensity.current) { 720.dp.toPx() }
    var offsetPx by remember { mutableFloatStateOf(0f) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var settling by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth.toFloat()

        fun settle(targetStep: Int, releaseVelocity: Float = 0f) {
            settleJob?.cancel()
            settling = true
            settleJob = scope.launch {
                val destination = targetStep * width
                val velocity = releaseVelocity.coerceIn(-width * 4f, width * 4f)
                animate(offsetPx, destination, initialVelocity = velocity,
                    animationSpec = spring(dampingRatio = 0.87f, stiffness = Spring.StiffnessMediumLow)) { position, _ ->
                    offsetPx = position.coerceIn(-width, width)
                }
                if (targetStep != 0) currentStep(targetStep)
                offsetPx = 0f
                settling = false
            }
        }

        val track = rememberDraggableState { delta ->
            val resistance = (offsetPx >= 0f && delta > 0f && !hasPrevious) ||
                (offsetPx <= 0f && delta < 0f && !hasNext)
            offsetPx = (offsetPx + delta * if (resistance) 0.22f else 1f)
                .coerceIn(if (hasNext) -width else -width * 0.17f, if (hasPrevious) width else width * 0.17f)
        }

        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().clipToBounds()
                .draggable(track, Orientation.Horizontal, enabled = width > 0f,
                    startDragImmediately = settling,
                    onDragStarted = {
                        settleJob?.cancel()
                        settling = false
                    },
                    onDragStopped = { velocity ->
                        val step = spendingSwipeStep(offsetPx, width, velocity, flingThreshold, hasPrevious, hasNext)
                        settle(step, velocity)
                    })) {
                DayContent(snapshot, day, today, Modifier.graphicsLayer { translationX = offsetPx })
                if (hasPrevious) {
                    DayContent(snapshot, day.minusDays(1), today,
                        Modifier.graphicsLayer { translationX = offsetPx - width }.clearAndSetSemantics { })
                }
                if (hasNext) {
                    DayContent(snapshot, day.plusDays(1), today,
                        Modifier.graphicsLayer { translationX = offsetPx + width }.clearAndSetSemantics { })
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { settle(1) }, enabled = hasPrevious && !settling) { Text("前一天") }
                Text("可左右滑动", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { settle(-1) }, enabled = hasNext && !settling) { Text("后一天") }
            }
        }
    }
}

@Composable
private fun DayContent(snapshot: LedgerSnapshot, date: LocalDate, today: LocalDate, modifier: Modifier) {
    val options = LocalDisplay.current
    val totals = remember(snapshot, date) { snapshot.dayTotals(date) }
    val metrics = remember(totals, options) {
        dailyOrder(options).map { option ->
            option to when (option) {
                DisplayOption.GROSS -> totals.net
                DisplayOption.SPENT -> totals.spent
                DisplayOption.RECEIVED -> totals.received
                else -> error("Unexpected daily display option")
            }
        }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        metrics.forEachIndexed { index, (option, value) ->
            if (index == 0) {
                Text(option.formatAmount(value.amount), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(option.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(option.formatAmount(value.amount), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        if (DisplayOption.GROSS in options) Muted("净收支 = 进账 − 消费")
        if (metrics.isNotEmpty()) Muted("仅计已入账收支，不含内部转账、校准和预估")

        Text(if (date == today) "今天" else date.toString(), Modifier.fillMaxWidth().padding(top = 8.dp),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
    }
}
