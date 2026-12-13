package kz.uralsk.citymap

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightCityColors = lightColorScheme(
    primary = Color(0xFF006E90),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F3FA),
    onPrimaryContainer = Color(0xFF004C66),
    secondary = Color(0xFF00A8C6),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6F4FA),
    onSecondaryContainer = Color(0xFF06445C),
    background = Color(0xFFF3F7FB),
    onBackground = Color(0xFF0F2236),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF102238),
    surfaceVariant = Color(0xFFEAF1F8),
    surfaceContainer = Color(0xFFF5F9FD),
    surfaceContainerHigh = Color(0xFFEEF4F9),
    onSurfaceVariant = Color(0xFF53697E),
    outline = Color(0xFF7B90A5),
    outlineVariant = Color(0xFFD6E2EE),
)

private val DarkCityColors = darkColorScheme(
    primary = Color(0xFF1CF2F6),
    onPrimary = Color(0xFF062127),
    primaryContainer = Color(0xFF133642),
    onPrimaryContainer = Color(0xFFDFFDFE),
    secondary = Color(0xFF1CF2F6),
    onSecondary = Color(0xFF062127),
    secondaryContainer = Color(0xFF16323F),
    onSecondaryContainer = Color(0xFFBAF9FB),
    background = Color(0xFF0F1722),
    onBackground = Color(0xFFF3F6FC),
    surface = Color(0xFF17212F),
    onSurface = Color(0xFFF4F7FF),
    surfaceVariant = Color(0xFF233042),
    surfaceContainer = Color(0xFF1B2636),
    surfaceContainerHigh = Color(0xFF243245),
    onSurfaceVariant = Color(0xFF9FB0C5),
    outline = Color(0xFF6B7F97),
    outlineVariant = Color(0xFF2A394D),
)

@Composable
internal fun UralskTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkCityColors else LightCityColors, content = content)
}
