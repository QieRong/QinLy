package com.qinly.music.playback

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ExoPlayer 双项无缝窗口执行器 `[当前, 预载下一首]`。
 *
 * 从 [PlaybackController] 拆出以保持单文件精简（< 700 行），集中处理：
 * - 本地曲目与已下载到本机在线曲目的异步 URI 解析与 `addMediaItem` 预载；
 * - 后台提前预热下一首的 ReplayGain 标签缓存；
 * - 睡眠定时、微淡出暂停、队列变动或模式切换时的窗口清理与重建。
 */
internal class GaplessWindowController(
    private val scope: CoroutineScope,
    private val replayGain: ReplayGainCoordinator,
) {
    private var preloadJob: Job? = null
    private val resolvedUriCache = mutableMapOf<String, String>()

    fun peekResolvedUri(trackId: String): String? = resolvedUriCache[trackId]

    fun clearPreloaded(player: ExoPlayer?) {
        preloadJob?.cancel()
        preloadJob = null
        val p = player ?: return
        val curIdx = p.currentMediaItemIndex
        if (curIdx >= 0 && curIdx + 1 < p.mediaItemCount) {
            p.removeMediaItems(curIdx + 1, p.mediaItemCount)
        }
    }

    fun syncNext(
        context: Context?,
        player: ExoPlayer?,
        state: PlaybackState,
        nextShuffleId: String?,
        sleepDue: Boolean,
        pausePending: Boolean,
        isCurrentStillValid: (ExoPlayer, String) -> Boolean,
    ) {
        val p = player ?: return
        val curTrack = state.current ?: return
        val curIdx = p.currentMediaItemIndex
        if (curIdx < 0 || p.currentMediaItem?.mediaId != curTrack.id) return

        val planned = GaplessQueuePlanner.predictNext(
            queue = state.queue,
            currentIndex = state.index,
            mode = state.mode,
            nextShuffleId = nextShuffleId,
            sleepDue = sleepDue,
            pausePending = pausePending,
        )
        preloadJob?.cancel()
        preloadJob = null
        if (planned == null) {
            applyWindow(context, p, curTrack.id, null, null)
            return
        }
        val immediateUri = planned.track.uri ?: resolvedUriCache[planned.track.id]
        if (immediateUri != null) {
            applyWindow(context, p, curTrack.id, planned, immediateUri)
            return
        }
        if (planned.track.source == TrackSource.Local) {
            applyWindow(context, p, curTrack.id, null, null)
            return
        }
        // 临近切歌调整队列时，先立刻清掉与新计划不符的旧预载项，防止异步查库期间自动播到过期曲目。
        val preloadedId = if (curIdx + 1 < p.mediaItemCount) p.getMediaItemAt(curIdx + 1).mediaId else null
        val extraTrailing = (p.mediaItemCount - (curIdx + 2)).coerceAtLeast(0)
        if (GaplessQueuePlanner.shouldClearStalePreloadedBeforeAsyncLookup(preloadedId, extraTrailing, planned.track.id)) {
            if (curIdx + 1 < p.mediaItemCount) p.removeMediaItems(curIdx + 1, p.mediaItemCount)
        }
        val ctx = context ?: return
        preloadJob = scope.launch {
            val localUri = withContext(Dispatchers.IO) {
                Downloader.resolveLocalPlayableUri(ctx, planned.track)
            }
            if (!isCurrentStillValid(p, curTrack.id)) return@launch
            if (localUri != null) resolvedUriCache[planned.track.id] = localUri
            applyWindow(ctx, p, curTrack.id, planned.takeIf { localUri != null }, localUri)
        }
    }

    private fun applyWindow(
        context: Context?,
        p: ExoPlayer,
        currentTrackId: String,
        planned: GaplessQueuePlanner.PlannedNext?,
        resolvedUri: String?,
    ) {
        val curIdx = p.currentMediaItemIndex
        if (curIdx < 0 || p.currentMediaItem?.mediaId != currentTrackId) return
        val preloadedId = if (curIdx + 1 < p.mediaItemCount) p.getMediaItemAt(curIdx + 1).mediaId else null
        val extraTrailing = (p.mediaItemCount - (curIdx + 2)).coerceAtLeast(0)
        when (val action = GaplessQueuePlanner.planWindowSync(
            currentMediaId = currentTrackId,
            preloadedMediaId = preloadedId,
            extraTrailingCount = extraTrailing,
            expectedNext = planned,
            hasPlayableLocalUri = !resolvedUri.isNullOrBlank(),
        )) {
            GaplessQueuePlanner.WindowAction.Keep -> Unit
            GaplessQueuePlanner.WindowAction.ClearPreloaded -> {
                if (curIdx + 1 < p.mediaItemCount) p.removeMediaItems(curIdx + 1, p.mediaItemCount)
            }
            is GaplessQueuePlanner.WindowAction.ReplacePreloaded -> {
                if (curIdx + 1 < p.mediaItemCount) p.removeMediaItems(curIdx + 1, p.mediaItemCount)
                val nextTrack = action.next.track
                val uri = resolvedUri ?: return
                val cachedArt = context?.let { peekSessionArtwork(it, nextTrack) }
                p.addMediaItem(nextTrack.toMediaItem(context, uri, cachedArt?.bytes))
                replayGain.prewarmNext(nextTrack.id, uri)
            }
        }
    }

    /** 清理已播完的前置媒体项，防止长播数百首导致播放器内部时间线膨胀。 */
    fun trimPlayedPrefix(player: ExoPlayer) {
        val curIdx = player.currentMediaItemIndex
        if (curIdx > 0) player.removeMediaItems(0, curIdx)
    }

    /** 构造无缝自动过渡后的新低频状态与高频进度快照。 */
    fun buildTransitionSnapshots(
        player: ExoPlayer,
        previous: PlaybackState,
        newIndex: Int,
        nextTrack: Track,
        replayGainResult: ReplayGainResult,
    ): Pair<PlaybackState, PlaybackPosition> {
        val posMs = player.currentPosition.coerceAtLeast(0L)
        val durMs = player.duration.takeIf { it > 0L } ?: nextTrack.durationMs
        val ready = player.playbackState == Player.STATE_READY
        val canSeek = durMs > 0L && player.isCurrentMediaItemSeekable && ready
        val nextState = previous.copy(
            index = newIndex,
            positionMs = posMs,
            durationMs = durMs,
            canSeek = canSeek,
            error = null,
            embeddedLyrics = null,
            lyricsMetadataReady = ready,
            audioSpec = null,
            replayGain = replayGainResult,
        )
        return nextState to PlaybackPosition(nextTrack.id, posMs, durMs, canSeek)
    }

    fun reset() {
        preloadJob?.cancel()
        preloadJob = null
        resolvedUriCache.clear()
    }
}
