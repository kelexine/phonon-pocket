// Author: kelexine <https://github.com/kelexine>
// Purpose: Phonon Pocket Material 3 theme defaulting to high-craft Obsidian Acoustic Dark aesthetic.

package dev.kelexine.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val PhononDarkScheme = darkColorScheme(
    primary = AcousticCyan,
    onPrimary = Color(0xFF042233),
    primaryContainer = AcousticCyanContainer,
    onPrimaryContainer = AcousticOnCyanContainer,
    secondary = WarmAmber,
    onSecondary = Color(0xFF2D1900),
    secondaryContainer = WarmAmberContainer,
    onSecondaryContainer = WarmOnAmberContainer,
    tertiary = SignalEmerald,
    onTertiary = Color(0xFF04261B),
    tertiaryContainer = SignalEmeraldContainer,
    onTertiaryContainer = Color(0xFFA7F3D0),
    error = SignalRose,
    onError = Color(0xFF3A090E),
    errorContainer = SignalRoseContainer,
    onErrorContainer = Color(0xFFFECACA),
    background = ObsidianBg,
    onBackground = InkPrimary,
    surface = ObsidianSurface,
    onSurface = InkPrimary,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceHigh,
    surfaceContainerHigh = ObsidianSurfaceHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineSubtle,
)

private val PhononLightScheme = lightColorScheme(
    primary = AcousticCyanDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFFD97706),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFEF3C7),
    onSecondaryContainer = Color(0xFF78350F),
    tertiary = Color(0xFF059669),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1FAE5),
    onTertiaryContainer = Color(0xFF064E3B),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    background = DaylightBg,
    onBackground = DaylightInk,
    surface = DaylightSurface,
    onSurface = DaylightInk,
    surfaceVariant = DaylightSurfaceHigh,
    onSurfaceVariant = DaylightInkMuted,
    outline = DaylightOutline,
)

val PhononShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun PhononPocketTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) PhononDarkScheme else PhononLightScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = PhononShapes,
        content = content,
    )
}
