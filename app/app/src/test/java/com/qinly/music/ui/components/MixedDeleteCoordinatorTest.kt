package com.qinly.music.ui.components

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
