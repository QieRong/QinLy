package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MatchCacheProtectionTest {

    @Test
    fun legacyMatchedLyricsAndArtworkMigrateToPermanentDirAndSurviveTempClear() {
        val root = Files.createTempDirectory("qinly-cache-test").toFile()
        try {
            val filesDir = File(root, "files").apply { mkdirs() }
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val key = "a".repeat(64)

            // 模拟老版本遗留在 cacheDir 的已匹配歌词与专辑封面
            val legacyLyric = File(cacheDir, "lrclib-$key.json").apply { writeText("""{"syncedLyrics":"[00:01.00]hi"}""") }
            val legacyCover = File(File(cacheDir, "artwork-cache").apply { mkdirs() }, "$key.jpg").apply {
                writeBytes(ByteArray(512) { 7 })
            }
            // 模拟受保护的断点续传文件与手工歌词
            val protectedPart = File(File(cacheDir, "download").apply { mkdirs() }, "track-1.part").apply {
                writeBytes(ByteArray(1024) { 3 })
            }
            val manualLyric = File(filesDir, "lyrics-$key.lrc").apply { writeText("[00:01.00]manual") }
            // 模拟可清理的临时缓存
            val tempUrl = File(File(cacheDir, "kuwo-url").apply { mkdirs() }, "12345").apply {
                writeText("123\nhttps://example.com/a.mp3")
            }

            val migrated = MatchCache.migrateLegacyMatchedMeta(filesDir, cacheDir)
            assertEquals(2, migrated)
            assertFalse(legacyLyric.exists())
            assertFalse(legacyCover.exists())

            val permLyric = MatchCache.matchedLyricFile(filesDir, key)
            val permCover = MatchCache.matchedArtworkFile(filesDir, key)
            assertTrue(permLyric.isFile)
            assertTrue(permCover.isFile)

            // 清理临时缓存：仅删 tempUrl，永久已匹配歌词/封面、手工歌词与下载断点 100% 保留
            assertTrue(MatchCache.clearTempCache(cacheDir))
            assertFalse(tempUrl.exists())
            assertTrue(permLyric.isFile)
            assertTrue(permCover.isFile)
            assertTrue(protectedPart.isFile)
            assertTrue(manualLyric.isFile)

            val stats = MatchCache.matchedStats(filesDir, cacheDir)
            assertEquals(1, stats.lyricsCount)
            assertEquals(1, stats.artworkCount)
            assertTrue(stats.totalBytes > 512L)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun tempCacheEvictorEvictsOldestEntriesDownToTargetRatio() {
        val entries = listOf(
            TempCacheEvictor.Entry("a", sizeBytes = 40L, lastModifiedMs = 100L),
            TempCacheEvictor.Entry("b", sizeBytes = 40L, lastModifiedMs = 200L),
            TempCacheEvictor.Entry("c", sizeBytes = 40L, lastModifiedMs = 300L),
        )
        // 总计 120B，上限 100B，目标 85B：仅淘汰最旧的 a（剩余 80B <= 85B）
        val evicted = TempCacheEvictor.selectForEviction(entries, limitBytes = 100L, targetRatio = 0.85)
        assertEquals(listOf("a"), evicted.map { it.path })

        // 未超上限不淘汰任何条目
        assertTrue(TempCacheEvictor.selectForEviction(entries, limitBytes = 120L).isEmpty())
    }
}
