package com.mariaray.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mariaray.app.R

object MariaColors {
    val ObsidianBg = Color(0xFF090C16)
    val SurfaceNavy = Color(0xFF12172A)
    val SurfaceElevated = Color(0xFF1A213B)
    val BorderHairline = Color(0xFF263052)
    val ElectricViolet = Color(0xFF7C5CFF)
    val LuminousCyan = Color(0xFF22D3EE)
    val EmeraldSignal = Color(0xFF10B981)
    val AmberWarn = Color(0xFFF59E0B)
    val CoralError = Color(0xFFEF4444)
    val InkPrimary = Color(0xFFF1F5F9)
    val InkSecondary = Color(0xFF94A3B8)
    val InkMuted = Color(0xFF64748B)
}

val SpaceGroteskFamily = FontFamily(Font(R.font.space_grotesk, FontWeight.Normal))
val PlusJakartaFamily = FontFamily(Font(R.font.plus_jakarta_sans, FontWeight.Normal))
val JetBrainsMonoFamily = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal))

private val MariaDarkColorScheme = darkColorScheme(
    primary = MariaColors.ElectricViolet,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF292154),
    onPrimaryContainer = Color(0xFFE5DEFF),
    secondary = MariaColors.LuminousCyan,
    onSecondary = Color(0xFF04222B),
    secondaryContainer = Color(0xFF103142),
    onSecondaryContainer = Color(0xFFB5F4FF),
    tertiary = MariaColors.EmeraldSignal,
    onTertiary = Color(0xFF032318),
    background = MariaColors.ObsidianBg,
    onBackground = MariaColors.InkPrimary,
    surface = MariaColors.SurfaceNavy,
    onSurface = MariaColors.InkPrimary,
    surfaceVariant = MariaColors.SurfaceElevated,
    onSurfaceVariant = MariaColors.InkSecondary,
    outline = MariaColors.BorderHairline,
    error = MariaColors.CoralError,
    onError = Color.White
)

val MariaTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = PlusJakartaFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = PlusJakartaFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    labelMedium = TextStyle(
        fontFamily = PlusJakartaFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

val MariaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp)
)

@Composable
fun MariaRayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MariaDarkColorScheme,
        typography = MariaTypography,
        shapes = MariaShapes,
        content = content
    )
}
