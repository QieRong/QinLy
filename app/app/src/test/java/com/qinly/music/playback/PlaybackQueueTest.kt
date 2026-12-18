package com.qinly.music.playback

import com.qinly.music.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQueueTest {

    private fun track(id: String) = Track(id, "Title $id", "Artist", "Album", "3:00", "content://$id", 180_000L)

    @Test
    fun removalAndAutoAdvanceRespectPauseAndSleepEvenBeforeFadeCompletes() {
        assertTrue(PlaybackSessionHelper.shouldContinue(true, pausePending = false, sleepDue = false))
        assertFalse(PlaybackSessionHelper.shouldContinue(false, pausePending = false, sleepDue = false))
        // 音量渐弱期间 playWhenReady 仍为 true。自然播完、移除当前项都不能抢走暂停意图。
        assertFalse(PlaybackSessionHelper.shouldContinue(true, pausePending = true, sleepDue = false))
        assertFalse(PlaybackSessionHelper.shouldContinue(true, pausePending = false, sleepDue = true))
        assertFalse(PlaybackSessionHelper.shouldContinue(true, pausePending = true, sleepDue = true))
    }

    @Test
    fun removalKeepsTheCurrentTrackOrItsReplacementAtBothEdges() {
        val q = listOf(track("a"), track("b"), track("c"))
        fun result(index: Int, ids: Set<String>, replacement: String? = null): String? {
            val (left, current) = PlaybackSessionHelper.removeFromQueue(q, index, ids, replacement)
            return left.getOrNull(current)?.id
        }
        assertEquals("b", result(1, setOf("a")))
        assertEquals("c", result(1, setOf("b")))
        assertEquals("b", result(2, setOf("c")))
        assertEquals("a", result(1, setOf("b"), replacement = "a"))
        val (empty, index) = PlaybackSessionHelper.removeFromQueue(q, 2, setOf("a", "b", "c"), null)
        assertTrue(empty.isEmpty())
        assertEquals(-1, index)
    }

    @Test
    fun undoCurrentRemovalRestoresShuffleHistoryAndNextRoundPreview() {
        val round = ShuffleRound()
        val ids = listOf("a", "b", "c", "d")
        round.reset(ids, ids.first())
        repeat(ids.lastIndex) { round.next() }
        val originalOrder = round.playbackOrder
        val preview = round.peekNext()
        val snapshot = round.snapshot()
        round.remove(originalOrder.last())
        round.next()
        round.restore(snapshot)
        assertEquals(originalOrder, round.playbackOrder)
        assertEquals(preview, round.next())
        round.restore(snapshot)
        assertEquals(originalOrder[2], round.previous())
    }

    @Test
    fun rapidMovesStopAtTheEdgeAndCannotReorderPlayedShuffleHistory() {
        val ids = (1..5).map(Int::toString)
        val round = ShuffleRound()
        round.reset(ids, ids.first())
        val moving = round.playbackOrder.last()
        repeat(10) { round.movePending(moving, -1) }
        assertEquals(moving, round.peekNext())
        assertFalse(round.movePending(moving, -1))
        assertFalse(round.movePending(ids.first(), 1))
        assertEquals(ids.toSet(), round.playbackOrder.toSet())
        assertEquals(ids.size, round.playbackOrder.size)
    }

    @Test
    fun nextLoopIndexWrapsAtBothEnds() {
        assertEquals(-1, PlaybackSessionHelper.nextLoopIndex(0, 0, 1))
        assertEquals(0, PlaybackSessionHelper.nextLoopIndex(1, 0, 1))
        assertEquals(0, PlaybackSessionHelper.nextLoopIndex(1, 0, -1))
        // 队尾下一首回到 0，队首上一首回到末首
        assertEquals(0, PlaybackSessionHelper.nextLoopIndex(5, 4, 1))
        assertEquals(4, PlaybackSessionHelper.nextLoopIndex(5, 0, -1))
        assertEquals(2, PlaybackSessionHelper.nextLoopIndex(5, 1, 1))
    }

    @Test
    fun insertPlayNextMovesExistingAndKeepsCurrentStable() {
        val q = listOf(track("a"), track("b"), track("c"), track("d"))
        val (afterNew, idxNew, existedNew) = PlaybackSessionHelper.insertPlayNext(q, 1, track("x"))
        assertEquals(1, idxNew)
        assertEquals(false, existedNew)
        assertEquals(listOf("a", "b", "x", "c", "d"), afterNew.map(Track::id))

        // 把当前曲目之前的 "a" 移到 "c"（原索引 2）后方时，当前索引前移 1 仍指向 "c"
        val (afterMove, idxMove, existedMove) = PlaybackSessionHelper.insertPlayNext(q, 2, track("a"))
        assertEquals(1, idxMove)
        assertEquals(true, existedMove)
        assertEquals(listOf("b", "c", "a", "d"), afterMove.map(Track::id))
    }

    @Test
    fun moveSequentialUpdatesCurrentIndexCorrectly() {
        val q = listOf(track("a"), track("b"), track("c"))
        val movedCurrent = PlaybackSessionHelper.moveSequential(q, 0, "a", 1)
        assertNotNull(movedCurrent)
        assertEquals(listOf("b", "a", "c"), movedCurrent!!.first.map(Track::id))
        assertEquals(1, movedCurrent.second)

        val movedAcross = PlaybackSessionHelper.moveSequential(q, 1, "c", -1)
        assertNotNull(movedAcross)
        assertEquals(listOf("a", "c", "b"), movedAcross!!.first.map(Track::id))
        assertEquals(2, movedAcross.second)
    }

    @Test
    fun shuffleRoundVisitsAllTracksAndNeverRepeatsBoundaryAcrossRounds() {
        val ids = (1..8).map { "t$it" }
        val round = ShuffleRound()
        round.reset(ids, "t1")
        assertEquals("t1", round.playbackOrder.first())
        assertEquals(ids.toSet(), round.playbackOrder.toSet())

        val seen = mutableListOf("t1")
        repeat(7) {
            seen += round.next()!!
        }
        assertEquals(8, seen.toSet().size)
        val lastOfRound1 = seen.last()
        val firstOfRound2 = round.next()!!
        assertNotEquals("跨轮次首尾不应连播同一首歌", lastOfRound1, firstOfRound2)
        assertTrue(round.movePending(round.playbackOrder.last(), -1))
    }
}
