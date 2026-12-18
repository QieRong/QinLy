package com.qinly.music.playback

import com.qinly.music.data.Track

/**
 * 本地与已下载曲目无缝播放（Gapless）的纯逻辑规划器。
 *
 * 与 ExoPlayer 解耦，专门负责：
 * 1. 计算双项窗口 `[当前, 预载下一首]` 的目标曲目；
 * 2. 对比播放器当前窗口，避免重复移除/追加打断无缝缓冲；
 * 3. 在 `onMediaItemTransition(AUTO)` 到达时校验并输出确定性的状态同步结果。
 */
internal object GaplessQueuePlanner {

    data class PlannedNext(
        val track: Track,
        val index: Int,
    )

    sealed interface WindowAction {
        /** 播放器当前预载状态已经与预期一致，保持不动以维持解码器无缝缓冲。 */
        data object Keep : WindowAction

        /** 需要移除当前曲目之后多余的预载项（例如单曲循环、睡眠到点、仅剩一首或下一首暂不可预载）。 */
        data object ClearPreloaded : WindowAction

        /** 需要把预载位替换为目标下一首。 */
        data class ReplacePreloaded(val next: PlannedNext) : WindowAction
    }

    sealed interface AutoTransitionResult {
        /** 睡眠定时已到期或用户已触发微淡出暂停，拒绝越界自动续播。 */
        data object AbortAndPause : AutoTransitionResult

        /** 非预期重复回调（如单曲循环或与当前曲目相同），忽略。 */
        data object Ignore : AutoTransitionResult

        /** 合法自动衔接至队列中下一首。 */
        data class AdvanceTo(
            val index: Int,
            val track: Track,
            val advanceShuffle: Boolean,
            val syncShuffleToId: String?,
        ) : AutoTransitionResult
    }

    /**
     * 预测应当被提前 `addMediaItem` 预载的下一首曲目。
     *
     * - 单曲循环（`RepeatOne`）交给 ExoPlayer 原生 `REPEAT_MODE_ONE`，无需额外预载；
     * - 睡眠定时到期或正在淡出暂停时严禁预载，保证到点不自动切下一首；
     * - 队列少于 2 首时不自预载，避免单首队列循环叠加重复项。
     */
    fun predictNext(
        queue: List<Track>,
        currentIndex: Int,
        mode: PlayMode,
        nextShuffleId: String?,
        sleepDue: Boolean,
        pausePending: Boolean,
    ): PlannedNext? {
        if (queue.size < 2 || currentIndex !in queue.indices) return null
        if (mode == PlayMode.RepeatOne || sleepDue || pausePending) return null
        val currentId = queue[currentIndex].id
        val nextIndex = when (mode) {
            PlayMode.Sequential -> PlaybackSessionHelper.nextLoopIndex(queue.size, currentIndex, +1)
            PlayMode.Shuffle -> nextShuffleId?.let { id -> queue.indexOfFirst { it.id == id } } ?: -1
            PlayMode.RepeatOne -> -1
        }
        if (nextIndex !in queue.indices) return null
        val nextTrack = queue[nextIndex]
        if (nextTrack.id == currentId) return null
        return PlannedNext(track = nextTrack, index = nextIndex)
    }

    /**
     * 计算播放器双项窗口需要执行的最小变更，保证已有正确预载项时不打断解码器预缓冲。
     */
    fun planWindowSync(
        currentMediaId: String?,
        preloadedMediaId: String?,
        extraTrailingCount: Int,
        expectedNext: PlannedNext?,
        hasPlayableLocalUri: Boolean,
    ): WindowAction {
        if (currentMediaId == null) return WindowAction.Keep
        if (expectedNext == null || !hasPlayableLocalUri || expectedNext.track.id == currentMediaId) {
            return if (preloadedMediaId != null || extraTrailingCount > 0) {
                WindowAction.ClearPreloaded
            } else {
                WindowAction.Keep
            }
        }
        if (preloadedMediaId == expectedNext.track.id && extraTrailingCount == 0) {
            return WindowAction.Keep
        }
        return WindowAction.ReplacePreloaded(expectedNext)
    }

    /** 异步解析新下一首本地 URI 前，若窗口中留有与计划不符的旧预载项，须立即清除防切歌误播。 */
    fun shouldClearStalePreloadedBeforeAsyncLookup(
        preloadedMediaId: String?,
        extraTrailingCount: Int,
        plannedNextId: String,
    ): Boolean = (preloadedMediaId != null && preloadedMediaId != plannedNextId) || extraTrailingCount > 0

    /**
     * 校验 `Player.MEDIA_ITEM_TRANSITION_REASON_AUTO` 自动过渡并生成状态迁移指令。
     */
    fun resolveAutoTransition(
        queue: List<Track>,
        currentIndex: Int,
        mode: PlayMode,
        expectedShuffleNextId: String?,
        newMediaId: String?,
        sleepDue: Boolean,
        pausePending: Boolean,
    ): AutoTransitionResult {
        if (sleepDue || pausePending) return AutoTransitionResult.AbortAndPause
        if (newMediaId.isNullOrBlank()) return AutoTransitionResult.Ignore
        val currentTrack = queue.getOrNull(currentIndex)
        if (currentTrack?.id == newMediaId) return AutoTransitionResult.Ignore
        val targetIndex = queue.indexOfFirst { it.id == newMediaId }
        if (targetIndex !in queue.indices) return AutoTransitionResult.Ignore
        val advanceShuffle = mode == PlayMode.Shuffle && expectedShuffleNextId == newMediaId
        val syncShuffleToId = if (mode == PlayMode.Shuffle && !advanceShuffle) newMediaId else null
        return AutoTransitionResult.AdvanceTo(
            index = targetIndex,
            track = queue[targetIndex],
            advanceShuffle = advanceShuffle,
            syncShuffleToId = syncShuffleToId,
        )
    }
}
