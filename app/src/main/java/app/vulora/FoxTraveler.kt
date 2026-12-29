package app.vulora

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.roundToInt

private val fur = Color(0xFFF28B46)
private val shade = Color(0xFFC46032)
private val tip = Color(0xFFFFD6B5)
// Reuse the approved bitmap rather than approximating its eyes and cheeks again.
private val approvedAwakeHead by lazy { Path().apply {
    moveTo(136f, 8f)
    lineTo(147f, -2f)
    lineTo(312f, -2f)
    lineTo(312f, 113f)
    cubicTo(305f, 139f, 294f, 150f, 278f, 151f)
    cubicTo(261f, 146f, 249f, 152f, 243f, 170f)
    quadraticTo(223f, 175f, 198f, 173f)
    cubicTo(199f, 159f, 183f, 153f, 174f, 151f)
    cubicTo(147f, 140f, 136f, 122f, 135f, 104f)
    quadraticTo(133f, 86f, 142f, 66f)
    close()
} }

// No clock or completion spring: the artwork is a pure function of the list's travel.
internal fun foxCurlFraction(firstVisibleItem: Int, scrollOffsetPx: Int, distancePx: Float): Float =
    if (firstVisibleItem > 0) 1f else (scrollOffsetPx / distancePx.coerceAtLeast(1f)).coerceIn(0f, 1f)

// The running and resting poses share one measured slot. No overlay can reach the ledger.
internal fun foxRunOffset(progress: Float, available: Float): Float =
    -available.coerceAtLeast(0f) * (1f - progress.coerceIn(0f, 1f))

@Composable
internal fun LedgerFox(celebration: Int) {
    val art = ImageBitmap.imageResource(R.drawable.fox_approved_awake)
    val motion = ValueAnimator.areAnimatorsEnabled()
    val arrival = remember { Animatable(if (motion) 0f else 1f) }
    val wag = remember { Animatable(0f) }
    var last by remember { mutableIntStateOf(celebration) }
    LaunchedEffect(motion) {
        if (motion) arrival.animateTo(1f, tween(380, delayMillis = 160))
        else arrival.snapTo(1f)
    }
    LaunchedEffect(celebration) {
        if (last != celebration && motion) {
            last = celebration
            wag.snapTo(0f)
            wag.animateTo(1f, tween(620))
        }
    }
    Canvas(Modifier.fillMaxWidth().height(58.dp)) {
        val t = arrival.value
        if (t <= 0f) return@Canvas
        val x = size.width / 2f + foxRunOffset(t, minOf(88.dp.toPx(), size.width / 2f - 50.dp.toPx()))
        val center = Offset(x, size.height - 25.dp.toPx())
        if (t < .8f) {
            at(center, 1.18.dp.toPx(), 31f, 14f) {
                drawFox(art, sin(PI * 8 * t).toFloat(), (t * 5f).coerceAtMost(1f), false)
            }
        } else {
            at(center, .94.dp.toPx(), 46f, 27f) {
                drawNudge(art, (sin(PI * 4 * wag.value) * sin(PI * wag.value) * 22).toFloat())
            }
        }
    }
}

// Other destinations use their header only. Never interpolate through the financial content.
@Composable
internal fun FoxTraveler(
    tab: Int, balanceBounds: Rect?, overviewScroll: LazyListState, modifier: Modifier = Modifier,
) {
    if (tab == 1) return
    val motion = ValueAnimator.areAnimatorsEnabled()
    val arrival = remember(tab) { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(tab, motion) {
        if (motion) arrival.animateTo(1f, tween(190, delayMillis = 160))
        else arrival.snapTo(1f)
    }
    val awakeArt = ImageBitmap.imageResource(R.drawable.fox_approved_awake)
    val asleepArt = ImageBitmap.imageResource(R.drawable.fox_approved_sleep)
    var root by remember { mutableStateOf(Offset.Zero) }
    Canvas(modifier.onGloballyPositioned { root = it.positionInRoot() }) {
        val cardRight = (balanceBounds?.right ?: (root.x + size.width - 22.dp.toPx())) - root.x
        val cardTop = (balanceBounds?.top ?: (root.y + 135.dp.toPx())) - root.y
        val scroll = foxCurlFraction(overviewScroll.firstVisibleItemIndex,
            overviewScroll.firstVisibleItemScrollOffset, 112.dp.toPx())
        val fullCenter = Offset(cardRight - 84.dp.toPx(), (cardTop - 23.dp.toPx()).coerceAtLeast(34.dp.toPx()))
        val dockCenter = Offset(size.width - 55.dp.toPx(), 36.dp.toPx())
        val homeCenter = fullCenter + (dockCenter - fullCenter) * scroll
        val center = when (tab) {
            0 -> homeCenter
            2 -> Offset(size.width - 65.dp.toPx(), 37.dp.toPx())
            else -> Offset(size.width - 60.dp.toPx(), 35.dp.toPx())
        }
        if (arrival.value > 0f) scale(arrival.value, pivot = center) {
            when (tab) {
                0 -> drawApprovedHomeFox(awakeArt, asleepArt, center, scroll)
                2 -> at(center, .93.dp.toPx(), 46f, 23f) { drawSleep(asleepArt) }
                else -> at(center, .91.dp.toPx(), 42f, 27f) { drawWave(awakeArt) }
            }
        }
    }
}

private inline fun DrawScope.at(center: Offset, factor: Float, x: Float, y: Float, draw: DrawScope.() -> Unit) {
    translate(center.x - x * factor, center.y - y * factor) {
        scale(factor, factor, pivot = Offset.Zero, block = draw)
    }
}

private fun DrawScope.ellipse(c: Color, x: Float, y: Float, w: Float, h: Float) =
    drawOval(c, Offset(x, y), Size(w, h))

private fun DrawScope.drawApprovedHead(
    image: ImageBitmap, center: Offset, width: Float, opacity: Float = 1f,
) {
    // The clip follows the head silhouette in the original 310-unit reference,
    // excluding its body, tail and paws. The destination is still proportionate.
    val factor = width / 175f
    at(center, factor, 224f, 91f) {
        clipPath(approvedAwakeHead) {
            drawImage(
                image = image,
                dstSize = IntSize(310, (310f * image.height / image.width).roundToInt()),
                alpha = opacity,
                filterQuality = FilterQuality.Medium,
            )
        }
    }
}

private fun DrawScope.drawApprovedHomeFox(
    awake: ImageBitmap, asleep: ImageBitmap, center: Offset, scroll: Float,
) {
    // The two originals stay intact. At the hand-off, keep the nose anchored
    // and the on-screen height matched so only one fox is ever visible.
    val isAsleep = scroll >= .5f
    val image = if (isAsleep) asleep else awake
    val action = (1f - kotlin.math.abs(scroll - .5f) / .17f).coerceIn(0f, 1f)
    val h = ((if (isAsleep) 62f + 15f * (scroll - .5f)
        else 100.8f - 77.6f * scroll) - 7f * action).dp.toPx()
    val w = h * image.width.toFloat() / image.height
    val nose = Offset(center.x + ((43f * (1f - scroll)).dp.toPx()),
        center.y + ((-13f + 22f * scroll).dp.toPx()))
    val left = nose.x - w * if (isAsleep) .635f else .754f
    val top = nose.y - h * if (isAsleep) .635f else .584f
    rotate(-8f * action, pivot = nose) {
        drawImage(
            image = image,
            dstOffset = IntOffset(left.roundToInt(), top.coerceAtLeast(1.dp.toPx()).roundToInt()),
            dstSize = IntSize(w.roundToInt(), h.roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
    }
}

private fun DrawScope.drawNudge(awake: ImageBitmap, wag: Float) {
    translate(1f, 24f) { drawTail(-10f + wag) }
    ellipse(Color(0x554C1D14), 23f, 45f, 56f, 5f)
    ellipse(shade, 17f, 20f, 60f, 30f)
    drawApprovedHead(awake, Offset(51f, 23f), 49f)
    // Paws share the body transform and never appear on their own.
    ellipse(shade, 25f, 43f, 20f, 10f)
    ellipse(fur, 25f, 41f, 19f, 10f)
    ellipse(shade, 61f, 43f, 19f, 10f)
    ellipse(fur, 62f, 41f, 18f, 10f)
}

private fun DrawScope.drawSleep(asleep: ImageBitmap) {
    // Preserve the curled pose with the reference's actual closed-eye face.
    val width = 62
    drawImage(
        image = asleep,
        dstOffset = IntOffset(13, -5),
        dstSize = IntSize(width, (width.toFloat() * asleep.height / asleep.width).roundToInt()),
        filterQuality = FilterQuality.Medium,
    )
    drawCircle(tip.copy(alpha = .62f), 2.2f, Offset(79f, 11f))
    drawCircle(tip.copy(alpha = .35f), 1.3f, Offset(87f, 5f))
}

private fun DrawScope.drawWave(awake: ImageBitmap) {
    translate(1f, 27f) { drawTail(4f) }
    ellipse(shade, 21f, 20f, 60f, 31f)
    ellipse(tip, 41f, 33f, 23f, 16f)
    drawApprovedHead(awake, Offset(48f, 23f), 52f)
    drawPath(Path().apply {
        moveTo(63f, 40f); cubicTo(69f, 37f, 74f, 30f, 75f, 23f)
        cubicTo(75f, 17f, 82f, 14f, 86f, 19f); cubicTo(90f, 25f, 84f, 39f, 74f, 44f)
        quadraticTo(67f, 48f, 63f, 40f); close()
    }, fur)
    ellipse(tip, 77f, 17f, 8f, 7f)
    drawLine(shade, Offset(80f, 19f), Offset(80.6f, 22f), .9f, StrokeCap.Round)
    drawLine(shade, Offset(83f, 19f), Offset(83.4f, 22f), .9f, StrokeCap.Round)
}

private fun DrawScope.drawTail(wag: Float, opacity: Float = 1f) {
    rotate(wag, pivot = Offset(22f, 14f)) {
        val tail = Path().apply {
            moveTo(24f, 15f); cubicTo(15f, 19f, 3f, 15f, 1f, 4f)
            cubicTo(8f, 7f, 11f, -1f, 21f, 2f); cubicTo(27f, 4f, 28f, 10f, 24f, 15f); close()
        }
        drawPath(tail, fur.copy(alpha = opacity))
        val pale = Path().apply {
            moveTo(1f, 4f); cubicTo(6f, 6f, 9f, 3f, 13f, 2f)
            cubicTo(12f, 5f, 10f, 6f, 11f, 10f); cubicTo(7f, 10f, 5f, 11f, 5f, 12f)
            quadraticTo(2f, 8f, 1f, 4f); close()
        }
        drawPath(pale, tip.copy(alpha = opacity))
    }
}

private fun DrawScope.drawFox(awake: ImageBitmap, step: Float, opacity: Float, flip: Boolean) {
    scale(if (flip) -1f else 1f, 1f, pivot = Offset(30f, 12f)) {
        drawTail(step * 12f, opacity)
        drawOval(shade.copy(alpha = opacity), Offset(16f, 8f), Size(33f, 17f))
        drawOval(fur.copy(alpha = opacity), Offset(19f, 7f), Size(30f, 15f))
        rotate(-8f, pivot = Offset(49f, 11f)) {
            drawApprovedHead(awake, Offset(48f, 9f), 25f, opacity)
        }
        drawLine(shade.copy(alpha = opacity), Offset(26f, 20f), Offset(23f + 5f * step, 26f), 3.8f)
        drawLine(shade.copy(alpha = opacity), Offset(41f, 20f), Offset(44f - 5f * step, 26f), 3.8f)
    }
}
