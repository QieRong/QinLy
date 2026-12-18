package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 覆盖 P3 多档位 .part 启动清理：清理超过 24 小时的默认/非默认档 .part 及伴随临时文件，保留未过期与其他文件。
 */
class DownloaderPartCleanupTest {

    @Test
    fun cleanupStaleParts_removesOnlyExpiredMultiQualityPartsAndCompanions() {
        val cacheDir = Files.createTempDirectory("qinly-part-cleanup").toFile()
        try {
            val downloadDir = File(cacheDir, "download").apply { mkdirs() }
            val now = 1_700_000_000_000L
            val expiredTime = now - Downloader.STALE_PART_MAX_AGE_MS - 60_000L
            val freshTime = now - Downloader.STALE_PART_MAX_AGE_MS + 60_000L

            fun touch(name: String, mtime: Long): File = File(downloadDir, name).apply {
                writeText("dummy")
                setLastModified(mtime)
            }

            // 过期：默认档 .part + 伴随 .etag、非默认档 -low / -lossless .part、残留 .part.tagged
            val staleDefault = touch("kuwo-1001.part", expiredTime)
            val staleDefaultEtag = touch("kuwo-1001.part.etag", expiredTime)
            val staleLow = touch("kuwo-1002-low.part", expiredTime)
            val staleLossless = touch("kuwo-1003-lossless.part", expiredTime)
            val staleTagged = touch("kuwo-1004-normal.part.tagged", expiredTime)

            // 未过期：23h59m 前的 .part 与 .etag
            val freshHigh = touch("kuwo-2001.part", freshTime)
            val freshHighEtag = touch("kuwo-2001.part.etag", freshTime)
            val freshLow = touch("kuwo-2002-low.part", freshTime)

            // 无关文件：即便很旧也不删除
            val unrelated = touch("readme.txt", expiredTime)

            val removed = Downloader.cleanupStaleParts(cacheDir, nowMs = now)
            assertTrue("应删除至少 4 个过期文件", removed >= 4)

            assertFalse(staleDefault.exists())
            assertFalse(staleDefaultEtag.exists())
            assertFalse(staleLow.exists())
            assertFalse(staleLossless.exists())
            assertFalse(staleTagged.exists())

            assertTrue(freshHigh.exists())
            assertTrue(freshHighEtag.exists())
            assertTrue(freshLow.exists())
            assertTrue(unrelated.exists())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun cleanupStaleParts_returnsZeroWhenDownloadDirMissing() {
        val emptyCacheDir = Files.createTempDirectory("qinly-part-empty").toFile()
        try {
            assertEquals(0, Downloader.cleanupStaleParts(emptyCacheDir))
        } finally {
            emptyCacheDir.deleteRecursively()
        }
    }
}
