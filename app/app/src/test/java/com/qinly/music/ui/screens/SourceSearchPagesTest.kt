package com.qinly.music.ui.screens

import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.MusicSourcePrefs
import com.qinly.music.data.MusicSourcePrefs.ImportResult
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.playback.MusicSearchPage
import com.qinly.music.playback.OnlineMusicSources
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SourceSearchPagesTest {
    private val first = MusicSourceConfig("first", "One", "https://first.invalid", "/find", "/play", "/download", null)
    private val other = first.copy(id = "other", origin = "https://other.invalid")
    private val query = "Song"
    private val pages = SourceSearchPages()
    private val track = Track(requireNotNull(first.trackId("1")), query, "Artist", "", "3:40", source = TrackSource.Imported)
    private val page = MusicSearchPage(listOf(track), 1)

    @Test fun sameRemoteIdAndQueryStillHaveIndependentResultsAndPositions() {
        pages.prepare(query, listOf(first, other))
        pages.store(first, query, page)
        pages.savePosition(first, query, 5, 12)
        val otherTrack = track.copy(id = requireNotNull(other.trackId("1")))
        assertNotEquals(track.id, otherTrack.id)
        assertNull(other.remoteTrackId(track.id))
        assertNull(pages.page(other, query))
        val second = MusicSearchPage(listOf(otherTrack), null)
        pages.store(other, query, second)
        pages.prepare(query, listOf(first, other))
        assertSame(page, pages.page(first, query))
        assertEquals(5 to 12, pages.position(first, query))
        assertSame(second, pages.page(other, query))
        assertNull(pages.page(null, query))
        assertNull(pages.position(other, query))
    }

    @Test fun changingQueryOrUpdatingSourceDoesNotExposeStalePages() {
        pages.prepare(query, listOf(first))
        pages.store(first, query, page)
        pages.store(null, query, page)
        val updated = first.copy(downloadPath = null)
        pages.prepare(query, listOf(updated))
        assertNull(pages.page(updated, query))
        assertNull(pages.page(first, query))
        assertSame(page, pages.page(null, query))
        pages.prepare("Next", listOf(updated))
        pages.store(null, query, page)
        assertNull(pages.page(null, "Next"))
        assertNull(pages.page(null, query))
    }

    @Test fun reimportPreservesTrackIdentityAndRejectsHostReplacementEvenAtCapacity() {
        val full = listOf(first) + List(23) { other.copy(id = "id$it") }
        val changed = first.copy(searchPath = "/v2/search")
        assertEquals(ImportResult.Imported, MusicSourcePrefs.importResult(emptyList(), first))
        assertEquals(ImportResult.Updated, MusicSourcePrefs.importResult(full, changed))
        assertEquals(track.id, changed.trackId("1"))
        assertEquals(ImportResult.Conflict, MusicSourcePrefs.importResult(full, first.copy(origin = other.origin)))
        assertEquals(ImportResult.Imported, MusicSourcePrefs.importResult(full, other))
    }

    @Test fun importedDownloadsRespectTrackPermissionAndNeverFallThroughToTheBuiltInSource() = runBlocking {
        val url = "https://first.invalid/audio.mp3"
        val resolved = OnlineMusicSources.resolveDownloadUrl(track,
            imported = { url }, kuwoPrimary = { error("Wrong source") })
        assertEquals(url, resolved)
        assertNull(OnlineMusicSources.resolveDownloadUrl(track.copy(downloadable = false),
            imported = { error("Playback only") }, kuwoPrimary = { error("Wrong source") }))
        assertNull(OnlineMusicSources.resolveDownloadUrl(track,
            imported = { null }, kuwoPrimary = { error("Wrong source") }))
    }
}
