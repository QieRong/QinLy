package com.qinly.music.ui.components

import androidx.compose.ui.unit.dp
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.lyricPicker
import com.qinly.music.playback.Lyrics
import com.qinly.music.playback.PlaybackPosition
import com.qinly.music.ui.adaptive.WindowMetrics
import org.junit.Assert.*
import org.junit.Test

class LyricCandidateCardTest {
    private val timed = Lyrics.fromEmbedded("[00:01.00]one\n[00:02.00]two")

    @Test fun highlightRequiresSameTrackAndIncludesOffset() {
        val pos = PlaybackPosition("x", 1500)
        assertEquals(-1, previewLineIndex(timed, pos.copy(trackId = "y"), "x", 500))
        assertEquals(-1, previewLineIndex(timed, pos.copy(positionMs = 0), "x", 0))
        assertEquals(0, previewLineIndex(timed, pos, "x", 0))
        assertEquals(1, previewLineIndex(timed, pos, "x", 500))
        assertEquals(-1, previewLineIndex(timed, pos, "x", -1000))
    }

    @Test fun plainTextHasNoPlaybackTarget() {
        val plain = Lyrics.fromEmbedded("one\ntwo")
        assertEquals(listOf("one", "two"), plain.plain)
        assertEquals(-1, previewLineIndex(plain, PlaybackPosition("x", 40000), "x", 1000))
    }

    @Test fun pickerUsesCurrentWindowEvenOnLargeDevices() {
        for ((w, h) in listOf(320 to 640, 360 to 800, 800 to 1280, 450 to 720, 800 to 800)) {
            assertFalse(WindowMetrics(w.dp, h.dp, 800).splitLyricPicker)
        }
        for ((w, h) in listOf(640 to 320, 840 to 390, 1280 to 800, 1024 to 760)) {
            assertTrue(WindowMetrics(w.dp, h.dp, 320).splitLyricPicker)
        }
    }

    @Test fun allLanguagesExposeCurrentStateAndActualCount() {
        for (lang in AppLanguage.entries.filterNot { it == AppLanguage.System }) {
            val text = AppLanguage.stringsFor(lang.code).lyricPicker
            assertTrue(text.inUse.isNotBlank())
            assertTrue(text.sourceA.isNotBlank())
            assertTrue(text.results(1).contains("1"))
            assertTrue(text.results(11).contains("11"))
        }
    }

    @Test fun matchesOuterScrollOnlyEngagesInVeryShortWindows() {
        assertTrue(lyricMatchesNeedsOuterScroll(180.dp))
        assertTrue(lyricMatchesNeedsOuterScroll(239.dp))
        assertFalse(lyricMatchesNeedsOuterScroll(240.dp))
        assertFalse(lyricMatchesNeedsOuterScroll(520.dp))
    }
}
