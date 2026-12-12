package app.portfolioengine.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Shared palette for screens, trade directions, and the allocation comparison.
private val Light = lightColorScheme(
    primary = Color(0xFF503C9B), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEAE4FF), onPrimaryContainer = Color(0xFF342361),
    secondary = Color(0xFF60586D), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF1EAF1), onSecondaryContainer = Color(0xFF30293C),
    tertiary = Color(0xFF903D13), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFE6D1), onTertiaryContainer = Color(0xFF502500),
    background = Color(0xFFF8F6F2), onBackground = Color(0xFF211D30),
    surface = Color(0xFFF8F6F2), onSurface = Color(0xFF211D30),
    surfaceVariant = Color(0xFFEDE9F1), onSurfaceVariant = Color(0xFF625C6F),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF2EFF5), surfaceContainerHigh = Color(0xFFEAE7F1), surfaceContainerHighest = Color(0xFFE3DFEB),
    outline = Color(0xFF837D91), outlineVariant = Color(0xFFE2DDE6),
    error = Color(0xFFB3261E), onError = Color(0xFFFFFFFF), errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF5C1512),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFC7B6FF), onPrimary = Color(0xFF2B1A59),
    primaryContainer = Color(0xFF453279), onPrimaryContainer = Color(0xFFEBE4FF),
    secondary = Color(0xFFCDC4DA), onSecondary = Color(0xFF30293C),
    secondaryContainer = Color(0xFF383345), onSecondaryContainer = Color(0xFFECE5F3),
    tertiary = Color(0xFFFFB783), onTertiary = Color(0xFF502500),
    tertiaryContainer = Color(0xFF64310E), onTertiaryContainer = Color(0xFFFFE6D1),
    background = Color(0xFF12101E), onBackground = Color(0xFFF6F2FC),
    surface = Color(0xFF12101E), onSurface = Color(0xFFF6F2FC),
    surfaceVariant = Color(0xFF302C40), onSurfaceVariant = Color(0xFFBFB8CF),
    surfaceContainerLowest = Color(0xFF100E19), surfaceContainerLow = Color(0xFF201D2D),
    surfaceContainer = Color(0xFF211D30), surfaceContainerHigh = Color(0xFF302B42), surfaceContainerHighest = Color(0xFF39344B),
    outline = Color(0xFF948BA6), outlineVariant = Color(0xFF3E384F),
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
    buy = Color(0xFF116B45), buyContainer = Color(0xFFDDF1E5),
    sell = Color(0xFFB83A2E), sellContainer = Color(0xFFF8E0DC),
    warn = Color(0xFF903D13), warnContainer = Color(0xFFFFE6D1),
    series = listOf(Color(0xFF503C9B), Color(0xFFE4743D), Color(0xFF12877D), Color(0xFFB84E85), Color(0xFF5389CE), Color(0xFFA98A28)),
)
private val DarkTokens = Tokens(
    buy = Color(0xFF7BD3A0), buyContainer = Color(0xFF173D2A),
    sell = Color(0xFFF0958A), sellContainer = Color(0xFF4A1D18),
    warn = Color(0xFFFFB783), warnContainer = Color(0xFF64310E),
    series = listOf(Color(0xFFC7B6FF), Color(0xFFFFA16E), Color(0xFF62DCC1), Color(0xFFFF92B6), Color(0xFF87B8FF), Color(0xFFE5CF77)),
)

val LocalTokens = staticCompositionLocalOf { LightTokens }

private val AppTypography = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp, fontFeatureSettings = "tnum"),
        headlineMedium = t.headlineMedium.copy(fontFamily = FontFamily.Serif, fontSize = 32.sp, lineHeight = 39.sp, letterSpacing = (-1).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.5).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(14.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun PortfolioTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTokens provides if (dark) DarkTokens else LightTokens) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
