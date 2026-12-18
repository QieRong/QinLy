package com.qinly.music.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 两套色板。
 * 浅色采用温润护眼暖纸基调（#EAE6DD 底 + #F3F0EA 柔亮卡片），降低高亮屏长时间阅读的刺眼感，
 * 正文（13.4:1）、弱文字（5.73:1）与强调色（5.02:1）均稳过 WCAG 4.5:1。
 * 深色取近黑底 + 提亮的青绿。所有页面统一从这里取色，不写死色值。
 */
data class Palette(
    val background: Color,
    val surface: Color,
    val onBackground: Color,
    val onBackgroundMuted: Color,
    val divider: Color,
    val accent: Color,
    val onAccent: Color,
    val isDark: Boolean,
)

val LightPalette = Palette(
    background = Color(0xFFEAE6DD),
    surface = Color(0xFFF3F0EA),
    onBackground = Color(0xFF1E1D1A),
    onBackgroundMuted = Color(0xFF5C574D),
    divider = Color(0xFFD6D0C3),
    accent = Color(0xFF1E6B52),
    onAccent = Color(0xFFF4F1EB),
    isDark = false,
)

val DarkPalette = Palette(
    background = Color(0xFF141319),
    surface = Color(0xFF1A1921),
    onBackground = Color(0xFFF4F2F8),
    onBackgroundMuted = Color(0xFF93909E),
    divider = Color(0xFF2B2A35),
    accent = Color(0xFF3E9B7A),
    onAccent = Color(0xFF0E0E12),
    isDark = true,
)
