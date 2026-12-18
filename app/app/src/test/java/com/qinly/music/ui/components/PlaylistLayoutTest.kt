package com.qinly.music.ui.components

import com.qinly.music.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistLayoutTest {
    @Test fun playlistSubtitleSkipsOnlyRedundantAlbumDetails() {
        val track = Track("a", "Song", "Artist", "", "3:40")
        for (album in listOf("", "未知专辑", "Unknown Album", "<unknown>", " SONG ")) {
            assertEquals("Artist", playlistSubtitle(track.copy(album = album)))
        }
        assertEquals("Artist · Live", playlistSubtitle(track.copy(album = "Live")))
        assertEquals("Live", playlistSubtitle(track.copy(artist = "", album = "Live")))
    }

    @Test fun phoneAndNarrowSplitScreenAdaptToAvailableWidth() {
        assertEquals(PlaylistRowLayout(false, false), playlistRowLayout(400f, 1f))
        assertEquals(PlaylistRowLayout(true, false), playlistRowLayout(320f, 1f))
        assertEquals(PlaylistRowLayout(true, true), playlistRowLayout(270f, 1f))
    }

    @Test fun largeTextMovesDurationBelowTheArtistWithoutCompressingActions() {
        for (width in listOf(320f, 360f, 400f)) {
            val layout = playlistRowLayout(width, 2f)
            assertTrue(layout.compact)
            assertTrue(layout.stackDuration)
        }
    }

    @Test fun landscapeAndTabletUseTheWidthRemainingBesideTheRailAndPlayer() {
        for (width in listOf(640f, 840f, 1024f - 80f - 320f)) {
            assertFalse(playlistRowLayout(width, 1f).compact)
            assertFalse(playlistRowLayout(width, 2f).stackDuration)
        }
    }
}
