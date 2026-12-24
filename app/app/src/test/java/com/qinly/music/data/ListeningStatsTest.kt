package com.qinly.music.data

import com.qinly.music.playback.ListeningSessionTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class ListeningStatsTest {

    @Test
    fun storeAppendsSkipsCorruptLinesTrimsByByteLimitMergesAndClears() {
        val dir = Files.createTempDirectory("qinly-stats-store").toFile()
        try {
            val file = File(dir, ListeningStatsStore.FILE_NAME)
            val store = ListeningStatsStore(file = file, maxFileBytes = 600L)
            assertEquals(0, store.revision.value)

            // 低于 30s 拒绝写入
            assertFalse(store.append(ListeningRecord("t0", "太短", "歌手", 1_766_000_000_000L, 29_999L)))
            assertEquals(0, store.revision.value)

            // 正常写入 + 写入坏行后读取应自动跳过坏行
            val r1 = ListeningRecord("t1", "稻香", "周杰伦", 1_766_000_000_000L, 120_000L)
            val r2 = ListeningRecord("t2", "晴天", "周杰伦", 1_766_000_200_000L, 180_000L)
            assertTrue(store.append(r1))
            file.appendText("{corrupted line\n", Charsets.UTF_8)
            assertTrue(store.append(r2))
            assertEquals(listOf(r1, r2), store.readAll())

            // 超字节上限自动裁剪保留最新记录
            for (i in 3..15) {
                assertTrue(
                    store.append(
                        ListeningRecord("t$i", "较长曲目标题_$i", "测试歌手", 1_766_000_000_000L + i * 60_000L, 60_000L),
                    ),
                )
            }
            val afterTrim = store.readAll()
            assertTrue(afterTrim.isNotEmpty())
            assertEquals("t15", afterTrim.last().trackId)
            assertTrue("裁剪后文件字节数必须受控", file.length() <= 600L)

            // mergeAll 按 (trackId, startedAtMs, listenedMs) 去重
            val rNew = ListeningRecord("t99", "夜曲", "周杰伦", 1_766_010_000_000L, 90_000L)
            assertTrue(store.replaceAll(listOf(r1, r2)))
            assertTrue(store.mergeAll(listOf(r2, rNew)))
            assertEquals(listOf(r1, r2, rNew), store.readAll())

            // clear 清空文件并推进 revision
            val beforeClearRev = store.revision.value
            assertTrue(store.clear())
            assertTrue(store.readAll().isEmpty())
            assertTrue(store.revision.value > beforeClearRev)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aggregatorComputesRangesYearTopListsAndPeakHour() {
        val tz = TimeZone.getTimeZone("UTC")
        fun utcMs(year: Int, month: Int, day: Int, hour: Int): Long {
            val cal = Calendar.getInstance(tz, Locale.ROOT)
            cal.set(year, month - 1, day, hour, 15, 0)
            cal.set(Calendar.MILLISECOND, 0)
            return cal.timeInMillis
        }
        val now = utcMs(2026, 12, 24, 15)
        val records = listOf(
            ListeningRecord("a", "稻香", "周杰伦", utcMs(2026, 12, 20, 21), 180_000L),
            ListeningRecord("a", "稻香", "周杰伦", utcMs(2026, 12, 21, 21), 180_000L),
            ListeningRecord("b", "七里香", "周杰伦", utcMs(2026, 12, 22, 9), 240_000L),
            ListeningRecord("c", "泡沫", "邓紫棋", utcMs(2026, 10, 10, 21), 200_000L),
            ListeningRecord("d", "旧歌", "林俊杰", utcMs(2025, 5, 1, 8), 300_000L),
        )

        val month = ListeningStatsAggregator.aggregate(records, ListeningRange.Month, nowMs = now, timeZone = tz)
        assertEquals(3, month.totalPlays)
        assertEquals(600_000L, month.totalDurationMs)
        assertEquals(2, month.uniqueTracks)
        assertEquals(1, month.uniqueArtists)
        assertEquals("a", month.topTracks.first().trackId)
        assertEquals(2, month.topTracks.first().playCount)
        assertEquals(21, month.peakHour)
        assertEquals(2, month.hourBuckets[21])
        assertEquals(1, month.hourBuckets[9])

        val last90 = ListeningStatsAggregator.aggregate(records, ListeningRange.Last90Days, nowMs = now, timeZone = tz)
        assertEquals(4, last90.totalPlays)
        assertEquals(2, last90.uniqueArtists)
        assertEquals("周杰伦", last90.topArtists.first().artist)

        val all = ListeningStatsAggregator.aggregate(records, ListeningRange.AllTime, nowMs = now, timeZone = tz)
        assertEquals(5, all.totalPlays)

        val year2025 = ListeningStatsAggregator.aggregateYear(records, 2025, timeZone = tz)
        assertEquals(1, year2025.totalPlays)
        assertEquals("d", year2025.topTracks.single().trackId)
    }

    @Test
    fun sessionTrackerRequires30sIgnoresPauseAndSeekHandlesLoopAndDeduplicates() {
        val dir = Files.createTempDirectory("qinly-stats-tracker").toFile()
        try {
            val store = ListeningStatsStore(File(dir, ListeningStatsStore.FILE_NAME))
            var elapsed = 10_000L
            var wall = 1_766_000_000_000L
            val tracker = ListeningSessionTracker(
                store = store,
                elapsedClockMs = { elapsed },
                wallClockMs = { wall },
            )
            val t1 = Track("1", "晴天", "周杰伦", "叶惠美", "4:29", durationMs = 269_000L)
            val t2 = Track("2", "七里香", "周杰伦", "七里香", "4:59", durationMs = 299_000L)

            // 1. 播放 10 秒并拖动到 200 秒位置（seek 不得虚增实听时长），切歌不应落盘
            assertNull(tracker.onPlaybackSample(t1, true, 0L, elapsed, wall))
            elapsed += 4_000L; wall += 4_000L
            assertNull(tracker.onPlaybackSample(t1, true, 4_000L, elapsed, wall))
            elapsed += 4_000L; wall += 4_000L
            assertNull(tracker.onPlaybackSample(t1, true, 200_000L, elapsed, wall))
            // 暂停 60 秒不应累计
            elapsed += 2_000L; wall += 2_000L
            assertNull(tracker.onPlaybackSample(t1, false, 202_000L, elapsed, wall))
            elapsed += 60_000L; wall += 60_000L
            // 此时仅实听 10 秒，切歌不写记录
            assertNull(tracker.onPlaybackSample(t2, true, 0L, elapsed, wall))

            // 2. t2 连续播放 32 秒（分步采样，每步 4 秒）
            var pos = 0L
            repeat(8) {
                elapsed += 4_000L; wall += 4_000L; pos += 4_000L
                assertNull(tracker.onPlaybackSample(t2, true, pos, elapsed, wall))
            }
            // 单曲循环从 32s 跳回 1s：立刻结算第 1 遍
            elapsed += 1_000L; wall += 1_000L
            val loopSettled = tracker.onPlaybackSample(t2, true, 1_000L, elapsed, wall, repeated = true)
            assertNotNull(loopSettled)
            assertEquals("2", loopSettled!!.trackId)
            assertTrue(loopSettled.listenedMs >= 32_000L)

            // 3. 第 2 遍再听 32 秒后暂停提前落盘，再次切歌不重复写入
            pos = 1_000L
            repeat(8) {
                elapsed += 4_000L; wall += 4_000L; pos += 4_000L
                assertNull(tracker.onPlaybackSample(t2, true, pos, elapsed, wall))
            }
            val onPause = tracker.onPlaybackSample(t2, false, pos, elapsed, wall)
            assertNotNull("满 30 秒后暂停应提前落盘防丢失", onPause)
            assertNull("同一会话已落盘后切歌绝不重复写入", tracker.onPlaybackSample(t1, true, 0L, elapsed, wall))
            assertNull("未满 30 秒 flush 返回 null", tracker.flush(elapsed + 2_000L))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pauseResumeUpdatesOneSessionAndSeekingToStartDoesNotSplitIt() {
        val dir = Files.createTempDirectory("qinly-resume").toFile()
        try {
            val store = ListeningStatsStore(File(dir, "records"))
            val tracker = ListeningSessionTracker(store)
            val track = Track("1", "Track", "Artist", "Album", "3:00")
            fun sample(ms: Long, playing: Boolean, pos: Long = ms) =
                tracker.onPlaybackSample(track, playing, pos, ms, 10_000 + ms)
            for (n in 0..8) assertNull(sample(n * 4_000L, true))
            assertNull(sample(33_000L, true, 0))
            val checkpoint = checkNotNull(sample(35_000L, false))
            val epoch = store.generation
            assertTrue(store.saveSession(checkpoint, epoch))
            assertNull(sample(95_000L, true))
            assertNull(sample(99_000L, true))
            val end = checkNotNull(tracker.flush(100_000L))
            assertTrue(store.saveSession(end, epoch))
            assertEquals(40_000L, store.readAll().single().listenedMs)
            assertTrue(store.clear())
            assertTrue(store.saveSession(end, epoch))
            assertTrue(store.readAll().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
