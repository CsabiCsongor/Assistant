package hu.zseton.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgDark = Color(0xFF0B0C0F)
val SurfaceDark = Color(0xFF14161B)
val SurfaceElevated = Color(0xFF1C1F26)
val BorderSubtle = Color(0xFF262A34)
val AccentPrimary = Color(0xFFF5F6F8)
val AccentMuted = Color(0xFF2A2E39)
val StatusGreen = Color(0xFF34D399)
val StatusAmber = Color(0xFFFBBF24)
val StatusRose = Color(0xFFF87171)
val TextPrimary = Color(0xFFF5F6F8)
val TextSecondary = Color(0xFF8E95A2)

private val MinimalDarkScheme = darkColorScheme(
    primary = AccentPrimary,
    onPrimary = BgDark,
    primaryContainer = AccentMuted,
    onPrimaryContainer = TextPrimary,
    secondary = Color(0xFFD1D5DB),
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
    onError = BgDark
)

@Composable
fun AssistantTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MinimalDarkScheme,
        content = content
    )
}
