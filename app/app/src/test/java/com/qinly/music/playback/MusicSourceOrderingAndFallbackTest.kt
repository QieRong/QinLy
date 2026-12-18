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
    fun externalSourceDoesNotUnlockExtraBuiltinsAndDefaultChannelsCanBeToggledOff() {
        val lx = LxSourceEntry(
            id = "lx_1",
            name = "TestLx",
            platforms = listOf("kw", "wy", "tx", "kg", "mg"),
        )
        val selection = MusicSourceSelection(
            enabledBuiltins = setOf(MusicSourceSelection.KUWO.id),
            lxSources = listOf(lx),
            activeLxSourceId = lx.id,
            disabledUnlockedBuiltins = setOf(MusicSourceSelection.KUGOU.id),
        )
        // 默认通道固定仅保留 A~D，不再因外部音源自动解锁 E/F
        assertFalse(selection.visibleCatalogChannels.any { it.id == MusicSourceSelection.QQ.id })
        assertFalse(selection.visibleCatalogChannels.any { it.id == MusicSourceSelection.MIGU.id })
        assertFalse(selection.activeSearchSources.any { it.id == MusicSourceSelection.QQ.id })
        assertFalse(selection.activeSearchSources.any { it.id == MusicSourceSelection.MIGU.id })
        // 外部源支持的默认通道 C 被手动关闭后不再出现在搜索页，B 仍开启
        assertTrue(selection.isChannelEnabled(MusicSourceSelection.NET_EASE))
        assertFalse(selection.isChannelEnabled(MusicSourceSelection.KUGOU))
        assertTrue(selection.activeSearchSources.any { it.id == MusicSourceSelection.NET_EASE.id })
        assertFalse(selection.activeSearchSources.any { it.id == MusicSourceSelection.KUGOU.id })
    }

    @Test
    fun orderDownloadChannelsPrioritizesCurrentThenLxThenCustomThenBuiltins() {
        val lx = LxSourceEntry(id = "lx_1", name = "LxOne", platforms = listOf("wy", "tx"))
        val customV1 = MusicSourceConfig(
            id = "my_v1", name = "MyV1", origin = "https://music.example.com",
            searchPath = "/search", playPath = "/play", downloadPath = "/dl", recordingPath = null,
        )
        val selection = MusicSourceSelection(
            configs = listOf(customV1),
            enabledBuiltins = setOf(MusicSourceSelection.KUWO.id, MusicSourceSelection.KUGOU.id),
            lxSources = listOf(lx),
            activeLxSourceId = lx.id,
        )
        val currentTrack = Track(
            id = MusicSourceSelection.KUGOU.trackId("hash1")!!,
            title = "晴天", artist = "周杰伦", album = "叶惠美", duration = "4:29",
            durationMs = 269_000L, source = TrackSource.Imported, downloadable = true,
        )
        val choices = OnlineMusicSources.orderDownloadChannels(selection, currentTrack)
        val ids = choices.map { it.source.id }
        assertEquals(MusicSourceSelection.KUGOU.id, ids.first())
        assertTrue(choices.first().isCurrentSource)
        // 紧随其后是外部音源支持的默认通道 B(wy)，再是自定义 v1，最后是其余自带 A(kw)（不再解锁 E）
        assertEquals(
            listOf(
                MusicSourceSelection.KUGOU.id,
                MusicSourceSelection.NET_EASE.id,
                customV1.id,
                MusicSourceSelection.KUWO.id,
            ),
            ids,
        )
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
