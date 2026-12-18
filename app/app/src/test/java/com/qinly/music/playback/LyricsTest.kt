package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class LyricsTest {

    @Test
    fun bilingualLrcRoundTripPreservesTranslationsAcrossLocales() {
        val prev = Locale.getDefault()
        try {
            // 模拟阿拉伯数字区域，确保 Locale.ROOT 保护生效，时间戳不被写成非 ASCII 数字。
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            val original = listOf(
                LyricLine(12_340L, listOf("Monday left me broken", "星期一让我心碎")),
                LyricLine(25_080L, listOf("Tuesday I was through with hoping", "星期二我不再期盼")),
            )
            val encoded = Lyrics.formatTimedLrc(original)
            assertTrue(encoded.contains("[00:12.34]Monday left me broken"))
            assertTrue(encoded.contains("[00:12.34]星期一让我心碎"))

            val decoded = Lyrics.parseLrc(encoded)
            assertEquals(2, decoded.size)
            assertEquals(listOf("Monday left me broken", "星期一让我心碎"), decoded[0].texts)
            assertEquals(listOf("Tuesday I was through with hoping", "星期二我不再期盼"), decoded[1].texts)
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun mergeTranslatedLrcAlignsExactAndNearTimestamps() {
        val primary = """
            [00:10.00]Hello world
            [00:20.50]Second line
            [00:30.00]Untranslated line
        """.trimIndent()
        val translated = """
            [00:10.00]你好世界
            [00:20.54]第二行译文
        """.trimIndent()

        val merged = OnlineLyrics.mergeTranslatedLrc(primary, translated)
        val parsed = Lyrics.parseLrc(merged)

        assertEquals(3, parsed.size)
        assertEquals(listOf("Hello world", "你好世界"), parsed[0].texts)
        assertEquals(listOf("Second line", "第二行译文"), parsed[1].texts)
        assertEquals(listOf("Untranslated line"), parsed[2].texts)
    }

    @Test
    fun indexAtHandlesBoundaries() {
        val lines = listOf(
            LyricLine(5_000L, listOf("A")),
            LyricLine(10_000L, listOf("B")),
            LyricLine(18_000L, listOf("C")),
        )
        assertEquals(-1, Lyrics.indexAt(lines, 0L))
        assertEquals(-1, Lyrics.indexAt(lines, 4_999L))
        assertEquals(0, Lyrics.indexAt(lines, 5_000L))
        assertEquals(1, Lyrics.indexAt(lines, 14_000L))
        assertEquals(2, Lyrics.indexAt(lines, 99_000L))
    }

    @Test
    fun lyricVersionRejectsMismatchedLiveAndRemix() {
        val studio = LyricVersion("刚好遇见你", "李玉刚", "刚好遇见你")
        // LRC 元标签 [ti:] 标注 Live 时应拦截
        assertTrue(studio.hasLyricsConflict("[ti:刚好遇见你 (Live)]\n[00:01.00]我们哭了", listOf("我们哭了")))
        // 首行带歌手署名标注 DJ Remix 时应拦截
        assertTrue(
            studio.hasLyricsConflict(
                "[00:01.00]刚好遇见你 (DJ Remix) - 李玉刚",
                listOf("刚好遇见你 (DJ Remix) - 李玉刚"),
            )
        )
        // 普通正文行不应被误判冲突
        assertFalse(studio.hasLyricsConflict("[00:01.00]我们哭了 我们笑着", listOf("我们哭了 我们笑着")))

        val liveTrack = LyricVersion("刚好遇见你 (Live)", "李玉刚", "演唱会")
        assertFalse(liveTrack.hasLyricsConflict("[ti:刚好遇见你 (Live)]\n[00:01.00]我们哭了", listOf("我们哭了")))
    }

    @Test
    fun attachAuxTracksAndEncodeTracksPreserveRomajiAndTranslation() {
        val primary = """
            [00:15.11]白昼夢 繋いでいて
            [00:18.83]優しいの 冷たいの
        """.trimIndent()
        val romaji = """
            [00:15.11]ha ku chu u mu tsu na i de i te
            [00:18.86]ya sa shi i no tsu me ta i no
        """.trimIndent()
        val translation = """
            [00:15.11]紧系着白日梦境
            [00:18.83]温柔的 冰冷的
        """.trimIndent()

        val encoded = Lyrics.encodeTracks(primary, romaji, translation)
        val parsed = Lyrics.fromEmbedded(encoded)
        assertEquals(2, parsed.timed.size)
        assertTrue(Lyrics.hasRomaji(parsed.timed))
        assertTrue(Lyrics.hasTranslation(parsed.timed))
        assertEquals("白昼夢 繋いでいて", parsed.timed[0].primaryText)
        assertEquals("ha ku chu u mu tsu na i de i te", parsed.timed[0].romaji)
        assertEquals("紧系着白日梦境", parsed.timed[0].effectiveTranslation)
        assertEquals("ya sa shi i no tsu me ta i no", parsed.timed[1].romaji)
        assertEquals("温柔的 冰冷的", parsed.timed[1].effectiveTranslation)

        // 写回标准 ID3 时不得泄露内部分隔标记
        val stdLrc = Lyrics.formatTimedLrc(parsed.timed)
        assertFalse(stdLrc.contains("[x-qinly-"))
        assertTrue(stdLrc.contains("紧系着白日梦境"))
    }

    @Test
    fun mergeAuxFromEnrichesEmbeddedCantoneseLyricsWithJyutpingAcrossOffset() {
        // 模拟本地内嵌粤语歌词比在线时间轴整体早 800ms
        val embedded = listOf(
            LyricLine(6_590L, listOf("你近来又再有空")),
            LyricLine(10_230L, listOf("我在防备别发功")),
            LyricLine(14_100L, listOf("能勉强戒绝心痛")),
        )
        val online = listOf(
            LyricLine(7_390L, listOf("你近来又再有空"), romaji = "nei gan loi yao zoi yao hong"),
            LyricLine(11_030L, listOf("我在防备别发功"), romaji = "o zoi fong bei bi fa gong"),
            LyricLine(14_900L, listOf("能勉强戒绝心痛"), romaji = "nang min koeng gaai zyut sam tung"),
        )
        val enriched = Lyrics.mergeAuxFrom(embedded, online)
        assertTrue(Lyrics.hasRomaji(enriched))
        assertEquals("nei gan loi yao zoi yao hong", enriched[0].romaji)
        assertEquals("o zoi fong bei bi fa gong", enriched[1].romaji)
        // 原文时间轴保持本地精准值不被篡改
        assertEquals(6_590L, enriched[0].timeMs)
    }

    @Test
    fun mergeAuxFromAddsRomajiToEmbeddedBilingualJapaneseTrackWithoutOverwritingTranslation() {
        // 模拟本地已内嵌日中双语（如《地球儀 - Spinning Globe》），但缺失罗马音
        val embedded = listOf(
            LyricLine(16_540L, listOf("僕が生まれた日の空は", "我出生那天的天空")),
            LyricLine(23_720L, listOf("高く遠く晴れ渡っていた", "高旷幽远 万里无云")),
            LyricLine(31_890L, listOf("行っておいでと背中を撫でる", "那一天我听见有声音抚过后背")),
        )
        val online = listOf(
            LyricLine(16_600L, listOf("僕が生まれた日の空は"), romaji = "bo ku ga u ma re ta hi no so ra wa", translation = "在线另一版译文"),
            LyricLine(23_780L, listOf("高く遠く晴れ渡っていた"), romaji = "ta ka ku to o ku ha re wa ta tte i ta", translation = "在线另一版译文2"),
            LyricLine(31_950L, listOf("行っておいでと背中を撫でる"), romaji = "i tte o i de to se na ka wo na de ru", translation = "在线另一版译文3"),
        )
        val enriched = Lyrics.mergeAuxFrom(embedded, online)
        assertTrue(Lyrics.hasRomaji(enriched))
        assertTrue(Lyrics.hasTranslation(enriched))
        assertEquals("bo ku ga u ma re ta hi no so ra wa", enriched[0].romaji)
        // 原文件内嵌译文必须完整保留，不被在线译文覆盖
        assertEquals("我出生那天的天空", enriched[0].effectiveTranslation)
    }
}
