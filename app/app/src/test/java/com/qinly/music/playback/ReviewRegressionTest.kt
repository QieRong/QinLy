package com.qinly.music.playback

import com.qinly.music.data.RecentTracks
import com.qinly.music.data.Track
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewRegressionTest {
    private fun song(id: Int) = Track(id.toString(), "Song " + id, "Artist", "Album", "03:00")

    @Test fun recentPlaysMoveBackToFrontWithoutDuplicating() {
        val recent = listOf(song(1), song(2), song(3))
        val renamed = song(2).copy(title = "New title")
        assertEquals(listOf(renamed, song(1), song(3)), RecentTracks.prepend(recent, renamed))
        assertEquals(recent, RecentTracks.prepend(recent, song(1)))
    }

    @Test fun rapidChangesKeepTheFiftyLatestDistinctTracks() {
        val recent = (1..150).fold(emptyList<Track>()) { old, id -> RecentTracks.prepend(old, song(id)) }
        assertEquals((150 downTo 101).map(::song), recent)
    }

    private fun withCache(block: (File) -> Unit) {
        val directory = createTempDirectory("qinly-cache-test").toFile()
        try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun clearOnlyRemovesRegenerableTempCacheAndProtectsMatchedMetadata() = withCache { root ->
        val key = "ab".repeat(32)
        val tempFiles = listOf("kuwo-url/12345", "temp-artwork/thumb.jpg", "http-temp/cache1", "artwork-cache/$key.jpg.tmp")
        val kept = listOf(
            "artwork-cache/$key.jpg", "lrclib-$key.json", "pending", "original.mp3",
            "download/song.part", "song.lrc", "lrclib-user.json",
            "artwork-cache/selected.jpg", "$key.jpg", "downloads/lrclib-$key.json",
            "lrclib-$key.json.backup",
        )
        (tempFiles + kept).forEach { name ->
            val file = File(root, name)
            file.parentFile!!.mkdirs()
            file.writeText(name)
        }
        // Windows 的临时目录可能是 8.3 短名，比较解析后的实际路径。
        assertEquals(tempFiles.map { File(root, it).canonicalFile }.toSet(), MatchCache.entries(root).toSet())
        assertTrue(MatchCache.clear(root))
        assertTrue(tempFiles.none { File(root, it).exists() })
        kept.forEach { assertEquals(it, File(root, it).readText()) }
        assertTrue(MatchCache.clear(root))
    }

    @Test fun emptyCacheIsSafeToReadAndClear() = withCache { root ->
        assertTrue(MatchCache.entries(root).isEmpty())
        assertTrue(MatchCache.clear(root))
        assertTrue(root.isDirectory)
    }
}
