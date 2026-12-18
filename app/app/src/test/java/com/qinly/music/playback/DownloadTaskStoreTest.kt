package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class DownloadTaskStoreTest {

    @Test
    fun saveAndLoadRoundTripConvertsActiveTasksToInterruptedAndProtectsParts() {
        val dir = createTempDirectory("qinly-task-store").toFile()
        try {
            val storeFile = File(dir, "download_tasks.json")
            val dlDir = File(dir, "download").apply { mkdirs() }
            val activePart = File(dlDir, "kuwo-123.part").apply { writeBytes(ByteArray(4096) { 1 }) }
            val stalePart = File(dlDir, "old-999.part").apply {
                writeBytes(ByteArray(128))
                setLastModified(System.currentTimeMillis() - Downloader.STALE_PART_MAX_AGE_MS - 10_000L)
            }
            activePart.setLastModified(System.currentTimeMillis() - Downloader.STALE_PART_MAX_AGE_MS - 10_000L)

            val track1 = Track("kuwo:123", "晴天 \"原版\"", "周杰伦", "叶惠美", "4:29", durationMs = 269_000L, source = TrackSource.Kuwo)
            val track2 = Track("kuwo:456", "七里香", "周杰伦", "七里香", "4:59", durationMs = 299_000L, source = TrackSource.Kuwo)
            val records = listOf(
                DownloadTaskRecord(
                    taskId = track1.id,
                    track = track1,
                    downloadFrom = track1,
                    quality = Quality.HIGH,
                    phase = Downloader.Phase.Downloading,
                    progress = 0.4f,
                    writtenBytes = 4096L,
                    totalBytes = 10_240L,
                    etag = "\"abc-123\"",
                    partFileName = activePart.name,
                    updatedAtMs = 1000L,
                ),
                DownloadTaskRecord(
                    taskId = track2.id,
                    track = track2,
                    downloadFrom = track2,
                    quality = Quality.LOSSLESS,
                    phase = Downloader.Phase.Done,
                    progress = 1f,
                    targetUri = "content://media/external/audio/media/88",
                    container = AudioContainer.FLAC,
                    actualBitrateKbps = 920,
                    actualQuality = Quality.LOSSLESS,
                    updatedAtMs = 2000L,
                ),
            )

            assertTrue(DownloadTaskStore.save(storeFile, records))
            val loaded = DownloadTaskStore.load(storeFile, dlDir)
            assertEquals(2, loaded.size)

            val restoredActive = loaded.first { it.taskId == track1.id }
            assertEquals(Downloader.Phase.Failed, restoredActive.phase)
            assertEquals(Downloader.INTERRUPTED, restoredActive.errorCode)
            assertEquals("晴天 \"原版\"", restoredActive.track.title)
            assertEquals(4096L, restoredActive.writtenBytes)
            assertEquals("\"abc-123\"", restoredActive.etag)

            val restoredDone = loaded.first { it.taskId == track2.id }
            assertEquals(Downloader.Phase.Done, restoredDone.phase)
            assertEquals(AudioContainer.FLAC, restoredDone.container)
            assertEquals(920, restoredDone.actualBitrateKbps)

            val protectedNames = DownloadTaskStore.protectedPartNames(loaded)
            assertTrue(activePart.name in protectedNames)
            val removed = Downloader.cleanupStaleParts(dir, protectedPartNames = protectedNames)
            assertEquals(1, removed)
            assertTrue("受保护的断点续传 .part 绝不能被 24h 清理误删", activePart.exists())
            assertTrue("无记录孤立 .part 应被清理", !stalePart.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun trimRecordsNeverDropsActiveDownloadsEvenAboveMaxRecordsLimit() {
        fun rec(id: String, phase: Downloader.Phase, ts: Long): DownloadTaskRecord {
            val t = Track(id, "Song $id", "Artist", "Album", "3:00", source = TrackSource.Kuwo)
            return DownloadTaskRecord(
                taskId = id,
                track = t,
                downloadFrom = t,
                quality = Quality.HIGH,
                phase = phase,
                updatedAtMs = ts,
            )
        }

        // 场景 1：130 条未完成活跃任务 + 20 条已完成 -> 全部 130 条活跃永不截断
        val manyActive = (1..130).map { rec("act-$it", Downloader.Phase.Queued, it.toLong()) }
        val someDone = (1..20).map { rec("done-$it", Downloader.Phase.Done, 10_000L + it) }
        val trimmed1 = DownloadTaskStore.trimRecords(manyActive + someDone)
        assertEquals(130, trimmed1.size)
        assertTrue(trimmed1.all { it.isActive })

        // 场景 2：50 条活跃 + 80 条失败 + 30 条已完成 -> 全留 50 活跃 + 最新 70 失败 + 0 已完成
        val active50 = (1..50).map { rec("a-$it", Downloader.Phase.Downloading, it.toLong()) }
        val failed80 = (1..80).map { rec("f-$it", Downloader.Phase.Failed, 1_000L + it) }
        val done30 = (1..30).map { rec("d-$it", Downloader.Phase.Done, 5_000L + it) }
        val trimmed2 = DownloadTaskStore.trimRecords(active50 + failed80 + done30)
        assertEquals(120, trimmed2.size)
        assertEquals(50, trimmed2.count { it.isActive })
        assertEquals(70, trimmed2.count { it.phase == Downloader.Phase.Failed })
        assertEquals(0, trimmed2.count { it.phase == Downloader.Phase.Done })
        assertTrue(trimmed2.any { it.taskId == "f-80" })
        assertTrue(trimmed2.none { it.taskId == "f-1" })
    }
}
