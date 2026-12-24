package com.hui.searchassistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// 与桌面版 style.css 的配色一致
val Bg = Color(0xFF0F1115)
val Panel = Color(0xFF161A22)
val Panel2 = Color(0xFF1C212B)
val Border = Color(0xFF2A3140)
val Text = Color(0xFFE6E9EF)
val Muted = Color(0xFF8B93A7)
val Accent = Color(0xFF4ADE80)
val Danger = Color(0xFFF87171)
val Warn = Color(0xFFFBBF24)

private val AppTypography = Typography(
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontSize = 11.sp)
)

private val AppColors = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF052E16),
    secondary = Color(0xFF93C5FD),
    background = Bg,
    onBackground = Text,
    surface = Panel,
    onSurface = Text,
    surfaceVariant = Panel2,
    onSurfaceVariant = Muted,
    surfaceContainer = Panel,
    surfaceContainerHigh = Panel2,
    surfaceContainerLow = Bg,
    outline = Border,
    outlineVariant = Border,
    error = Danger,
    secondaryContainer = Panel2,
    onSecondaryContainer = Text,
    primaryContainer = Color(0xFF10361F),
    onPrimaryContainer = Accent
)

@Composable
fun HuiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AppColors, typography = AppTypography, content = content)
}
