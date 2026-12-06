package za.co.weekquest.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Wq {
    val gold = Color(0xFFFFC247)
    val goldDeep = Color(0xFFE09A12)
    val violet = Color(0xFF8B7CF6)
    val green = Color(0xFF2BB673)
    val coral = Color(0xFFFF7A6B)
    val sky = Color(0xFF4CB8F6)
}

private val Dark = darkColorScheme(
    primary = Color(0xFF9D8FFF), onPrimary = Color(0xFF1A1340),
    primaryContainer = Color(0xFF3A3180), onPrimaryContainer = Color(0xFFE6E1FF),
    secondary = Wq.gold, onSecondary = Color(0xFF2B1D00),
    secondaryContainer = Color(0xFF4A3A10), onSecondaryContainer = Color(0xFFFFE3A6),
    tertiary = Wq.green, onTertiary = Color(0xFF00210F),
    background = Color(0xFF14122B), onBackground = Color(0xFFEDEBFF),
    surface = Color(0xFF1B1838), onSurface = Color(0xFFEDEBFF),
    surfaceVariant = Color(0xFF29254F), onSurfaceVariant = Color(0xFFC3BEE8),
    surfaceContainer = Color(0xFF211D45), surfaceContainerHigh = Color(0xFF2A2654),
    surfaceContainerLow = Color(0xFF1A1736), surfaceContainerHighest = Color(0xFF332E62),
    outline = Color(0xFF5E5890), outlineVariant = Color(0xFF3C3770),
    error = Color(0xFFFF8A80),
)

private val Light = lightColorScheme(
    primary = Color(0xFF5546D1), onPrimary = Color.White,
    primaryContainer = Color(0xFFE5E0FF), onPrimaryContainer = Color(0xFF1C1260),
    secondary = Color(0xFFC98A0B), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE7B3), onSecondaryContainer = Color(0xFF3A2700),
    tertiary = Color(0xFF1E9E5E), onTertiary = Color.White,
    background = Color(0xFFFBF7F0), onBackground = Color(0xFF1F1B3A),
    surface = Color(0xFFFFFDF8), onSurface = Color(0xFF1F1B3A),
    surfaceVariant = Color(0xFFF1EBDF), onSurfaceVariant = Color(0xFF5A5470),
    surfaceContainer = Color(0xFFF6F0E4), surfaceContainerHigh = Color(0xFFF0E9DB),
    surfaceContainerLow = Color(0xFFFAF5EC), surfaceContainerHighest = Color(0xFFEAE2D2),
    outline = Color(0xFFA59EB8), outlineVariant = Color(0xFFDDD5C6),
)

private val Display = FontFamily.Serif

private val Type = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontFamily = Display, fontWeight = FontWeight.Bold),
        headlineLarge = t.headlineLarge.copy(fontFamily = Display, fontWeight = FontWeight.Bold),
        headlineMedium = t.headlineMedium.copy(fontFamily = Display, fontWeight = FontWeight.Bold),
        headlineSmall = t.headlineSmall.copy(fontFamily = Display, fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontFamily = Display, fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

val Eyebrow = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)

@Composable
fun WeekQuestTheme(mode: Int, content: @Composable () -> Unit) {
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
}
