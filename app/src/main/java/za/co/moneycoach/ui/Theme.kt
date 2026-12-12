package za.co.moneycoach.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.flow.MutableStateFlow

/** Anything that changes data bumps this, and screens reload. */
object Bus {
    val tick = MutableStateFlow(0)
    fun bump() { tick.value = tick.value + 1 }
}

object Mc {
    val green = Color(0xFF2BB673)
    val gold = Color(0xFFE2B33F)
    val red = Color(0xFFFF6B5B)
    val amber = Color(0xFFF2A93B)
    val sky = Color(0xFF5DB8F5)
    val passport = Color(0xFF0F4D3B)
}

private val Scheme = darkColorScheme(
    primary = Color(0xFF6FD3A6), onPrimary = Color(0xFF00381F),
    primaryContainer = Color(0xFF0F4D3B), onPrimaryContainer = Color(0xFFCFF3E1),
    secondary = Mc.gold, onSecondary = Color(0xFF2B1D00),
    secondaryContainer = Color(0xFF4A3A10), onSecondaryContainer = Color(0xFFFFE3A6),
    tertiary = Mc.sky, onTertiary = Color(0xFF00233A),
    background = Color(0xFF0E1A16), onBackground = Color(0xFFE6F2EC),
    surface = Color(0xFF13231D), onSurface = Color(0xFFE6F2EC),
    surfaceVariant = Color(0xFF1E332A), onSurfaceVariant = Color(0xFFA9C2B7),
    surfaceContainer = Color(0xFF172A23), surfaceContainerHigh = Color(0xFF1D332B),
    surfaceContainerLow = Color(0xFF122019), surfaceContainerHighest = Color(0xFF243D33),
    outline = Color(0xFF4F6E61), outlineVariant = Color(0xFF2B463B),
    error = Color(0xFFFF8A80),
)

private val Type = Typography().let { t ->
    t.copy(
        headlineLarge = t.headlineLarge.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold),
        headlineMedium = t.headlineMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold),
        headlineSmall = t.headlineSmall.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun McTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Type, content = content)
}
