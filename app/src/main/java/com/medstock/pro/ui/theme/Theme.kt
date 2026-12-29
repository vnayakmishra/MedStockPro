package com.medstock.pro.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val TealPrimary = Color(0xFF0D7C66)
val TealDark = Color(0xFF095848)
val MintSurface = Color(0xFFE6F4F1)
val MintAccent = Color(0xFFB7E1D8)
val AppBg = Color(0xFFF4F7F8)
val CardBg = Color(0xFFFFFFFF)
val InkDark = Color(0xFF11212B)
val InkMuted = Color(0xFF5A6B76)
val BorderLight = Color(0xFFE0E7EB)

val ProfitGreen = Color(0xFF059669)
val ProfitGreenBg = Color(0xFFECFDF5)
val WarnAmber = Color(0xFFD97706)
val WarnAmberBg = Color(0xFFFFFBEB)
val DangerRed = Color(0xFFDC2626)
val DangerRedBg = Color(0xFFFEF2F2)
val InfoBlue = Color(0xFF0284C7)
val InfoBlueBg = Color(0xFFF0F9FF)

private val MedStockColorScheme = lightColorScheme(
    primary = TealPrimary,
    onPrimary = Color.White,
    primaryContainer = MintSurface,
    onPrimaryContainer = TealDark,
    secondary = InfoBlue,
    onSecondary = Color.White,
    secondaryContainer = InfoBlueBg,
    onSecondaryContainer = InkDark,
    tertiary = ProfitGreen,
    background = AppBg,
    onBackground = InkDark,
    surface = CardBg,
    onSurface = InkDark,
    surfaceVariant = Color(0xFFEDF2F4),
    onSurfaceVariant = InkMuted,
    outline = BorderLight,
    error = DangerRed,
    errorContainer = DangerRedBg
)

private val MedStockTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        color = InkDark
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        color = InkDark
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = InkDark
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = InkDark
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = InkMuted
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun MedStockTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MedStockColorScheme,
        typography = MedStockTypography,
        content = content
    )
}
