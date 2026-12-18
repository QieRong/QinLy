package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackCheckpointTest {

    @Test
    fun checkpointsEvery20SecondsWhilePlayingAndResetsOnExplicitPersist() {
        val tracker = PlaybackCheckpointTracker(intervalMs = 20_000L, minPositionDeltaMs = 1_500L)
        // 暂停态不触发
        assertFalse(tracker.shouldCheckpoint(isPlaying = false, trackId = "t1", positionMs = 0L, nowMs = 1_000L))
        // 首次记录基线不立即写盘
        assertFalse(tracker.shouldCheckpoint(isPlaying = true, trackId = "t1", positionMs = 500L, nowMs = 1_000L))
        // 19.9s 不触发
        assertFalse(tracker.shouldCheckpoint(isPlaying = true, trackId = "t1", positionMs = 20_400L, nowMs = 20_900L))
        // 满 20s 且位置变化足够：触发一次
        assertTrue(tracker.shouldCheckpoint(isPlaying = true, trackId = "t1", positionMs = 20_500L, nowMs = 21_000L))
        // 刚触发完 1s 后不重复触发
        assertFalse(tracker.shouldCheckpoint(isPlaying = true, trackId = "t1", positionMs = 21_500L, nowMs = 22_000L))
        // 外部常规 persist（如 seek）刷新计时器
        tracker.onPersisted("t1", 60_000L, nowMs = 30_000L)
        assertFalse(tracker.shouldCheckpoint(isPlaying = true, trackId = "t1", positionMs = 79_000L, nowMs = 49_000L))
        assertTrue(tracker.shouldCheckpoint(isPlaying = true, trackId = "t1", positionMs = 80_000L, nowMs = 50_000L))
    }

    @Test
    fun ignoresStalledPositionAndProtectsCrossTrackPositionReads() {
        val tracker = PlaybackCheckpointTracker(intervalMs = 20_000L, minPositionDeltaMs = 1_500L)
        tracker.onPersisted("t1", 10_000L, nowMs = 0L)
        // 缓冲卡住 25s 但位置只挪了 200ms：不刷盘
        assertFalse(tracker.shouldCheckpoint(isPlaying = true, trackId = "t1", positionMs = 10_200L, nowMs = 25_000L))
        // 换曲目后即使位置小于 1.5s 也允许落盘
        assertTrue(tracker.shouldCheckpoint(isPlaying = true, trackId = "t2", positionMs = 400L, nowMs = 25_100L))

        val pos = PlaybackPosition(trackId = "t2", positionMs = 45_000L, durationMs = 180_000L, canSeek = true)
        assertEquals(0.25f, pos.progressFor("t2"), 0.0001f)
        assertEquals(45_000L, pos.positionFor("t2"))
        // 切歌瞬间旧位置不会串到另一首
        assertEquals(0f, pos.progressFor("t1"), 0.0001f)
        assertEquals(0L, pos.positionFor("t1"))
    }
}
