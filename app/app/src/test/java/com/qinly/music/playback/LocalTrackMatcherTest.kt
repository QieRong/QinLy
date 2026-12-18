package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalTrackMatcherTest {

    private fun track(
        id: String,
        title: String,
        artist: String,
        durationMs: Long,
        source: TrackSource,
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        album = "",
        duration = "",
        durationMs = durationMs,
        source = source,
    )

    @Test
    fun matchesSameTitleArtistAndDurationWithinTolerance() {
        val local = listOf(
            track("101", "搁浅", "周杰伦", 238_000L, TrackSource.Local),
            track("102", "珊瑚海", "周杰伦 / 梁心颐", 254_000L, TrackSource.Local),
        )
        val online = listOf(
            track("kuwo:1", "搁浅", "周杰伦", 239_800L, TrackSource.Kuwo),
            track("kuwo:2", "珊瑚海", "周杰伦 & 梁心颐", 253_500L, TrackSource.Kuwo),
        )
        assertEquals(setOf("kuwo:1", "kuwo:2"), LocalTrackMatcher.matchOnlineIds(online, local))
    }

    @Test
    fun rejectsNonOriginalDurationMismatch() {
        val local = listOf(
            track("201", "搁浅", "周杰伦", 238_000L, TrackSource.Local), // 3:58 原版
            track("202", "稻香", "周杰伦", 223_000L, TrackSource.Local), // 3:43 原版
        )
        val online = listOf(
            track("kuwo:477717577", "搁浅", "周杰伦", 151_000L, TrackSource.Kuwo), // 2:31 非原版
            track("kuwo:351583919", "稻香", "周杰伦", 187_000L, TrackSource.Kuwo), // 3:07 非原版
        )
        assertTrue(LocalTrackMatcher.matchOnlineIds(online, local).isEmpty())
    }

    @Test
    fun rejectsZeroDurationOrDifferentArtist() {
        val local = listOf(
            track("301", "花海", "周杰伦", 264_000L, TrackSource.Local),
        )
        val online = listOf(
            track("kuwo:1", "花海", "周杰伦", 0L, TrackSource.Kuwo),
            track("kuwo:2", "花海", "翻唱歌手", 264_000L, TrackSource.Kuwo),
        )
        assertTrue(LocalTrackMatcher.matchOnlineIds(online, local).isEmpty())
        assertFalse(LocalTrackMatcher.isSameDuration(0L, 264_000L))
    }
}
