package com.mariaray.shared.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object MariaColors {
    val ObsidianBg = Color(0xFF0A0D14)
    val DeepNavy = Color(0xFF0F1420)
    val SurfaceNavy = Color(0xFF151C2C)
    val SurfaceElevated = Color(0xFF1E273B)
    val BorderHairline = Color(0xFF28344E)

    val LuminousCyan = Color(0xFF22D3EE)
    val CyanDim = Color(0xFF0E7490)
    val ElectricViolet = Color(0xFF7C5CFC)
    val EmeraldSignal = Color(0xFF10B981)
    val AmberWarning = Color(0xFFF59E0B)
    val CoralError = Color(0xFFEF4444)

    val InkPrimary = Color(0xFFF3F6FC)
    val InkSecondary = Color(0xFF94A3B8)
    val InkMuted = Color(0xFF64748B)
}

private val MariaColorScheme = darkColorScheme(
    primary = MariaColors.LuminousCyan,
    onPrimary = MariaColors.ObsidianBg,
    primaryContainer = MariaColors.CyanDim,
    onPrimaryContainer = MariaColors.InkPrimary,
    secondary = MariaColors.ElectricViolet,
    onSecondary = MariaColors.InkPrimary,
    tertiary = MariaColors.EmeraldSignal,
    background = MariaColors.ObsidianBg,
    onBackground = MariaColors.InkPrimary,
    surface = MariaColors.SurfaceNavy,
    onSurface = MariaColors.InkPrimary,
    surfaceVariant = MariaColors.SurfaceElevated,
    onSurfaceVariant = MariaColors.InkSecondary,
    outline = MariaColors.BorderHairline,
    error = MariaColors.CoralError,
    onError = MariaColors.InkPrimary
)

private val MariaTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp
    )
)

@Composable
fun MariaRaySharedTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MariaColorScheme,
        typography = MariaTypography,
        content = content
    )
}
