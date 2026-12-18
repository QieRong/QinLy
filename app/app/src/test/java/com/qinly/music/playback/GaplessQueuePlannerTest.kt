package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GaplessQueuePlannerTest {

    private fun track(id: String, uri: String? = "content://media/$id", source: TrackSource = TrackSource.Local) =
        Track(id = id, title = "Song $id", artist = "Artist", album = "Album", duration = "3:00", durationMs = 180_000L, uri = uri, source = source)

    @Test
    fun sequentialPredictsNextAndWrapsAroundLoop() {
        val queue = listOf(track("1"), track("2"), track("3"))
        val next0 = GaplessQueuePlanner.predictNext(queue, 0, PlayMode.Sequential, null, sleepDue = false, pausePending = false)
        assertEquals("2", next0?.track?.id)
        assertEquals(1, next0?.index)

        val nextLast = GaplessQueuePlanner.predictNext(queue, 2, PlayMode.Sequential, null, sleepDue = false, pausePending = false)
        assertEquals("1", nextLast?.track?.id)
        assertEquals(0, nextLast?.index)
    }

    @Test
    fun shufflePredictsPeekedNextId() {
        val queue = listOf(track("a"), track("b"), track("c"))
        val planned = GaplessQueuePlanner.predictNext(queue, 0, PlayMode.Shuffle, nextShuffleId = "c", sleepDue = false, pausePending = false)
        assertEquals("c", planned?.track?.id)
        assertEquals(2, planned?.index)
    }

    @Test
    fun repeatOneSingleTrackSleepDueAndPausePendingDisablePreload() {
        val queue = listOf(track("1"), track("2"))
        assertNull(GaplessQueuePlanner.predictNext(queue, 0, PlayMode.RepeatOne, null, sleepDue = false, pausePending = false))
        assertNull(GaplessQueuePlanner.predictNext(queue, 0, PlayMode.Sequential, null, sleepDue = true, pausePending = false))
        assertNull(GaplessQueuePlanner.predictNext(queue, 0, PlayMode.Sequential, null, sleepDue = false, pausePending = true))
        assertNull(GaplessQueuePlanner.predictNext(listOf(track("only")), 0, PlayMode.Sequential, null, sleepDue = false, pausePending = false))
    }

    @Test
    fun windowSyncKeepsMatchingPreloadAndClearsOrReplacesOnChange() {
        val next = GaplessQueuePlanner.PlannedNext(track("2"), 1)
        // 已预载且无多余尾部项：保持不动，避免打断解码器无缝预缓冲
        assertEquals(
            GaplessQueuePlanner.WindowAction.Keep,
            GaplessQueuePlanner.planWindowSync("1", "2", extraTrailingCount = 0, expectedNext = next, hasPlayableLocalUri = true),
        )
        // 有多余尾部残留时需清理替换
        assertTrue(
            GaplessQueuePlanner.planWindowSync("1", "2", extraTrailingCount = 1, expectedNext = next, hasPlayableLocalUri = true)
                is GaplessQueuePlanner.WindowAction.ReplacePreloaded,
        )
        // 下一首无本地可播 URI（未下载在线曲）：清理已有预载
        assertEquals(
            GaplessQueuePlanner.WindowAction.ClearPreloaded,
            GaplessQueuePlanner.planWindowSync("1", "2", extraTrailingCount = 0, expectedNext = next, hasPlayableLocalUri = false),
        )
        // 原本无预载且不需预载：保持不动
        assertEquals(
            GaplessQueuePlanner.WindowAction.Keep,
            GaplessQueuePlanner.planWindowSync("1", null, extraTrailingCount = 0, expectedNext = null, hasPlayableLocalUri = false),
        )
    }

    @Test
    fun autoTransitionAdvancesIndexAndRespectsSleepGuard() {
        val queue = listOf(track("1"), track("2"), track("3"))
        val res = GaplessQueuePlanner.resolveAutoTransition(
            queue = queue,
            currentIndex = 0,
            mode = PlayMode.Sequential,
            expectedShuffleNextId = null,
            newMediaId = "2",
            sleepDue = false,
            pausePending = false,
        )
        assertTrue(res is GaplessQueuePlanner.AutoTransitionResult.AdvanceTo)
        res as GaplessQueuePlanner.AutoTransitionResult.AdvanceTo
        assertEquals(1, res.index)
        assertEquals("2", res.track.id)

        // 随机模式命中预期下一首推进游标；队列变动导致偏离则同步选中目标
        val shufRes = GaplessQueuePlanner.resolveAutoTransition(
            queue, 0, PlayMode.Shuffle, expectedShuffleNextId = "3", newMediaId = "3", sleepDue = false, pausePending = false,
        ) as GaplessQueuePlanner.AutoTransitionResult.AdvanceTo
        assertTrue(shufRes.advanceShuffle)
        assertNull(shufRes.syncShuffleToId)

        val shufFallback = GaplessQueuePlanner.resolveAutoTransition(
            queue, 0, PlayMode.Shuffle, expectedShuffleNextId = "3", newMediaId = "2", sleepDue = false, pausePending = false,
        ) as GaplessQueuePlanner.AutoTransitionResult.AdvanceTo
        assertEquals("2", shufFallback.syncShuffleToId)

        // 睡眠定时到期：拒绝越界自动切歌
        assertEquals(
            GaplessQueuePlanner.AutoTransitionResult.AbortAndPause,
            GaplessQueuePlanner.resolveAutoTransition(queue, 0, PlayMode.Sequential, null, "2", sleepDue = true, pausePending = false),
        )
        // 重复当前曲目回调：忽略
        assertEquals(
            GaplessQueuePlanner.AutoTransitionResult.Ignore,
            GaplessQueuePlanner.resolveAutoTransition(queue, 0, PlayMode.Sequential, null, "1", sleepDue = false, pausePending = false),
        )
    }

    @Test
    fun stalePreloadedTrackIsClearedImmediatelyBeforeAsyncNextLookup() {
        // 临近切歌调整队列：原预载为 "2"，新计划下一首为 "3"（尚未查出本地 URI）-> 立刻清掉旧预载
        assertTrue(
            GaplessQueuePlanner.shouldClearStalePreloadedBeforeAsyncLookup(
                preloadedMediaId = "2",
                extraTrailingCount = 0,
                plannedNextId = "3",
            ),
        )
        // 原无预载且无多余尾部项 -> 无需清理
        assertTrue(
            !GaplessQueuePlanner.shouldClearStalePreloadedBeforeAsyncLookup(
                preloadedMediaId = null,
                extraTrailingCount = 0,
                plannedNextId = "3",
            ),
        )
        // 原预载正好就是目标下一首且无多余尾部项 -> 保留无缝缓冲
        assertTrue(
            !GaplessQueuePlanner.shouldClearStalePreloadedBeforeAsyncLookup(
                preloadedMediaId = "3",
                extraTrailingCount = 0,
                plannedNextId = "3",
            ),
        )
        // 多余尾部项残留 -> 必须清理
        assertTrue(
            GaplessQueuePlanner.shouldClearStalePreloadedBeforeAsyncLookup(
                preloadedMediaId = "3",
                extraTrailingCount = 1,
                plannedNextId = "3",
            ),
        )
    }
}
