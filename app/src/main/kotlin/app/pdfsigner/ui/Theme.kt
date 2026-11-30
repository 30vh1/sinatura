package app.pdfsigner.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Brand {
    val Blue = Color(0xFF2F5BEA)
    val Indigo = Color(0xFF4F2FD6)
    val Green = Color(0xFF10B981)
}

private val Light = lightColorScheme(
    primary = Brand.Blue, onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EAFF), onPrimaryContainer = Color(0xFF14286B),
    secondary = Brand.Indigo, onSecondary = Color.White,
    secondaryContainer = Color(0xFFECE7FF), onSecondaryContainer = Color(0xFF2A1A73),
    tertiary = Brand.Green, onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD8F5EA), onTertiaryContainer = Color(0xFF064E3B),
    background = Color(0xFFF5F7FB), onBackground = Color(0xFF0F172A),
    surface = Color.White, onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEEF1F7), onSurfaceVariant = Color(0xFF5B6779),
    surfaceContainerLow = Color(0xFFF8F9FC), surfaceContainer = Color(0xFFF1F4F9),
    surfaceContainerHigh = Color(0xFFEAEEF5),
    outline = Color(0xFFCBD5E1), outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626), errorContainer = Color(0xFFFDE8E8), onErrorContainer = Color(0xFF7F1D1D),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8EA8FF), onPrimary = Color(0xFF0B1B55),
    primaryContainer = Color(0xFF223A99), onPrimaryContainer = Color(0xFFDCE4FF),
    secondary = Color(0xFFB4A3FF), onSecondary = Color(0xFF22106B),
    secondaryContainer = Color(0xFF35238F), onSecondaryContainer = Color(0xFFE8E1FF),
    tertiary = Color(0xFF4ADE9F), onTertiary = Color(0xFF003824),
    tertiaryContainer = Color(0xFF0D4A35), onTertiaryContainer = Color(0xFFC6F6E0),
    background = Color(0xFF0B1020), onBackground = Color(0xFFE5E9F2),
    surface = Color(0xFF131A2E), onSurface = Color(0xFFE5E9F2),
    surfaceVariant = Color(0xFF1C2440), onSurfaceVariant = Color(0xFF9AA5BD),
    surfaceContainerLow = Color(0xFF111729), surfaceContainer = Color(0xFF171E34),
    surfaceContainerHigh = Color(0xFF1E2640),
    outline = Color(0xFF3A4562), outlineVariant = Color(0xFF283150),
    error = Color(0xFFF87171), errorContainer = Color(0xFF4C1414), onErrorContainer = Color(0xFFFDE2E2),
)

@Composable
fun rememberInter(): FontFamily {
    val assets = LocalContext.current.assets
    return remember(assets) {
        FontFamily(
            Font("fonts/Inter-Regular.ttf", assets, FontWeight.Normal),
            Font("fonts/Inter-Regular.ttf", assets, FontWeight.Medium),
            Font("fonts/Inter-SemiBold.ttf", assets, FontWeight.SemiBold),
            Font("fonts/Inter-SemiBold.ttf", assets, FontWeight.Bold),
        )
    }
}

private fun typography(f: FontFamily): Typography {
    fun s(size: Int, weight: FontWeight, line: Int, tracking: Double = 0.0) =
        TextStyle(fontFamily = f, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.sp)
    return Typography(
        displaySmall = s(34, FontWeight.SemiBold, 40, -0.6),
        headlineMedium = s(28, FontWeight.SemiBold, 34, -0.4),
        headlineSmall = s(24, FontWeight.SemiBold, 30, -0.3),
        titleLarge = s(20, FontWeight.SemiBold, 26, -0.2),
        titleMedium = s(16, FontWeight.SemiBold, 22),
        titleSmall = s(14, FontWeight.SemiBold, 20),
        bodyLarge = s(16, FontWeight.Normal, 24),
        bodyMedium = s(14, FontWeight.Normal, 20),
        bodySmall = s(12, FontWeight.Normal, 16),
        labelLarge = s(15, FontWeight.SemiBold, 20),
        labelMedium = s(12, FontWeight.SemiBold, 16, 0.2),
        labelSmall = s(11, FontWeight.SemiBold, 14, 0.6),
    )
}

@Composable
fun PdfSignerTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = typography(rememberInter()),
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(24.dp),
        ),
        content = content,
    )
}
