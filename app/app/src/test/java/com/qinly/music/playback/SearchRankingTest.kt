package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankingTest {

    private fun hit(
        id: String,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 230_000L,
        plays: Long = 10_000L,
        original: Boolean? = null,
    ) = SearchHit(
        track = Track(
            id = id,
            title = title,
            artist = artist,
            album = album,
            duration = "3:50",
            durationMs = durationMs,
            source = TrackSource.Kuwo,
        ),
        plays = plays,
        original = original,
    )

    @Test
    fun ranksOriginalAheadOfBootlegAndShortClip() {
        val ranked = SearchRanking.rank(
            listOf(
                hit("1", "Waiting For Love (DJ Bootleg)", "Avicii", durationMs = 240_000L, plays = 90_000L),
                hit("2", "Waiting For Love", "Avicii", durationMs = 30_000L, plays = 80_000L),
                hit("3", "Waiting For Love", "Avicii", "Stories", durationMs = 230_000L, plays = 50_000L, original = true),
            ),
            query = "Avicii Waiting For Love",
        )
        assertEquals("3", ranked.first().id)
    }

    @Test
    fun ranksCrossFieldOriginalAheadOfFcNoiseStorytellingAndDjCandy() {
        val ranked = SearchRanking.rank(
            listOf(
                hit("fc", "任天堂FC游戏《坦克大战》背景音", "电脑音乐迷制作", durationMs = 111_000L, plays = 50_000L),
                hit("dj", "任天堂流泪 (DJCandy 版)", "声音恋人", "嗨歌合集", durationMs = 353_000L, plays = 80_000L),
                hit("kazoo", "【搬运】【卡祖笛】《任天堂》", "演奏曲", durationMs = 153_000L, plays = 40_000L),
                hit("long", "FC 任天堂红白游戏机背景音乐合集", "王先生", "FC 红白传说", durationMs = 2_880_000L, plays = 60_000L),
                hit("story", "二十六 任天堂公司", "小酷说书", "穿越之弄潮者", durationMs = 367_000L, plays = 30_000L),
                hit("orig", "任天堂流泪", "G.E.M.邓紫棋", "启示录", durationMs = 213_000L, plays = 20_000L),
            ),
            query = "任天堂 邓紫棋",
        )
        assertEquals("原唱应稳居第一", "orig", ranked.first().id)
        assertTrue(
            "48分钟游戏合集应排在末尾区域",
            ranked.indexOfFirst { it.id == "long" } >= ranked.size - 2,
        )
        assertTrue(
            "原唱应远高于 DJCandy 版",
            ranked.indexOfFirst { it.id == "orig" } < ranked.indexOfFirst { it.id == "dj" },
        )
    }

    @Test
    fun multiWordEnglishTitleAndAdjacentWordAreNotPenalized() {
        val ranked = SearchRanking.rank(
            listOf(
                hit("noise", "Waiting For Love (DJCandy 版)", "Unknown", durationMs = 230_000L),
                hit("orig", "Waiting For Love", "Avicii", durationMs = 230_000L),
            ),
            query = "Waiting For Love",
        )
        assertEquals("orig", ranked.first().id)

        // Adjacent 含子串 dj 但不是 DJ 变体，不应被误降权
        val adjRanked = SearchRanking.rank(
            listOf(
                hit("dj", "Adjacent (DJ 版)", "Band", durationMs = 210_000L),
                hit("clean", "Adjacent", "Band", durationMs = 210_000L),
            ),
            query = "Adjacent",
        )
        assertEquals("clean", adjRanked.first().id)
    }

    @Test
    fun recallQueryBuilderAndStrongMatchDetectorWorkForCompoundQueries() {
        assertEquals(listOf("邓紫棋 任天堂", "邓紫棋"), SearchRanking.buildRecallQueries("任天堂 邓紫棋"))
        assertTrue(SearchRanking.buildRecallQueries("花海").isEmpty())

        val noiseOnly = listOf(
            hit("fc", "任天堂FC游戏《坦克大战》", "电脑音乐迷制作"),
            hit("story", "二十六 任天堂公司", "小酷说书"),
        )
        assertFalse(SearchRanking.hasStrongMultiTokenMatch(noiseOnly, "任天堂 邓紫棋"))

        val withOrig = noiseOnly + listOf(
            hit("o1", "任天堂流泪", "G.E.M.邓紫棋"),
            hit("o2", "任天堂流泪 (Live)", "G.E.M.邓紫棋"),
            hit("o3", "任天堂流泪", "邓紫棋"),
        )
        assertTrue(SearchRanking.hasStrongMultiTokenMatch(withOrig, "任天堂 邓紫棋"))
    }

    @Test
    fun appendDeduplicatesByIdAndRecordingSignature() {
        val page1 = listOf(
            hit("a", "花海", "周杰伦", "魔杰座", 264_000L).track,
        )
        val page2 = listOf(
            hit("a", "花海", "周杰伦", "魔杰座", 264_000L).track,
            hit("b", "花海", "周杰伦", "魔杰座", 264_000L).track, // 同歌名/歌手/时长视为重复录音
            hit("c", "花海 (Live)", "周杰伦", "演唱会", 280_000L).track,
        )
        val merged = SearchRanking.append(page1, page2)
        assertEquals(listOf("a", "c"), merged.map(Track::id))
    }

    @Test fun karaokeAndKtvRankAfterTheOriginal() {
        for (version in listOf("KTV", "Karaoke")) {
            val ranked = SearchRanking.rank(listOf(
                hit("alternate", "星空 ($version)", "甲"),
                hit("original", "星空", "甲"),
            ), "星空")
            assertEquals("original", ranked.first().id)
            assertTrue(ranked.any { it.id == "alternate" })
        }
    }
}
