package app.vulora

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ledgerShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)
private val ledgerType = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontSize = 40.sp, lineHeight = 48.sp, letterSpacing = (-1).sp, fontFeatureSettings = "tnum"),
        headlineMedium = headlineMedium.copy(fontSize = 30.sp, lineHeight = 38.sp, letterSpacing = (-0.6).sp),
        titleLarge = titleLarge.copy(fontSize = 20.sp, lineHeight = 28.sp),
        titleSmall = titleSmall.copy(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        bodyMedium = bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp, fontFeatureSettings = "tnum"),
        bodySmall = bodySmall.copy(fontSize = 13.sp, lineHeight = 19.sp),
        labelSmall = labelSmall.copy(fontSize = 12.sp, lineHeight = 18.sp)
    )
}

@Composable
internal fun Modifier.ledgerTile() = padding(vertical = 3.dp)
    .clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHigh)

@Composable
internal fun Modifier.ledgerSky(): Modifier {
    val colors = MaterialTheme.colorScheme
    return background(Brush.verticalGradient(
        0f to androidx.compose.ui.graphics.lerp(colors.surface, colors.primaryContainer, .64f),
        .42f to colors.surface, 1f to colors.surface
    ))
}

private val paper = Color(0xFFF8F9F4)
private val ink = Color(0xFF171D19)
private val forest = Color(0xFF143D2D)
private val sage = Color(0xFFA9D6BD)
private val mint = Color(0xFFDEF0DF)
private val mist = Color(0xFFE7EDE4)
private val pine = Color(0xFF265F48)
private val light = lightColorScheme(
    outlineVariant = Color(0xFFE2E7DE), surfaceContainer = Color(0xFFEEF2EA), surfaceContainerLow = Color.White, surfaceContainerHighest = mist, surfaceTint = pine, secondary = pine, primary = pine, onPrimary = Color.White, primaryContainer = mint, onPrimaryContainer = forest,
    secondaryContainer = mist, onSecondaryContainer = ink,
    surface = paper, background = paper, onBackground = ink, onSurface = ink,
    surfaceVariant = mist, surfaceContainerHigh = Color(0xFFFFFFFC),
    onSurfaceVariant = Color(0xFF535F57), outline = Color(0xFF707C73)
)
private val dark = darkColorScheme(
    outlineVariant = Color(0xFF37483E), surfaceContainer = Color(0xFF1D2821), surfaceContainerLow = Color(0xFF1B231E), surfaceContainerHighest = Color(0xFF304036), surfaceTint = sage, secondary = sage, primary = sage, onPrimary = Color(0xFF133727), primaryContainer = Color(0xFF264C39),
    onPrimaryContainer = mint, background = Color(0xFF141B17), surface = Color(0xFF141B17),
    onSurface = mint, onBackground = mint, surfaceVariant = Color(0xFF303C34), surfaceContainerHigh = Color(0xFF232E27),
    onSurfaceVariant = Color(0xFFBCCAC0), secondaryContainer = Color(0xFF32493C),
    onSecondaryContainer = mint, outline = Color(0xFF93A399)
)

internal val LocalFoxTheme = staticCompositionLocalOf { false }

private val foxNight = dark.copy(
    outlineVariant = Color(0xFF513C31), surfaceContainer = Color(0xFF30201A), surfaceContainerLow = Color(0xFF291C18), surfaceContainerHighest = Color(0xFF49352C), secondary = Color(0xFFFFBA89), surfaceTint = Color(0xFFFFAA68), primary = Color(0xFFFFAA68), onPrimary = Color(0xFF392115),
    primaryContainer = Color(0xFF66361F), onPrimaryContainer = Color(0xFFFFDBC3),
    secondaryContainer = Color(0xFF4A3024), onSecondaryContainer = Color(0xFFFFDECB),
    surface = Color(0xFF211613), background = Color(0xFF211613),
    surfaceVariant = Color(0xFF4C342B), surfaceContainerHigh = Color(0xFF39271F),
    onSurface = Color(0xFFFFE5D7), onBackground = Color(0xFFFFE5D7),
    onSurfaceVariant = Color(0xFFDCC2B2), outline = Color(0xFFAA8879),
)

@Composable
fun VuloraTheme(darkMode: Boolean, foxTheme: Boolean = false, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalVuloraDark provides darkMode, LocalFoxTheme provides foxTheme) {
        MaterialTheme(shapes = ledgerShapes, typography = ledgerType, colorScheme = if (foxTheme) foxNight else if (darkMode) dark else light, content = content)
    }
}
