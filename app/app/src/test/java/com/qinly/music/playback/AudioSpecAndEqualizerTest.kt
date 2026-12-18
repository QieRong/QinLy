package com.qinly.music.playback

import com.qinly.music.data.AppPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * 覆盖 T32 真实音质规格、8 档 EQ 预设、对数频率插值与持久化编解码。
 */
class AudioSpecAndEqualizerTest {

    @Test
    fun audioSpecFormatsLosslessAndLossyAccuratelyWithoutFabricating() {
        val flacHiRes = AudioSpec(
            formatLabel = AudioSpec.formatLabelFromMime("audio/flac"),
            sampleRateHz = 96_000,
            bitDepth = AudioSpec.bitDepthFromPcmEncoding(21), // 24-bit
            bitrateBps = null,
        )
        assertEquals("FLAC · 96 kHz · 24-bit", flacHiRes.badgeText())
        assertTrue(flacHiRes.isHighRes)

        val mp3High = AudioSpec(
            formatLabel = AudioSpec.formatLabelFromMime("audio/mpeg"),
            sampleRateHz = 44_100,
            bitDepth = null,
            bitrateBps = 320_000,
        )
        assertEquals("MP3 · 44.1 kHz · 320 kbps", mp3High.badgeText())
        assertFalse(mp3High.isHighRes)

        val empty = AudioSpec()
        assertNull(empty.badgeText())
    }

    @Test
    fun eqPresetsProvideEightBuiltInProfilesAndInterpolateAcrossHardwareBands() {
        assertEquals(8, EqPreset.BUILT_IN.size)
        EqPreset.BUILT_IN.forEach { preset ->
            assertEquals(5, preset.gainsDb.size)
            preset.gainsDb.forEach { db ->
                assertTrue(db in EqualizerSettings.MIN_DB..EqualizerSettings.MAX_DB)
            }
        }

        // 5 段曲线插值映射到常见硬件中心频点并正确钳位
        val bands = listOf(6f, 0f, -3f, 3f, 12f)
        assertEquals(600.toShort(), EqualizerSettings.interpolateLevelMb(60, bands, -1500, 1500))
        assertEquals(1000.toShort(), EqualizerSettings.interpolateLevelMb(16000, bands, -1000, 1000))
        val mid = EqualizerSettings.interpolateLevelMb(1800, bands, -1500, 1500)
        assertTrue("中频插值应落在 -300..300 mB 之间", mid in -300..300)
    }

    @Test
    fun equalizerBandsEncodeDecodeIsLocaleSafe() {
        val prev = Locale.getDefault()
        try {
            // 德语区域小数点为逗号，验证 Locale.ROOT 保护避免把 5 段拆成 10 段。
            Locale.setDefault(Locale.GERMANY)
            val original = listOf(-1.5f, 2.5f, 4.0f, 2.0f, -1.0f)
            val encoded = AppPrefs.encodeBandsDb(original)
            assertEquals("-1.5,2.5,4.0,2.0,-1.0", encoded)
            val decoded = AppPrefs.parseBandsDb(encoded)
            assertNotNull(decoded)
            assertEquals(original, decoded)
        } finally {
            Locale.setDefault(prev)
        }
    }
}
