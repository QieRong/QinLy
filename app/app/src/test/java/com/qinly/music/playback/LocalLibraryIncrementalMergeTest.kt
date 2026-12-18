package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 覆盖 P4 本地列表增量刷新：增量插入排序、按 URI/ID 去重、以及 MediaStore 延迟期间的 reconcile 兜底。
 */
class LocalLibraryIncrementalMergeTest {

    private fun localTrack(id: String, title: String, uri: String = "content://media/external/audio/media/$id") = Track(
        id = id,
        title = title,
        artist = "周杰伦",
        album = "魔杰座",
        duration = "4:24",
        uri = uri,
        durationMs = 264_000L,
        source = TrackSource.Local,
    )

    @Test
    fun mergeTrack_insertsInTitleOrderAndDeduplicatesByUriOrId() {
        val initial = listOf(
            localTrack("1", "晴天"),
            localTrack("2", "稻香"),
        )
        val inserted = localTrack("3", "花海")
        val afterInsert = LocalLibrary.mergeTrack(initial, inserted)
        assertEquals(listOf("晴天", "稻香", "花海").sorted(), afterInsert.map(Track::title))

        // 同 URI 再次合并时不产生重复条目
        val updated = localTrack("3", "花海", uri = inserted.uri!!)
        val afterDedup = LocalLibrary.mergeTrack(afterInsert, updated)
        assertEquals(3, afterDedup.size)
        assertEquals(1, afterDedup.count { it.uri == inserted.uri })
    }

    @Test
    fun reconcileRecent_keepsNewlyInsertedUntilMediaStoreCatchesUp() {
        LocalLibrary.clearRecentForTest()
        try {
            val existing = listOf(localTrack("10", "七里香"))
            val newlyDownloaded = localTrack("11", "花海")
            val t0 = 1_000_000L

            LocalLibrary.recordInserted(newlyDownloaded, nowMs = t0)
            // MediaStore 尚未索引到新曲目时，reconcile 自动补全
            val merged = LocalLibrary.reconcileRecent(existing, nowMs = t0 + 1_000L)
            assertEquals(setOf("10", "11"), merged.map(Track::id).toSet())

            // MediaStore 索引完成并返回真实条目后，不重复且清理缓存
            val indexed = LocalLibrary.reconcileRecent(existing + newlyDownloaded, nowMs = t0 + 2_000L)
            assertEquals(2, indexed.size)
            assertEquals(setOf("10", "11"), indexed.map(Track::id).toSet())
        } finally {
            LocalLibrary.clearRecentForTest()
        }
    }
}
