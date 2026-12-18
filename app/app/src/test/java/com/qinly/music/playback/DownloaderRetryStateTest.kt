package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 覆盖 P5 失败态状态、LINK_UNAVAILABLE 事件与重试请求保存。
 */
class DownloaderRetryStateTest {

    @Test
    fun failMarksRetryableAndEmitsFailedEventWithOriginalRequest() = runBlocking {
        val track = Track(
            id = "kuwo:999001",
            title = "花海",
            artist = "周杰伦",
            album = "魔杰座",
            duration = "4:24",
            durationMs = 264_000L,
            source = TrackSource.Kuwo,
        )
        var captured: Downloader.Event? = null
        val collector = launch {
            captured = Downloader.events.first()
        }
        // 让 collector 订阅就绪后再发事件
        kotlinx.coroutines.yield()

        Downloader.fail(track, Downloader.LINK_UNAVAILABLE, downloadFrom = track, quality = Quality.HIGH)
        collector.join()

        val state = Downloader.stateOf(track.id)
        assertNotNull(state)
        assertEquals(Downloader.Phase.Failed, state!!.phase)
        assertEquals(Downloader.LINK_UNAVAILABLE, state.message)
        assertTrue(state.retryable)
        assertTrue(Downloader.hasRetryRequest(track.id))

        val failedEvent = captured as Downloader.Event.Failed
        assertEquals(track.id, failedEvent.track.id)
        assertEquals(Downloader.LINK_UNAVAILABLE, failedEvent.message)
        assertEquals(Quality.HIGH, failedEvent.quality)

        Downloader.clearFinished()
    }
}
