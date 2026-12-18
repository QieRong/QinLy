package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class LocalMusicAndLinkedFolderTest {

    @Test
    fun localMusicFilterAcceptsDownloadsAndRejectsNoiseRecordings() {
        // 1. 青律自有下载目录即使 IS_MUSIC=0 且是短曲/OGG 也绝对放行
        assertTrue(
            LocalMusicFilter.isMusic(
                LocalMusicFilter.AudioCandidate(
                    displayName = "短前奏.ogg",
                    mimeType = "audio/ogg",
                    path = "Music/Qinly/短前奏.ogg",
                    sizeBytes = 200_000L,
                    durationMs = 12_000L,
                    isMusic = false,
                ),
                minDurationSec = 30,
            ),
        )

        // 2. 第三方下载到 Download/ 的 FLAC 即使 IS_MUSIC=0，只要 >= 30s 正常识别为音乐
        assertTrue(
            LocalMusicFilter.isMusic(
                LocalMusicFilter.AudioCandidate(
                    displayName = "周杰伦 - 晴天.flac",
                    mimeType = "audio/flac",
                    path = "Download/周杰伦 - 晴天.flac",
                    sizeBytes = 25_000_000L,
                    durationMs = 269_000L,
                    isMusic = false,
                ),
                minDurationSec = 30,
            ),
        )

        // 3. 拦截小米通话录音、微信语音、短于 30 秒提示音与 .amr
        assertFalse(
            LocalMusicFilter.isMusic(
                LocalMusicFilter.AudioCandidate(
                    displayName = "通话录音_001.mp3",
                    mimeType = "audio/mpeg",
                    path = "MIUI/sound_recorder/call_rec/通话录音_001.mp3",
                    sizeBytes = 3_000_000L,
                    durationMs = 180_000L,
                    isMusic = false,
                ),
                minDurationSec = 30,
            ),
        )
        assertFalse(
            LocalMusicFilter.isMusic(
                LocalMusicFilter.AudioCandidate(
                    displayName = "msg_12345.amr",
                    mimeType = "audio/amr",
                    path = "Download/WeiXin/msg_12345.amr",
                    sizeBytes = 120_000L,
                    durationMs = 45_000L,
                    isMusic = false,
                ),
                minDurationSec = 30,
            ),
        )
        assertFalse(
            LocalMusicFilter.isMusic(
                LocalMusicFilter.AudioCandidate(
                    displayName = "sfx.mp3",
                    mimeType = "audio/mpeg",
                    path = "Download/sfx.mp3",
                    sizeBytes = 150_000L,
                    durationMs = 18_000L,
                    isMusic = false,
                ),
                minDurationSec = 30,
            ),
        )
        // 歌名恰好含 "Alarms" 不应因目录黑名单误杀
        assertTrue(
            LocalMusicFilter.isMusic(
                LocalMusicFilter.AudioCandidate(
                    displayName = "Alarms.mp3",
                    mimeType = "audio/mpeg",
                    path = "Music/Indie/Alarms.mp3",
                    sizeBytes = 5_000_000L,
                    durationMs = 210_000L,
                    isMusic = true,
                ),
                minDurationSec = 30,
            ),
        )
    }

    @Test
    fun deduplicateWithLinkedKeepsMediaStoreEntryAndAddsOnlyMissing() {
        val ms = listOf(
            Track("101", "晴天", "周杰伦", "叶惠美", "4:29", uri = "content://media/external/audio/media/101", durationMs = 269_000L),
        )
        val linked = listOf(
            // 同歌重复，应被去重
            Track("saf:1111", "晴天", "周杰伦", "叶惠美", "4:29", uri = "content://com.android.externalstorage.documents/doc/1", durationMs = 269_500L),
            // MediaStore 漏掉的曲目，应补入
            Track("saf:2222", "夜曲", "周杰伦", "十一月的萧邦", "3:46", uri = "content://com.android.externalstorage.documents/doc/2", durationMs = 226_000L),
        )
        val merged = LocalMusicFilter.deduplicateWithLinked(ms, linked)
        assertEquals(2, merged.size)
        assertEquals(listOf("101", "saf:2222"), merged.map { it.id })
    }

    @Test
    fun linkedFolderHelpersAndCacheRoundTrip() {
        val id1 = LinkedFolderScanner.stableTrackId("content://provider/doc/a")
        val id2 = LinkedFolderScanner.stableTrackId("content://provider/doc/a")
        assertTrue(id1.startsWith("saf:"))
        assertEquals(id1, id2)

        assertEquals("晴天" to "周杰伦", LinkedFolderScanner.extractFromDisplayName("周杰伦 - 晴天.flac"))
        assertEquals("PureSong" to "未知艺人", LinkedFolderScanner.extractFromDisplayName("PureSong.mp3"))

        val meta = listOf(
            LinkedFolderScanner.CachedMeta("content://p/1", 1024L, 999L, "歌名\t测试", "艺人", "专辑", 180_000L),
        )
        val decoded = LinkedFolderScanner.decodeCache(LinkedFolderScanner.encodeCache(meta))
        assertEquals(1, decoded.size)
        assertEquals("歌名\t测试", decoded["content://p/1"]?.title)
        assertEquals(180_000L, decoded["content://p/1"]?.durationMs)
    }

    @Test
    fun collectionTitleSanitizerStripsCommercialBrandsWithoutFalsePositives() {
        assertEquals("热歌榜", CollectionTitleSanitizer.sanitize("酷我热歌榜", isChart = true))
        assertEquals("飙升榜", CollectionTitleSanitizer.sanitize("云音乐飙升榜", isChart = true))
        assertEquals("热歌榜", CollectionTitleSanitizer.sanitize("QQ音乐热歌榜", isChart = true))
        assertEquals("TOP500", CollectionTitleSanitizer.sanitize("酷狗TOP500", isChart = true))
        assertEquals("原创音乐人榜", CollectionTitleSanitizer.sanitize("酷狗音乐人榜", isChart = true))
        assertEquals("综合热榜", CollectionTitleSanitizer.sanitize("酷我音乐榜", isChart = true))
        // 不误伤正常中文词
        assertEquals("云端漫步", CollectionTitleSanitizer.sanitize("云端漫步", isChart = false))
        assertEquals("酷炫电音", CollectionTitleSanitizer.sanitize("酷炫电音", isChart = false))
    }

    @Test
    fun catalogScanDebouncerFoldsBurstEventsAndRunsSingleFlight() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val count = AtomicInteger(0)
            val active = AtomicInteger(0)
            val maxConcurrent = AtomicInteger(0)
            val firstDone = kotlinx.coroutines.CompletableDeferred<Unit>()
            val secondDone = kotlinx.coroutines.CompletableDeferred<Unit>()
            val debouncer = CatalogScanDebouncer(scope = scope, debounceMs = 200L) {
                val now = active.incrementAndGet()
                maxConcurrent.accumulateAndGet(now, ::maxOf)
                delay(40L)
                val n = count.incrementAndGet()
                active.decrementAndGet()
                if (n == 1) firstDone.complete(Unit)
                if (n == 2) secondDone.complete(Unit)
            }
            // 首次立即执行
            debouncer.request(immediate = true)
            kotlinx.coroutines.withTimeout(3_000L) { firstDone.await() }
            assertEquals(1, count.get())

            // 短时间连发 8 次事件，应合并为 1 次扫描且绝不并发
            repeat(8) {
                debouncer.request(immediate = false)
            }
            kotlinx.coroutines.withTimeout(3_000L) { secondDone.await() }
            // 等候一个额外防抖窗确认无多余补跑
            delay(260L)
            assertEquals(2, count.get())
            assertEquals(1, maxConcurrent.get())
        } finally {
            scope.cancel()
        }
    }
}
