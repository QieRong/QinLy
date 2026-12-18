package com.qinly.music

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.EnStrings
import com.qinly.music.i18n.EsStrings
import com.qinly.music.i18n.JaStrings
import com.qinly.music.i18n.KoStrings
import com.qinly.music.i18n.ZhHantStrings
import com.qinly.music.i18n.ZhStrings
import com.qinly.music.ui.theme.ArtworkAura
import com.qinly.music.ui.theme.DarkPalette
import com.qinly.music.ui.theme.LightPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * T31 核心回归测试：多语言解析与兼容、护眼浅色对比度红线（≥ 4.5:1）及封面氛围色钳位。
 */
class AppLanguageAndPaletteTest {

    private fun contrastRatio(fg: Color, bg: Color): Float {
        val l1 = maxOf(fg.luminance(), bg.luminance())
        val l2 = minOf(fg.luminance(), bg.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }

    @Test
    fun language_resolvesAllSupportedAndLegacyCodes() {
        assertEquals(ZhStrings, AppLanguage.stringsFor("zh"))
        assertEquals(ZhHantStrings, AppLanguage.stringsFor("zh-TW"))
        assertEquals(EnStrings, AppLanguage.stringsFor("en"))
        assertEquals(JaStrings, AppLanguage.stringsFor("ja"))
        assertEquals(KoStrings, AppLanguage.stringsFor("ko"))
        assertEquals(EsStrings, AppLanguage.stringsFor("es"))
        // 未知值安全回退至简体中文（兼容旧版默认）
        assertEquals(ZhStrings, AppLanguage.stringsFor(null))
        assertEquals(ZhStrings, AppLanguage.stringsFor("unknown"))
    }

    @Test
    fun language_systemLocaleMappingAndSimplifiedLyricFlag() {
        assertEquals(AppLanguage.ZhHans, AppLanguage.resolve("system", Locale.SIMPLIFIED_CHINESE))
        assertEquals(AppLanguage.ZhHant, AppLanguage.resolve("system", Locale.TRADITIONAL_CHINESE))
        assertEquals(AppLanguage.Ja, AppLanguage.resolve("system", Locale.JAPANESE))
        assertEquals(AppLanguage.Ko, AppLanguage.resolve("system", Locale.KOREAN))
        assertEquals(AppLanguage.Es, AppLanguage.resolve("system", Locale.forLanguageTag("es-ES")))
        assertEquals(AppLanguage.En, AppLanguage.resolve("system", Locale.GERMAN))

        assertTrue(AppLanguage.isChinese("zh"))
        assertTrue(AppLanguage.isChinese("zh-TW"))
        assertFalse(AppLanguage.isChinese("ja"))

        assertTrue(AppLanguage.preferSimplifiedLyrics("zh"))
        assertFalse(AppLanguage.preferSimplifiedLyrics("zh-TW"))
    }

    @Test
    fun lightAndDarkPalettes_meetWcagContrastAndEyeCareCeiling() {
        // 护眼浅色背景亮度应低于旧纯米白（#F7F6F3 luminance ≈ 0.92），杜绝刺眼纯白
        assertTrue(LightPalette.background.luminance() < 0.85f)
        assertTrue(contrastRatio(LightPalette.onBackground, LightPalette.background) >= 4.5f)
        assertTrue(contrastRatio(LightPalette.onBackgroundMuted, LightPalette.background) >= 4.5f)
        assertTrue(contrastRatio(LightPalette.accent, LightPalette.background) >= 4.5f)
        assertTrue(contrastRatio(LightPalette.accent, LightPalette.surface) >= 4.5f)
        assertTrue(contrastRatio(LightPalette.onAccent, LightPalette.accent) >= 4.5f)

        assertTrue(contrastRatio(DarkPalette.onBackground, DarkPalette.background) >= 4.5f)
        assertTrue(contrastRatio(DarkPalette.onBackgroundMuted, DarkPalette.background) >= 4.5f)
        assertTrue(contrastRatio(DarkPalette.accent, DarkPalette.background) >= 4.5f)
    }

    @Test
    fun artworkAura_clampsExtremeColorsSafelyForBothThemes() {
        val pixels = IntArray(16) { 0xFFFF2200.toInt() }
        val dominant = ArtworkAura.dominantRgb(pixels)
        assertNotNull(dominant)

        val lightAura = ArtworkAura.clampForTheme(dominant!!, isDark = false)
        val hsvLight = FloatArray(3)
        ArtworkAura.rgbToHsv((lightAura.red * 255).toInt(), (lightAura.green * 255).toInt(), (lightAura.blue * 255).toInt(), hsvLight)
        assertTrue("浅色氛围饱和度受控", hsvLight[1] in 0.14f..0.42f)
        assertTrue("浅色氛围明度不脏灰", hsvLight[2] in 0.60f..0.85f)

        val darkAura = ArtworkAura.clampForTheme(dominant, isDark = true)
        val hsvDark = FloatArray(3)
        ArtworkAura.rgbToHsv((darkAura.red * 255).toInt(), (darkAura.green * 255).toInt(), (darkAura.blue * 255).toInt(), hsvDark)
        assertTrue("深色氛围饱和度克制", hsvDark[1] in 0.22f..0.60f)
        assertTrue("深色氛围明度不刺眼", hsvDark[2] in 0.26f..0.56f)
    }
}
