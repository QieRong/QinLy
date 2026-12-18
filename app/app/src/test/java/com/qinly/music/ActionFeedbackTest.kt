package com.qinly.music

import com.qinly.music.data.Track
import com.qinly.music.i18n.ActionText
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.ui.HintAction
import com.qinly.music.ui.Hints
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionFeedbackTest {
    private val tracks = listOf("a", "b").map { Track(it, "Song", "Artist", "", "1:00") }

    @After fun clearHints() = Hints.clear()

    @Test fun tenRapidTapsStartEachPlaybackModeOnce() {
        for (shuffle in listOf(true, false)) {
            val starts = QueueStartGate()
            val accepted = (0..9).count { starts.allow(tracks.toList(), shuffle, it * 80L) }
            assertEquals(1, accepted)
            assertTrue(starts.allow(tracks, shuffle, 9 * 80L + 350L))
        }
    }

    @Test fun switchingPlaybackModeOrFilteredListDoesNotBlockTheNextRequest() {
        val starts = QueueStartGate()
        assertFalse(starts.allow(emptyList(), true, 0))
        assertTrue(starts.allow(tracks, true, 1))
        assertTrue(starts.allow(tracks, false, 2))
        assertTrue(starts.allow(tracks.take(1), false, 3))
        assertFalse(starts.allow(tracks.take(1), false, 4))
    }

    @Test fun onlyOneHintActionCanRunAndStaleDismissKeepsItsReplacement() {
        var runs = 0
        Hints.show("waiting", listOf(HintAction("retry") { runs++; Hints.show("accepted") }))
        val previous = requireNotNull(Hints.state.value)
        repeat(10) {
            if (Hints.dismiss(previous.id)) previous.actions.single().run()
        }
        assertEquals(1, runs)
        val next = requireNotNull(Hints.state.value)
        assertEquals("accepted", next.message)
        assertFalse(Hints.dismiss(previous.id))
        assertTrue(Hints.dismiss(next.id))
        assertNull(Hints.state.value)
    }

    @Test fun sixLanguagesDistinguishDeletionResultFromCommandAndLocalizeMenuFeedback() {
        val messages = AppLanguage.entries.filterNot { it == AppLanguage.System }.map { language ->
            val s = AppLanguage.stringsFor(language.code)
            val actions = ActionText.of(s)
            for (count in listOf(1, 10)) {
                assertTrue(actions.filesDeleted(count).contains(count.toString()))
                assertFalse(s.deleteFiles(count) == actions.filesDeleted(count))
            }
            assertTrue(listOf(
                s.playNextAction, s.favorite, s.unfavorite, s.deleteFile, s.addToPlaylist, s.sortTracks,
                actions.addedQueue, actions.duplicatePlaylistName, actions.playlistFailed,
                actions.downloadQueued, actions.downloadNotQueued, actions.downloadCancelled,
            ).all(String::isNotBlank))
            assertFalse(actions.downloadQueued == actions.downloadNotQueued)
            actions.duplicatePlaylistName
        }
        assertEquals(6, messages.distinct().size)
    }
}
