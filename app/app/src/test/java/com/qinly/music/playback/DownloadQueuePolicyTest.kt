package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import org.junit.Assert.*
import org.junit.Test

class DownloadQueuePolicyTest {
    private val song = Track("test", "Title", "Artist", "", "3:00", source = TrackSource.Imported)
    private val chosen = song.copy(id = "choice")

    @Test fun manualAndAutomaticChoicesSurviveFailureAndRestart() {
        val fallback = PendingRequest(song, song, Quality.NORMAL, true)
        for (target in listOf(null, "specific")) for (auto in listOf(false, true)) {
            val initial = PendingRequest(song, chosen, Quality.HIGH, auto, target)
            val saved = DownloadTaskRecord(song.id, song, chosen, Quality.HIGH, Downloader.Phase.Failed,
                allowCrossFallback = auto, targetSourceId = target)
            val loaded = DownloadTaskStore.decode(DownloadTaskStore.encode(listOf(saved))).single()
            for (request in listOf(retryAfterFailure(initial, saved, fallback), retryAfterFailure(null, loaded, fallback))) {
                assertEquals(target, request.targetSourceId)
                assertEquals(auto && target == null, request.allowCrossFallback)
                assertEquals(chosen.id, request.downloadFrom.id)
                assertEquals(Quality.HIGH, request.quality)
            }
        }
    }

    @Test fun partIdentityIncludesChoiceAndQuality() {
        val original = partFileName(song, chosen, Quality.HIGH, null)
        assertNotEquals(original, partFileName(song, song, Quality.HIGH, null))
        assertNotEquals(original, partFileName(song, chosen, Quality.NORMAL, null))
        assertNotEquals(original, partFileName(song, chosen, Quality.HIGH, "other"))
    }

    @Test fun trialAndIdValidation() {
        assertTrue(NetEaseCatalog.isFullAudio(200, false))
        assertFalse(NetEaseCatalog.isFullAudio(200, true))
        assertFalse(NetEaseCatalog.isFullAudio(403, false))
        assertTrue(KuwoSource.matchesResponseId("12", "MUSIC_12"))
        assertFalse(KuwoSource.matchesResponseId("12", "123"))
    }

    @Test fun lowBitrateAloneDoesNotInvalidateShortAudio() {
        assertTrue(AudioContainerProbe.isLowAverageBitrate(59_999, 10_000))
        assertFalse(AudioContainerProbe.isLowAverageBitrate(60_000, 10_000))
        assertTrue(Mp3Validation.acceptsDuration(0, 10_000))
        assertFalse(Mp3Validation.acceptsDuration(0, 0))
        assertFalse(Mp3Validation.acceptsDuration(20_000, 10_000))
    }
}
