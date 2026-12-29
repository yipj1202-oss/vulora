package app.vulora

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.hypot

internal typealias ThemeChange = (Boolean?, Offset?) -> Unit

internal fun themeRevealRadius(width: Float, height: Float, x: Float, y: Float): Float =
    hypot(maxOf(x, width - x), maxOf(y, height - y))

private data class OutgoingTheme(val image: ImageBitmap, val origin: Offset)

@Composable
internal fun ThemeReveal(
    currentDark: Boolean,
    systemDark: Boolean,
    applyPreference: (Boolean?) -> Unit,
    content: @Composable (ThemeChange) -> Unit
) {
    val frameLayer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    val circle = remember { Path() }
    var capture by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var outgoing by remember { mutableStateOf<OutgoingTheme?>(null) }
    val change: ThemeChange = change@ { desired, origin ->
        if (running) return@change
        if ((desired ?: systemDark) == currentDark || origin == null || !ValueAnimator.areAnimatorsEnabled()) {
            applyPreference(desired)
            return@change
        }
        running = true
        scope.launch {
            try {
                // Draw the actual outgoing page once to a memory-only texture. No second
                // interactive screen, double subscriptions, or snapshots written to storage.
                capture = true
                withFrameNanos { }
                withFrameNanos { }
                val image = try {
                    frameLayer.toImageBitmap()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                capture = false
                if (image != null) {
                    progress.snapTo(0f)
                    outgoing = OutgoingTheme(image, origin)
                }
                applyPreference(desired)
                if (image != null) {
                    // A long-radius sweep needs time in its middle, not just a slow
                    // tail after the visible page is already mostly covered.
                    progress.animateTo(
                        1f,
                        tween(durationMillis = 520, easing = CubicBezierEasing(0.28f, 0.12f, 0.52f, 1f))
                    )
                }
            } finally {
                capture = false
                outgoing = null
                running = false
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        outgoing?.let {
            Image(it.image, contentDescription = null, modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.None)
        }
        Box(Modifier.fillMaxSize().drawWithContent {
            val previous = outgoing
            when {
                capture -> {
                    frameLayer.record { this@drawWithContent.drawContent() }
                    drawLayer(frameLayer)
                }
                previous != null && previous.image.width == size.width.toInt() && previous.image.height == size.height.toInt() -> {
                    val center = Offset(previous.origin.x.coerceIn(0f, size.width), previous.origin.y.coerceIn(0f, size.height))
                    val radius = themeRevealRadius(size.width, size.height, center.x, center.y) * progress.value
                    circle.reset()
                    circle.addOval(Rect(center, radius))
                    clipPath(circle) { this@drawWithContent.drawContent() }
                }
                else -> drawContent()
            }
        }) { content(change) }
    }
}

// Observe the same gesture as the regular Material switch, without intercepting it.
internal class ThemeOrigin {
    private var coordinates: LayoutCoordinates? = null
    private var pending: Offset? = null

    fun modifier(): Modifier =
        Modifier.onGloballyPositioned { coordinates = it }.pointerInput(this) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pending = null
                val origin = coordinates?.takeIf { it.isAttached }?.localToRoot(down.position)
                val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
                if (up != null) pending = origin
            }
        }

    fun take(): Offset? {
        val hit = pending
        pending = null
        if (hit != null) return hit
        return coordinates?.takeIf { it.isAttached }?.let {
            it.localToRoot(Offset(it.size.width / 2f, it.size.height / 2f))
        }
    }
}
