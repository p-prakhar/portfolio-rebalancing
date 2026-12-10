package app.portfolioengine.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Shared palette for screens, trade directions, and the allocation comparison.
private val Light = lightColorScheme(
    primary = Color(0xFF07614F), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDAF3E8), onPrimaryContainer = Color(0xFF074135),
    secondary = Color(0xFF5E5B52), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEFECE3), onSecondaryContainer = Color(0xFF2B2A26),
    tertiary = Color(0xFF8A6A1F), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF6EBCB), onTertiaryContainer = Color(0xFF3F2F08),
    background = Color(0xFFF5F7F5), onBackground = Color(0xFF172322),
    surface = Color(0xFFF5F7F5), onSurface = Color(0xFF172322),
    surfaceVariant = Color(0xFFE9EFEB), onSurfaceVariant = Color(0xFF495B56),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEDF2EE), surfaceContainerHigh = Color(0xFFE7EEE9), surfaceContainerHighest = Color(0xFFDEE9E2),
    outline = Color(0xFF81928B), outlineVariant = Color(0xFFD9E4DE),
    error = Color(0xFFB3261E), onError = Color(0xFFFFFFFF), errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF5C1512),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9DE4CC), onPrimary = Color(0xFF07382D),
    primaryContainer = Color(0xFF16473C), onPrimaryContainer = Color(0xFFB8F3DB),
    secondary = Color(0xFFC9C6BC), onSecondary = Color(0xFF2B2A26),
    secondaryContainer = Color(0xFF33322E), onSecondaryContainer = Color(0xFFE6E3DA),
    tertiary = Color(0xFFE3C16F), onTertiary = Color(0xFF3F2F08),
    tertiaryContainer = Color(0xFF4A3A12), onTertiaryContainer = Color(0xFFF6EBCB),
    background = Color(0xFF101B1A), onBackground = Color(0xFFE8F1ED),
    surface = Color(0xFF101B1A), onSurface = Color(0xFFE8F1ED),
    surfaceVariant = Color(0xFF273733), onSurfaceVariant = Color(0xFFB3C7BF),
    surfaceContainerLowest = Color(0xFF0C1514), surfaceContainerLow = Color(0xFF172322),
    surfaceContainer = Color(0xFF172322), surfaceContainerHigh = Color(0xFF23312E), surfaceContainerHighest = Color(0xFF2C3D38),
    outline = Color(0xFF6E6C66), outlineVariant = Color(0xFF344943),
    error = Color(0xFFF2B8B5), onError = Color(0xFF601410), errorContainer = Color(0xFF8C1D18), onErrorContainer = Color(0xFFF9DEDC),
)

@Immutable
data class Tokens(
    val buy: Color, val buyContainer: Color,
    val sell: Color, val sellContainer: Color,
    val warn: Color, val warnContainer: Color,
    val series: List<Color>,
)

private val LightTokens = Tokens(
    buy = Color(0xFF1B7F4B), buyContainer = Color(0xFFDDF1E5),
    sell = Color(0xFFB83A2E), sellContainer = Color(0xFFF8E0DC),
    warn = Color(0xFF8A6A1F), warnContainer = Color(0xFFF6EBCB),
    series = listOf(Color(0xFF07614F), Color(0xFFC98A1B), Color(0xFF3F6FB5), Color(0xFF9B4F7A), Color(0xFF6B7F2A), Color(0xFF8A8780)),
)
private val DarkTokens = Tokens(
    buy = Color(0xFF7BD3A0), buyContainer = Color(0xFF173D2A),
    sell = Color(0xFFF0958A), sellContainer = Color(0xFF4A1D18),
    warn = Color(0xFFE3C16F), warnContainer = Color(0xFF4A3A12),
    series = listOf(Color(0xFF9DE4CC), Color(0xFFE3B55A), Color(0xFF8FB3EA), Color(0xFFD59ABB), Color(0xFFB5C977), Color(0xFFA9A69E)),
)

val LocalTokens = staticCompositionLocalOf { LightTokens }

private val AppTypography = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp, fontFeatureSettings = "tnum"),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    )
}

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun PortfolioTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTokens provides if (dark) DarkTokens else LightTokens) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
