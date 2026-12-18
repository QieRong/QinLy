package com.qinly.music.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserPlaylistsTest {
    private val first = Track("a", "Song", "Artist", "", "1:00")
    private val other = first.copy(id = "b")
    private val playlist = UserPlaylist("p", "Study", listOf(first))

    @Test
    fun duplicateTrackIdIsRejectedEvenAfterRenaming() {
        assertNull(playlist.adding(first.copy(title = "Renamed")))
        val updated = requireNotNull(playlist.adding(other))
        assertTrue(updated.containsTrack(other.id))
        assertNull(updated.adding(other))
        assertEquals(listOf(first, other), updated.tracks)
        assertEquals(listOf(first), playlist.tracks)
    }

    @Test
    fun removalTargetsStableIdAndRejectsRepeatedRequests() {
        val updated = requireNotNull(playlist.adding(other))
        val remaining = requireNotNull(updated.removing(first.id))
        assertEquals(listOf(other), remaining.tracks)
        assertNull(remaining.removing(first.id))
        assertTrue(requireNotNull(remaining.removing(other.id)).tracks.isEmpty())
    }

    @Test
    fun playlistTitlesRespectDuplicateAndLengthChecks() {
        val names = listOf(playlist)
        assertFalse(UserPlaylists.validTitle("  STUDY ", names))
        assertFalse(UserPlaylists.validTitle("   ", names))
        assertTrue(UserPlaylists.validTitle("歌".repeat(UserPlaylists.MAX_TITLE_LENGTH), names))
        assertFalse(UserPlaylists.validTitle("歌".repeat(UserPlaylists.MAX_TITLE_LENGTH + 1), names))
    }
}
