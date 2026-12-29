package app.vulora

import android.animation.ValueAnimator
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

// The settings row owns touch, accessibility and actual state. This draws only the control.
@Composable
internal fun ThemeSwitchThumb(checked: Boolean, interaction: InteractionSource) {
    val pressed by interaction.collectIsPressedAsState()
    val motion = ValueAnimator.areAnimatorsEnabled()
    val position by animateFloatAsState(
        if (checked) 1f else 0f,
        if (motion) spring(dampingRatio = 0.82f, stiffness = 460f) else snap(),
        label = "theme thumb slide",
    )
    val pressure by animateFloatAsState(
        if (pressed && motion) 1f else 0f,
        if (!motion) snap() else if (pressed) tween(82, easing = FastOutSlowInEasing)
        else spring(dampingRatio = 0.75f, stiffness = 560f),
        label = "theme thumb press",
    )
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.size(width = 52.dp, height = 32.dp)) {
        val progress = position.coerceIn(0f, 1f)
        val touch = pressure.coerceIn(0f, 1f)
        val corner = CornerRadius(size.height / 2f)
        drawRoundRect(lerp(colors.outline, colors.primary, progress), cornerRadius = corner)
        val border = 1.5.dp.toPx()
        drawRoundRect(
            color = lerp(colors.surfaceContainerHighest, colors.primary, progress),
            topLeft = Offset(border, border),
            size = Size(size.width - 2 * border, size.height - 2 * border),
            cornerRadius = CornerRadius(corner.x - border),
        )
        val start = 15.dp.toPx()
        val x = start + (size.width - 2 * start) * position.coerceIn(-0.025f, 1.025f)
        val radius = (9f + 2f * progress).dp.toPx()
        val rx = radius * (1f + 0.14f * touch)
        val ry = radius * (1f - 0.08f * touch)
        drawOval(
            color = lerp(colors.onSurfaceVariant, colors.onPrimary, progress),
            topLeft = Offset(x - rx, center.y - ry),
            size = Size(2 * rx, 2 * ry),
        )
    }
}
