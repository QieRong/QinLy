package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackMetadataSyncTest {

    @Test
    fun syncQueueMetadataUpdatesLocalAlbumAndKeepsOrderAndOnlineTracks() {
        val localOld = Track(
            id = "local:10",
            title = "夜曲",
            artist = "周杰伦",
            album = "旧专辑",
            duration = "03:46",
            uri = "content://media/external/audio/media/10",
            source = TrackSource.Local,
            durationMs = 226_000L,
            dateAdded = 100L,
        )
        val online = Track(
            id = "kw:99",
            title = "晴天",
            artist = "周杰伦",
            album = "叶惠美",
            duration = "04:29",
            source = TrackSource.Kuwo,
            durationMs = 269_000L,
        )
        val localByUri = Track(
            id = "local:legacy",
            title = "七里香",
            artist = "周杰伦",
            album = "旧名",
            duration = "04:59",
            uri = "content://media/external/audio/media/20",
            source = TrackSource.Local,
            durationMs = 299_000L,
        )

        val fresh = listOf(
            localOld.copy(album = "十一月的萧邦", dateAdded = 200L),
            Track(
                id = "local:20",
                title = "七里香",
                artist = "周杰伦",
                album = "七里香（重制）",
                duration = "05:00",
                uri = "content://media/external/audio/media/20",
                source = TrackSource.Local,
                durationMs = 300_000L,
            ),
        )

        val (synced, changed) = PlaybackSessionHelper.syncQueueMetadata(
            listOf(localOld, online, localByUri),
            fresh,
        )
        assertTrue(changed)
        assertEquals(3, synced.size)
        assertEquals("十一月的萧邦", synced[0].album)
        assertEquals("local:10", synced[0].id)
        assertEquals(online, synced[1])
        assertEquals("七里香（重制）", synced[2].album)
        assertEquals("local:legacy", synced[2].id)
    }

    @Test
    fun syncQueueMetadataReturnsUnchangedWhenMetadataMatches() {
        val item = Track(
            id = "local:1",
            title = "稻香",
            artist = "周杰伦",
            album = "魔杰座",
            duration = "03:43",
            uri = "content://media/external/audio/media/1",
            source = TrackSource.Local,
        )
        val (synced, changed) = PlaybackSessionHelper.syncQueueMetadata(listOf(item), listOf(item))
        assertFalse(changed)
        assertEquals(listOf(item), synced)
    }
}
