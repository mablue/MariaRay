package com.mariaray.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mariaray.app.R

object MariaColors {
    // Deep velvet cosmic void base
    val ObsidianBg = Color(0xFF060811)
    // Solid elevated surfaces (guaranteed legibility for AlertDialogs & DropdownMenus)
    val SurfaceNavy = Color(0xFF0E1426)
    val SurfaceElevated = Color(0xFF17203A)
    // Frosted translucent fuzzy glass surfaces (let live nebula aura glow subtly behind cards)
    val GlassSurface = Color(0xBF0E1528)
    val GlassElevated = Color(0xCC17213C)
    val GlassDock = Color(0xD90B1020)

    // Luminous hairline borders & specular highlights
    val BorderHairline = Color(0xFF28365C)
    val SpecularRim = Color(0xFF4F6AA8)

    // Bioluminescent Fuzzy Cortex Palette
    val ElectricViolet = Color(0xFF8B5CF6)
    val LuminousCyan = Color(0xFF22D3EE)
    val EmeraldSignal = Color(0xFF34D399)
    val AmberWarn = Color(0xFFFBBF24)
    val KeywordRose = Color(0xFFF472B6)
    val CoralError = Color(0xFFFB7185)

    // High-contrast ink tokens
    val InkPrimary = Color(0xFFF8FAFC)
    val InkSecondary = Color(0xFF9EB0CC)
    val InkMuted = Color(0xFF6B7F9E)

    /** Diagonal specular crystal border for floating fuzzy glass cards. */
    fun glassBorderBrush(accent: Color = LuminousCyan, strength: Float = 0.42f): Brush =
        Brush.linearGradient(
            colors = listOf(
                accent.copy(alpha = strength),
                SpecularRim.copy(alpha = strength * 0.45f),
                BorderHairline.copy(alpha = 0.55f)
            ),
            start = Offset.Zero,
            end = Offset(600f, 360f)
        )

    /** Signature neural violet-to-cyan-to-emerald gradient. */
    fun neuralGradient(alpha: Float = 1f): Brush = Brush.linearGradient(
        colors = listOf(
            ElectricViolet.copy(alpha = alpha),
            LuminousCyan.copy(alpha = alpha)
        )
    )
}

val SpaceGroteskFamily = FontFamily(Font(R.font.space_grotesk, FontWeight.Normal))
val PlusJakartaFamily = FontFamily(Font(R.font.plus_jakarta_sans, FontWeight.Normal))
val JetBrainsMonoFamily = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal))

private val MariaDarkColorScheme = darkColorScheme(
    primary = MariaColors.ElectricViolet,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF2B1F5C),
    onPrimaryContainer = Color(0xFFEDE9FE),
    secondary = MariaColors.LuminousCyan,
    onSecondary = Color(0xFF04222B),
    secondaryContainer = Color(0xFF0E3245),
    onSecondaryContainer = Color(0xFFCFFAFE),
    tertiary = MariaColors.EmeraldSignal,
    onTertiary = Color(0xFF022C22),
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
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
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
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp)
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
