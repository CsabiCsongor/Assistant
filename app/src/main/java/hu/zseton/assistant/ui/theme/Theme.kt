package hu.zseton.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Warm, tactile, alive palette — zero neon AI cyan/purple
val BgDark = Color(0xFF101114)
val SurfaceDark = Color(0xFF181A20)
val SurfaceElevated = Color(0xFF22252E)
val BorderSubtle = Color(0xFF2B2F3A)

val AccentCoral = Color(0xFFFF6B35)
val AccentCoralSoft = Color(0xFF2E1D17)
val AccentPrimary = AccentCoral

val StatusGreen = Color(0xFF22C55E)
val StatusAmber = Color(0xFFF59E0B)
val StatusRose = Color(0xFFEF4444)

val TextPrimary = Color(0xFFF6F2EB)
val TextSecondary = Color(0xFF9C968E)

private val WarmAliveDarkScheme = darkColorScheme(
    primary = AccentCoral,
    onPrimary = Color(0xFF140A05),
    primaryContainer = AccentCoralSoft,
    onPrimaryContainer = Color(0xFFFFD6C4),
    secondary = Color(0xFFE6DFD5),
    onSecondary = BgDark,
    tertiary = StatusGreen,
    background = BgDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outline = BorderSubtle,
    error = StatusRose,
    onError = Color.White
)

@Composable
fun AssistantTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WarmAliveDarkScheme,
        content = content
    )
}
