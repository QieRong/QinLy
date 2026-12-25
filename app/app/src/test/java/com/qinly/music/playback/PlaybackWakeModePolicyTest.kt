package com.qinly.music.playback

import androidx.media3.common.C
import com.qinly.music.data.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackWakeModePolicyTest {

    @Test
    fun networkStreamUsesWakeModeNetworkAndLocalMediaStaysLocal() {
        assertEquals(
            C.WAKE_MODE_NETWORK,
            PlaybackWakeModePolicy.resolveWakeMode(
                resolvedUri = "https://cdn.example.com/audio/song.mp3",
                trackSource = TrackSource.Kuwo,
                activePlayback = true,
            ),
        )
        assertEquals(
            C.WAKE_MODE_NETWORK,
            PlaybackWakeModePolicy.resolveWakeMode(
                resolvedUri = "HTTP://stream.example.com/live.flac",
                trackSource = TrackSource.Imported,
                activePlayback = true,
            ),
        )
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackWakeModePolicy.resolveWakeMode(
                resolvedUri = "content://media/external/audio/media/42",
                trackSource = TrackSource.Local,
                activePlayback = true,
            ),
        )
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackWakeModePolicy.resolveWakeMode(
                resolvedUri = "file:///storage/emulated/0/Music/track.flac",
                trackSource = TrackSource.Local,
                activePlayback = true,
            ),
        )
    }

    @Test
    fun onlineTrackResolvedToDownloadedLocalFileFallsBackToLocalWakeMode() {
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackWakeModePolicy.resolveWakeMode(
                resolvedUri = "content://media/external/audio/media/99",
                trackSource = TrackSource.Kuwo,
                activePlayback = true,
            ),
        )
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackWakeModePolicy.resolveWakeMode(
                resolvedUri = "/storage/emulated/0/Music/Qinly/downloaded.mp3",
                trackSource = TrackSource.Imported,
                activePlayback = true,
            ),
        )
    }

    @Test
    fun resolvingOnlineTrackUsesNetworkUntilResolvedAndInactiveStatesAlwaysReleaseToLocal() {
        // 异步取链中（resolvedUri 尚未就绪）的在线曲目主动切入 WAKE_MODE_NETWORK 防息屏断网
        assertEquals(
            C.WAKE_MODE_NETWORK,
            PlaybackWakeModePolicy.resolveWakeMode(
                resolvedUri = null,
                trackSource = TrackSource.Kuwo,
                activePlayback = true,
            ),
        )
        // 暂停、断点未播恢复、播完结束、终态出错或释放时一律回落 WAKE_MODE_LOCAL
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackWakeModePolicy.resolveWakeMode(
                resolvedUri = "https://cdn.example.com/audio/song.mp3",
                trackSource = TrackSource.Kuwo,
                activePlayback = false,
            ),
        )
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackWakeModePolicy.resolveWakeMode(
                resolvedUri = null,
                trackSource = TrackSource.Imported,
                activePlayback = false,
            ),
        )
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackWakeModePolicy.resolveWakeMode(
                resolvedUri = null,
                trackSource = null,
                activePlayback = true,
            ),
        )
        assertTrue(PlaybackWakeModePolicy.isNetworkUri("https://example.org/a.m4a"))
        assertFalse(PlaybackWakeModePolicy.isNetworkUri("content://media/1"))
        assertTrue(PlaybackWakeModePolicy.isLocalUri("android.resource://com.qinly.music/raw/1"))
    }
}
