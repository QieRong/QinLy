package com.qinly.music.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeColorsTest {
    private val light = themeColors(LightPalette)
    private val dark = themeColors(DarkPalette)

    @Test
    fun selectionsResolveToCompleteThemesEvenWhenRapidlyReversed() {
        for (systemDark in listOf(false, true)) {
            val choices = listOf(ThemeMode.Light, ThemeMode.Dark, ThemeMode.System)
            repeat(10) { index ->
                val choice = choices[index % choices.size]
                val expected = when (choice) {
                    ThemeMode.Light -> LightPalette
                    ThemeMode.Dark -> DarkPalette
                    ThemeMode.System -> if (systemDark) DarkPalette else LightPalette
                }
                val scheme = if (choice.isDark(systemDark)) dark else light
                assertEquals(expected.background, scheme.background)
                assertEquals(expected.onBackground, scheme.onSurface)
                assertEquals(expected.onBackgroundMuted, scheme.onSurfaceVariant)
                assertEquals(expected.accent, scheme.primary)
                assertEquals(expected.onAccent, scheme.onPrimary)
            }
        }
    }

    @Test
    fun settingsAndPlaylistLabelsMeetContrastInBothThemes() {
        fun contrast(text: Color, card: Color): Float {
            val a = text.luminance()
            val b = card.luminance()
            return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
        }
        for (colors in listOf(light, dark)) {
            assertTrue(contrast(colors.onSurface, colors.surfaceContainerLow) >= 4.5f)
            assertTrue(contrast(colors.onSurfaceVariant, colors.surfaceContainerLow) >= 4.5f)
            assertTrue(contrast(colors.primary, colors.surfaceContainerLow) >= 3f)
            assertTrue(contrast(colors.onSurface, colors.primaryContainer) >= 4.5f)
            assertTrue(contrast(colors.primary, colors.primaryContainer) >= 3f)
            assertTrue(contrast(colors.onPrimary, colors.primary) >= 4.5f)
            assertTrue(contrast(colors.onSurfaceVariant, colors.background) >= 4.5f)
            assertTrue(contrast(colors.onSurface, colors.surfaceContainerLowest) >= 4.5f)
        }
    }
}
