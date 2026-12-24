package com.qinly.music.playback

import android.os.SystemClock
import com.qinly.music.data.ListeningRecord
import com.qinly.music.data.ListeningStatsStore
import com.qinly.music.data.Track
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 后台听歌有效时长追踪器（由 `PlaybackService` 托管，无 Activity 后台听歌同样完整记录）。
 *
 * 规则：
 * - 仅在 `isPlaying == true` 时按真实单调时钟累计有效听歌毫秒（暂停不计、拖动 seek 不虚增）；
 * - 单次会话实听 ≥ 30 秒时，在切歌、单曲循环重播新一轮、停止或服务销毁时写入 1 条记录；
 * - 暂停后续播按同一会话更新时长；单步采样间隔上限夹紧 5 秒，防系统休眠时钟跳变虚报。
 */
internal class ListeningSessionTracker(
    private val store: ListeningStatsStore,
    private val elapsedClockMs: () -> Long = SystemClock::elapsedRealtime,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val minValidListenMs: Long = ListeningStatsStore.MIN_VALID_LISTEN_MS,
) {
    private val lock = Any()
    private var activeTrack: Track? = null
    private var sessionStartedWallMs: Long = 0L
    private var accumulatedMs: Long = 0L
    private var lastTickElapsedMs: Long = -1L
    private var checkpointMs = 0L
    // 写入由应用容器持有，串行排队，Service 销毁时不取消已结算的记录。
    private val writer = CoroutineScope(SupervisorJob() + ioDispatcher.limitedParallelism(1))
    private var generation = store.generation
    private var observeJob: Job? = null

    fun start(
        scope: CoroutineScope,
        stateFlow: StateFlow<PlaybackState>,
        positionFlow: StateFlow<PlaybackPosition>,
    ) {
        if (observeJob?.isActive == true) return
        observeJob = scope.launch {
            combine(stateFlow, positionFlow) { state, pos ->
                val track = state.current
                val posMs = if (track != null) pos.positionFor(track.id) else 0L
                Triple(track, state.isPlaying, posMs)
            }.collect { (track, isPlaying, posMs) ->
                val epoch = generation
                val toWrite = onPlaybackSample(
                    track = track,
                    isPlaying = isPlaying,
                    positionMs = posMs,
                    elapsedMs = elapsedClockMs(),
                    wallMs = wallClockMs(),
                )
                if (toWrite != null) enqueue(toWrite, epoch)
            }
        }
    }

    private fun enqueue(record: ListeningRecord, epoch: Int) {
        writer.launch {
            if (!store.saveSession(record, epoch)) {
                android.util.Log.w("ListeningStats", "Failed to persist listening session")
            }
        }
    }

    fun stopAndFlush() {
        observeJob?.cancel()
        observeJob = null
        finishPass()
    }

    /** 只有播放器确认自动循环或自然结束才切分轮次，手动拖回开头不会触发。 */
    fun finishPass() = synchronized(lock) {
        val epoch = generation
        flush()?.let { enqueue(it, epoch) }
        resetSessionLocked(null)
    }

    @Suppress("UNUSED_PARAMETER")
    internal fun onPlaybackSample(
        track: Track?,
        isPlaying: Boolean,
        positionMs: Long,
        elapsedMs: Long,
        wallMs: Long,
        repeated: Boolean = false,
    ): ListeningRecord? = synchronized(lock) {
        // 快速切歌先补齐上个采样区间，清除或覆盖后丢弃旧会话，防止旧记录重新出现。
        if (generation != store.generation) resetSessionLocked(null)
        tick(elapsedMs)
        val switched = activeTrack?.id != track?.id || repeated
        val settled = if (switched || !isPlaying) settleCurrentLocked() else null
        if (switched) resetSessionLocked(track)
        if (track != null && isPlaying) {
            if (sessionStartedWallMs == 0L) sessionStartedWallMs = wallMs
            lastTickElapsedMs = elapsedMs
        }
        settled
    }

    private fun tick(elapsedMs: Long) {
        if (lastTickElapsedMs >= 0L) {
            accumulatedMs += (elapsedMs - lastTickElapsedMs).coerceIn(0L, MAX_SAMPLE_GAP_MS)
            lastTickElapsedMs = -1L
        }
    }

    internal fun flush(elapsedMs: Long = elapsedClockMs()): ListeningRecord? = synchronized(lock) {
        tick(elapsedMs)
        settleCurrentLocked()
    }

    private fun settleCurrentLocked(): ListeningRecord? {
        val track = activeTrack ?: return null
        if (checkpointMs >= accumulatedMs || accumulatedMs < minValidListenMs) return null
        checkpointMs = accumulatedMs
        return ListeningRecord(
            track.id, track.title.ifBlank { track.id }, track.artist,
            sessionStartedWallMs, accumulatedMs,
        )
    }

    private fun resetSessionLocked(track: Track?) {
        activeTrack = track
        sessionStartedWallMs = 0L
        accumulatedMs = 0L
        lastTickElapsedMs = -1L
        checkpointMs = 0L
        generation = store.generation
    }

    companion object {
        private const val MAX_SAMPLE_GAP_MS = 5_000L
    }
}
