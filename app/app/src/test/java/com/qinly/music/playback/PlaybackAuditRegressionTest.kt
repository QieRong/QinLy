package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackAuditRegressionTest {

    @Test
    fun offlineModeBlocksRemoteArtworkFetchUnlessCached() {
        assertFalse(shouldFetchRemoteArtwork(cachedHit = false, offlineOnly = true))
        assertFalse(shouldFetchRemoteArtwork(cachedHit = true, offlineOnly = true))
        assertFalse(shouldFetchRemoteArtwork(cachedHit = true, offlineOnly = false))
        assertTrue(shouldFetchRemoteArtwork(cachedHit = false, offlineOnly = false))
    }

    @Test
    fun effectiveResumePositionPrefersLiveTrackPositionOverStaleStatePosition() {
        // 常规播放中低频 state.positionMs 仍停在 0，但高频 livePosition 已推进至 92_400ms
        val live = PlaybackPosition(trackId = "track-1", positionMs = 92_400L, durationMs = 240_000L, canSeek = true)
        assertEquals(
            92_400L,
            PlaybackSessionHelper.effectiveResumePositionMs(
                currentTrackId = "track-1",
                statePositionMs = 0L,
                livePosition = live,
            ),
        )

        // 若高频快照属于上一首曲目，回退至当前曲目主状态位置
        assertEquals(
            15_000L,
            PlaybackSessionHelper.effectiveResumePositionMs(
                currentTrackId = "track-2",
                statePositionMs = 15_000L,
                livePosition = live,
            ),
        )

        // 异常负值统一归零
        assertEquals(
            0L,
            PlaybackSessionHelper.effectiveResumePositionMs(
                currentTrackId = "track-1",
                statePositionMs = -500L,
                livePosition = PlaybackPosition(trackId = "track-1", positionMs = -100L),
            ),
        )
    }
}
