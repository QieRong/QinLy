package com.qinly.music.playback

import com.qinly.music.data.LxSourceEntry
import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSourceOrderingAndFallbackTest {

    @Test
    fun orderedDisplayCodesAlwaysFollowAlphabeticalOrder() {
        val ordered = MusicSourceSelection.orderedDisplayCodes(listOf("mg", "tx", "kg", "wy", "kw"))
        assertEquals(listOf("A", "B", "C", "E", "F"), ordered)
    }

    @Test
    fun externalSourceDoesNotUnlockBuiltinChannelsInPublicBuild() {
        val lx = LxSourceEntry(
            id = "lx_1",
            name = "TestLx",
            platforms = listOf("kw", "wy", "tx", "kg", "mg"),
        )
        val selection = MusicSourceSelection(
            lxSources = listOf(lx),
            activeLxSourceId = lx.id,
        )
        assertTrue(selection.visibleCatalogChannels.isEmpty())
        assertTrue(selection.activeSearchSources.isEmpty())
    }

    @Test
    fun orderDownloadChannelsPrioritizesCurrentCustomSourceFirst() {
        val customA = MusicSourceConfig(
            id = "my_v1_a", name = "MyV1A", origin = "https://music-a.example.com",
            searchPath = "/search", playPath = "/play", downloadPath = "/dl", recordingPath = null,
        )
        val customB = MusicSourceConfig(
            id = "my_v1_b", name = "MyV1B", origin = "https://music-b.example.com",
            searchPath = "/search", playPath = "/play", downloadPath = "/dl", recordingPath = null,
        )
        val selection = MusicSourceSelection(configs = listOf(customA, customB))
        val currentTrack = Track(
            id = customB.trackId("track1")!!,
            title = "晴天", artist = "周杰伦", album = "叶惠美", duration = "4:29",
            durationMs = 269_000L, source = TrackSource.Imported, downloadable = true,
        )
        val choices = OnlineMusicSources.orderDownloadChannels(selection, currentTrack)
        val ids = choices.map { it.source.id }
        assertEquals(listOf(customB.id, customA.id), ids)
        assertTrue(choices.first().isCurrentSource)
    }

    @Test
    fun pickBestSameTrackRejectsLiveDjAndDurationMismatch() {
        val target = Track(
            id = "kg:1", title = "晴天", artist = "周杰伦", album = "叶惠美",
            duration = "4:29", durationMs = 269_000L, source = TrackSource.Imported,
        )
        val live = Track(
            id = "kw:1", title = "晴天 (Live)", artist = "周杰伦", album = "演唱会",
            duration = "4:30", durationMs = 270_000L, source = TrackSource.Kuwo,
        )
        val dj = Track(
            id = "kw:2", title = "晴天 (DJ版)", artist = "周杰伦", album = "",
            duration = "4:29", durationMs = 269_000L, source = TrackSource.Kuwo,
        )
        val wrongDuration = Track(
            id = "kw:3", title = "晴天", artist = "周杰伦", album = "",
            duration = "3:50", durationMs = 230_000L, source = TrackSource.Kuwo,
        )
        val exact = Track(
            id = "kw:4", title = "晴天", artist = "周杰伦", album = "叶惠美",
            duration = "4:29", durationMs = 269_500L, source = TrackSource.Kuwo,
        )
        assertNull(OnlineMusicSources.pickBestSameTrack(target, listOf(live, dj, wrongDuration)))
        val matched = OnlineMusicSources.pickBestSameTrack(target, listOf(live, dj, wrongDuration, exact))
        assertNotNull(matched)
        assertEquals("kw:4", matched!!.id)
    }

    @Test
    fun miguDurationParserHandlesSecondsMillisAndFormattedText() {
        assertEquals(269L, NativeCatalogs.parseDurationSeconds(269))
        assertEquals(269L, NativeCatalogs.parseDurationSeconds(269_000L))
        assertEquals(269L, NativeCatalogs.parseDurationSeconds("04:29"))
        assertEquals(3665L, NativeCatalogs.parseDurationSeconds("1:01:05"))
        assertNull(NativeCatalogs.parseDurationSeconds(0))
        assertNull(NativeCatalogs.parseDurationSeconds(""))
    }
}
