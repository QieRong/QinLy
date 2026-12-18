package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.ui.components.isQualityFallbackTo128k
import com.qinly.music.ui.screens.SearchSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchDownloadRegressionTest {
    private val track = Track("song", "江南", "林俊杰", "", "04:00", durationMs = 240_000)
    private val original = SearchHit(track.copy(id = "remote", source = TrackSource.Kuwo))
    private val query = "江南 林俊杰"

    @Test
    fun acceptsOnlyPositiveMeasuredDurationAndRejectsWrongRecording() {
        assertFalse(Mp3Validation.acceptsDuration(240_000, 0))
        assertFalse(Mp3Validation.acceptsDuration(240_000, 9_000))
        assertFalse(Mp3Validation.acceptsDuration(240_000, 243_001))
        assertTrue(Mp3Validation.acceptsDuration(240_000, 237_000))
        assertTrue(Mp3Validation.acceptsDuration(0, 240_000))
    }

    @Test
    fun unknownOrNon128BitrateDoesNotAdvertise128k() {
        for (bitrate in listOf(null, 64_000, 192_000, 320_000)) {
            assertFalse(isQualityFallbackTo128k(Quality.HIGH, Downloader.FileDetails(bitrate, null)))
        }
        assertTrue(isQualityFallbackTo128k(Quality.HIGH, Downloader.FileDetails(128_000, null)))
    }

    @Test
    fun shortAndEmptyFirstPagesStillRecallWithoutFetchingSecondPage() = runBlocking {
        val unrelated = SearchHit(track.copy(id = "other", title = "另一首歌"))
        for (initial in listOf(emptyList(), listOf(unrelated))) {
            val result = KuwoSource.search(query) { text, page ->
                assertEquals(0, page)
                KuwoSource.RawSearchPage(if (text == query) initial else listOf(original), false)
            }
            assertEquals("remote", result?.tracks?.firstOrNull()?.id)
            assertNull(result?.nextPage)
        }
    }

    @Test
    fun primaryRequestFailureAndPaginationNeverLaunchExtraSearches() = runBlocking {
        var calls = 0
        assertNull(KuwoSource.search(query) { _, _ -> calls++; null })
        assertEquals(1, calls)
        val result = KuwoSource.search(query, 2) { text, page ->
            calls++
            assertEquals(query, text)
            assertEquals(2, page)
            KuwoSource.RawSearchPage(listOf(original), true)
        }
        assertEquals(2, calls)
        assertEquals(3, result?.nextPage)
    }

    @Test
    fun indexCanBeReusedForDifferentPagesAndReplacedAfterLibraryChange() {
        val index = LocalTrackMatcher.Index(listOf(track))
        assertEquals(setOf("remote"), index.matchOnlineIds(listOf(original.track)))
        assertTrue(index.matchOnlineIds(listOf(original.track.copy(durationMs = 1000))).isEmpty())
        assertTrue(LocalTrackMatcher.Index(emptyList()).matchOnlineIds(listOf(original.track)).isEmpty())
    }

    @Test
    fun recentSearchesAreBoundedDeduplicatedAndIgnoreBlankInput() {
        var recent = emptyList<String>()
        repeat(15) { recent = SearchSession.prepend(recent, "Term$it") }
        assertEquals(10, recent.size)
        assertEquals("Term14", recent.first())
        val promoted = SearchSession.prepend(recent, " term10  ")
        assertEquals("term10", promoted.first())
        assertFalse("Term10" in promoted)
        assertEquals(promoted, SearchSession.prepend(promoted, " "))
        assertEquals(promoted, SearchSession.prepend(promoted, "x".repeat(129)))
    }
}
