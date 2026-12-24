package com.qinly.music.ui.components

import com.qinly.music.i18n.EnStrings
import com.qinly.music.i18n.EsStrings
import com.qinly.music.i18n.JaStrings
import com.qinly.music.i18n.KoStrings
import com.qinly.music.i18n.ZhHantStrings
import com.qinly.music.i18n.ZhStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.ui.screens.DownloadDeleteFlow
import com.qinly.music.ui.screens.DownloadDeleteHint
import com.qinly.music.ui.screens.PendingDownloadDelete
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException

class MixedDeleteCoordinatorTest {

    @Test
    fun cancellingMediaAuthorizationNeverTouchesSafFiles() = runBlocking {
        var safCalled = 0
        val outcome = MixedDeleteCoordinator.execute(
            mediaUris = listOf("content://media/external/audio/media/10"),
            safUris = listOf("content://com.android.externalstorage.documents/tree/primary%3AMusic/document/a.flac"),
            deleteMediaBatch = {
                MixedDeleteCoordinator.Outcome(deleted = emptySet(), complete = false, cancelled = true)
            },
            deleteSafBatch = {
                safCalled += 1
                it.toSet()
            },
        )
        assertEquals(0, safCalled)
        assertTrue(outcome.cancelled)
        assertFalse(outcome.complete)
        assertTrue(outcome.deleted.isEmpty())
    }

    @Test
    fun partialMediaFailureStopsBeforeSafAndReportsOnlyActualDeletions() = runBlocking {
        var safCalled = 0
        val outcome = MixedDeleteCoordinator.execute(
            mediaUris = listOf("content://media/1", "content://media/2"),
            safUris = listOf("content://saf/1"),
            deleteMediaBatch = {
                MixedDeleteCoordinator.Outcome(deleted = setOf("content://media/1"), complete = false)
            },
            deleteSafBatch = {
                safCalled += 1
                it.toSet()
            },
        )
        assertEquals(0, safCalled)
        assertFalse(outcome.complete)
        assertEquals(setOf("content://media/1"), outcome.deleted)
    }

    @Test
    fun successfulMediaAuthorizationProceedsToSafAndReportsPartialSafFailure() = runBlocking {
        val calls = mutableListOf<String>()
        val full = MixedDeleteCoordinator.execute(
            mediaUris = listOf("content://media/1"),
            safUris = listOf("content://saf/1", "content://saf/2"),
            deleteMediaBatch = { uris ->
                calls += "media"
                MixedDeleteCoordinator.Outcome(deleted = uris.toSet(), complete = true)
            },
            deleteSafBatch = { uris ->
                calls += "saf"
                setOf(uris.first())
            },
        )
        assertEquals(listOf("media", "saf"), calls)
        assertFalse(full.complete)
        assertEquals(setOf("content://media/1", "content://saf/1"), full.deleted)
    }

    @Test
    fun safOnlyDeletionExecutesDirectly() = runBlocking {
        val outcome = MixedDeleteCoordinator.execute(
            mediaUris = emptyList(),
            safUris = listOf("content://saf/1", "content://saf/2"),
            deleteMediaBatch = { error("Should not call media batch") },
            deleteSafBatch = { it.toSet() },
        )
        assertTrue(outcome.complete)
        assertEquals(setOf("content://saf/1", "content://saf/2"), outcome.deleted)
    }

    @Test
    fun expectedDeleteFailureClassificationCoversFileNotFoundAndPreservesCancellation() {
        assertTrue(MixedDeleteCoordinator.isExpectedDeleteFailure(FileNotFoundException("gone")))
        assertTrue(MixedDeleteCoordinator.isExpectedDeleteFailure(IOException("io")))
        assertTrue(MixedDeleteCoordinator.isExpectedDeleteFailure(SecurityException("denied")))
        assertTrue(MixedDeleteCoordinator.isExpectedDeleteFailure(IllegalArgumentException("bad uri")))
        assertTrue(MixedDeleteCoordinator.isExpectedDeleteFailure(IllegalStateException("provider error")))
        assertTrue(MixedDeleteCoordinator.isExpectedDeleteFailure(UnsupportedOperationException("unsupported")))
        assertFalse(MixedDeleteCoordinator.isExpectedDeleteFailure(CancellationException("cancelled")))
        assertFalse(MixedDeleteCoordinator.isExpectedDeleteFailure(OutOfMemoryError("oom")))
    }

    @Test
    fun resolveFinishOutcomeDistinguishesCompletedPartialCancelledAndFailed() {
        val completed = MixedDeleteCoordinator.resolveFinishOutcome(
            requestedCount = 1,
            deletedUris = setOf("content://media/1"),
            cancelled = false,
            failed = false,
        )
        assertEquals(DeleteFinishReason.Completed, completed.reason)
        assertEquals(setOf("content://media/1"), completed.deletedUris)

        val partial = MixedDeleteCoordinator.resolveFinishOutcome(
            requestedCount = 2,
            deletedUris = setOf("content://media/1"),
            cancelled = false,
            failed = true,
        )
        assertEquals(DeleteFinishReason.Partial, partial.reason)
        assertEquals(setOf("content://media/1"), partial.deletedUris)

        val cancelled = MixedDeleteCoordinator.resolveFinishOutcome(
            requestedCount = 1,
            deletedUris = emptySet(),
            cancelled = true,
            failed = false,
        )
        assertEquals(DeleteFinishReason.Cancelled, cancelled.reason)
        assertTrue(cancelled.deletedUris.isEmpty())

        val failed = MixedDeleteCoordinator.resolveFinishOutcome(
            requestedCount = 1,
            deletedUris = emptySet(),
            cancelled = false,
            failed = true,
        )
        assertEquals(DeleteFinishReason.Failed, failed.reason)
        assertTrue(failed.deletedUris.isEmpty())

        val emptyRequest = MixedDeleteCoordinator.resolveFinishOutcome(
            requestedCount = 0,
            deletedUris = emptySet(),
            cancelled = false,
            failed = false,
        )
        assertEquals(DeleteFinishReason.Failed, emptyRequest.reason)
    }

    @Test
    fun pendingDownloadDeleteSaverRoundTripsAcrossConfigurationChange() {
        val withUri = PendingDownloadDelete(
            taskId = "track-1",
            title = "Night Song",
            targetUri = "content://media/external/audio/media/42",
            canDeleteFile = true,
        )
        assertEquals(withUri, DownloadDeleteFlow.restorePending(DownloadDeleteFlow.savePending(withUri)))

        val withoutUri = PendingDownloadDelete(
            taskId = "track-2",
            title = "Failed Track",
            targetUri = null,
            canDeleteFile = false,
        )
        assertEquals(withoutUri, DownloadDeleteFlow.restorePending(DownloadDeleteFlow.savePending(withoutUri)))

        assertNull(DownloadDeleteFlow.restorePending(DownloadDeleteFlow.savePending(null)))
        assertNull(DownloadDeleteFlow.restorePending(listOf("", "MissingId", "", "0")))
        assertNull(DownloadDeleteFlow.restorePending(listOf("truncated")))
    }

    @Test
    fun canStartNewDeletePreventsReentryDuringConfirmationOrAuthorization() {
        val pending = PendingDownloadDelete("t1", "Track", "content://media/1", canDeleteFile = true)
        assertTrue(DownloadDeleteFlow.canStartNewDelete(null, null, confirmClearDone = false))
        assertFalse(DownloadDeleteFlow.canStartNewDelete(pending, null, confirmClearDone = false))
        assertFalse(DownloadDeleteFlow.canStartNewDelete(null, pending, confirmClearDone = false))
        assertFalse(DownloadDeleteFlow.canStartNewDelete(null, null, confirmClearDone = true))
    }

    @Test
    fun systemRejectionAndFailureKeepRecordWithoutCleanupOrFalseSuccess() {
        var removeCalls = 0
        val rejected = DownloadDeleteFlow.resolveFileDeletePostAction(
            outcome = LocalDeleteOutcome(emptySet(), DeleteFinishReason.Cancelled),
            removeRecord = {
                removeCalls += 1
                true
            },
        )
        assertEquals(0, removeCalls)
        assertFalse(rejected.shouldCleanupRecordAndLibrary)
        assertEquals(DownloadDeleteHint.FileDeleteCancelledKept, rejected.hint)

        val failed = DownloadDeleteFlow.resolveFileDeletePostAction(
            outcome = LocalDeleteOutcome(emptySet(), DeleteFinishReason.Failed),
            removeRecord = {
                removeCalls += 1
                true
            },
        )
        assertEquals(0, removeCalls)
        assertFalse(failed.shouldCleanupRecordAndLibrary)
        assertEquals(DownloadDeleteHint.None, failed.hint)
    }

    @Test
    fun successfulFileDeleteRespectsRemoveRecordBooleanToPreventFalseHint() {
        val outcome = LocalDeleteOutcome(setOf("content://media/1"), DeleteFinishReason.Completed)

        val bothRemoved = DownloadDeleteFlow.resolveFileDeletePostAction(outcome) { true }
        assertTrue(bothRemoved.shouldCleanupRecordAndLibrary)
        assertEquals(DownloadDeleteHint.RecordAndFileDeleted, bothRemoved.hint)

        val recordAlreadyGone = DownloadDeleteFlow.resolveFileDeletePostAction(outcome) { false }
        assertTrue(recordAlreadyGone.shouldCleanupRecordAndLibrary)
        assertEquals(DownloadDeleteHint.LocalFileDeletedOnly, recordAlreadyGone.hint)
    }

    @Test
    fun recordOnlyAndClearDoneCheckBooleanResultToPreventFalseSuccess() {
        assertEquals(DownloadDeleteHint.RecordRemoved, DownloadDeleteFlow.resolveRecordOnlyHint(true))
        assertEquals(DownloadDeleteHint.RecordNotRemoved, DownloadDeleteFlow.resolveRecordOnlyHint(false))
        assertEquals(DownloadDeleteHint.CompletedCleared, DownloadDeleteFlow.resolveClearDoneHint(true))
        assertEquals(DownloadDeleteHint.NoCompletedToClear, DownloadDeleteFlow.resolveClearDoneHint(false))
    }

    @Test
    fun downloadCenterDeleteFeedbackStringsPresentInAllSixLocales() {
        val locales = listOf(ZhStrings, ZhHantStrings, EnStrings, JaStrings, KoStrings, EsStrings)
        for (locale in locales) {
            val dc = locale.downloadCenter
            listOf(
                dc.recordRemoved,
                dc.recordNotRemoved,
                dc.recordAndFileDeleted,
                dc.localFileDeletedOnly,
                dc.fileDeleteCancelledKept,
                dc.completedCleared,
                dc.noCompletedToClear,
            ).forEach { text ->
                assertTrue("Expected non-blank download delete feedback string", text.isNotBlank())
            }
        }
    }
}
