package com.qinly.music.playback

import com.qinly.music.playback.OnlineLyricsProviders.AutoSelection
import com.qinly.music.playback.OnlineLyricsProviders.MultiTrackLrc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineLyricsProvidersTest {
    private val title = "Green Sky"
    private val artist = "Spring's End"
    private val version = LyricVersion(title, artist, "")
    private val primary = "[00:01.125]Sky\n[00:02.250]Road"
    private val translated = "[00:01.125]天空\n[00:02.250]路"
    private fun selection(score: ((TrackLyrics) -> Int)? = null) =
        AutoSelection(title, artist, 190, version, score)

    @Test fun recordingMustMatchBeforeDownloading() {
        val filter = selection()
        assertTrue(filter.matches(title, "Springs End", 186_000))
        assertTrue(filter.matches(title, "Spring\\'s End / Guest", 194_000))
        assertFalse(filter.matches(title, "Spring", 190_000))
        assertFalse(filter.matches(title, "", 190_000))
        assertFalse(filter.matches(title, artist, 0))
        assertFalse(filter.matches(title, artist, 194_001))
        assertFalse(filter.matches("Other Song", artist, 190_000))
        assertFalse(filter.matches("$title (Live)", artist, 190_000))
        assertFalse(filter.matches(title, artist, 190_000, "$title - Remix"))
        assertFalse(AutoSelection(title, "", 190, version, null).matches(title, artist, 190_000))
    }

    @Test fun laterAlignedTranslationWinsOverOriginalPartialAndMisalignedTracks() = runBlocking {
        val filter = selection()
        filter.consider("1") { MultiTrackLrc(primary) }
        filter.consider("2") { MultiTrackLrc(primary, translated = "[00:10]甲\n[00:20]乙") }
        assertEquals(MultiTrackLrc(primary), filter.best?.first)
        filter.consider("3") { MultiTrackLrc(primary, translated = "[00:02.250]路") }
        assertEquals("路", filter.best?.second?.timed?.last()?.translation)
        filter.consider("4") { MultiTrackLrc(primary, translated = translated) }
        assertEquals(listOf("天空", "路"), filter.best?.second?.timed?.map { it.translation })
    }

    @Test fun onlyCountNewAuxiliaryLinesAlignedToTheSavedLyrics() = runBlocking {
        val saved = Lyrics.parseLrc(primary).mapIndexed { i, line ->
            if (i == 0) line.copy(translation = "手填") else line
        }
        val filter = selection { lyrics ->
            val combined = Lyrics.mergeAuxFrom(saved, lyrics.timed)
            combined.indices.count { combined[it].effectiveTranslation != saved[it].effectiveTranslation }
        }
        filter.consider("1") { MultiTrackLrc(primary, translated = "[00:01.125]天") }
        filter.consider("2") { MultiTrackLrc("[00:01.125]Fog\n[00:02.250]Moon", translated = translated) }
        assertNull(filter.best)
        filter.consider("3") { MultiTrackLrc(primary, translated = "[00:02.250]路") }
        assertEquals("路", filter.best?.second?.timed?.last()?.translation)
    }

    @Test fun conflictingLyricsMetadataCannotWinEvenWithMoreTracks() = runBlocking {
        val filter = selection()
        filter.consider("1") { MultiTrackLrc(primary) }
        filter.consider("2") { MultiTrackLrc("[ti:$title (Live)]\n$primary", translated = translated) }
        assertEquals(MultiTrackLrc(primary), filter.best?.first)
    }

    @Test fun duplicateIdsAndFailuresShareOneBoundedDownloadBudget() = runBlocking {
        val filter = selection()
        val attempts = mutableListOf<String>()
        for (id in listOf("1", "1", "2", "3", "4", "5")) {
            filter.consider(id) {
                attempts.add(id)
                if (id == "3") MultiTrackLrc(primary) else null
            }
        }
        assertEquals(listOf("1", "2", "3", "4"), attempts)
        assertEquals(MultiTrackLrc(primary), filter.best?.first)
    }

    @Test(expected = CancellationException::class)
    fun cancelledDownloadCannotFallThroughToAnotherCandidate() = runBlocking {
        selection().consider("1") { throw CancellationException("track changed") }
    }
}
