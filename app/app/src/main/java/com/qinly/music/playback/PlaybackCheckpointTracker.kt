package com.qinly.music.playback

import kotlin.math.abs

/**
 * 播放中低频恢复检查点节流器（默认每 20 秒落盘一次标量进度）。
 *
 * - 仅在持续播放中按间隔触发，避免 100ms ticker 高频写盘；
 * - 常规切歌、暂停、手动 seek 写盘后通过 [onPersisted] 复位计时，避免重复落盘；
 * - 进程被系统意外回收后，重启恢复位置误差控制在 20 秒内且保持暂停不外放。
 */
internal class PlaybackCheckpointTracker(
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
    private val minPositionDeltaMs: Long = DEFAULT_MIN_DELTA_MS,
) {
    private var lastSavedAtMs: Long? = null
    private var lastTrackId: String? = null
    private var lastPositionMs: Long = -1L

    /** 任意常规持久化完成后调用，刷新检查点时间与位置基线。 */
    fun onPersisted(trackId: String?, positionMs: Long, nowMs: Long) {
        lastSavedAtMs = nowMs
        lastTrackId = trackId
        lastPositionMs = positionMs.coerceAtLeast(0L)
    }

    /**
     * 在 100ms 进度轮询中调用；返回 true 表示到达检查点窗口，调用方应执行轻量标量落盘（不重写整条队列）。
     */
    fun shouldCheckpoint(
        isPlaying: Boolean,
        trackId: String?,
        positionMs: Long,
        nowMs: Long,
    ): Boolean {
        if (!isPlaying || trackId.isNullOrBlank()) return false
        val safePos = positionMs.coerceAtLeast(0L)
        val prevTime = lastSavedAtMs
        if (prevTime == null) {
            onPersisted(trackId, safePos, nowMs)
            return false
        }
        val elapsed = nowMs - prevTime
        if (elapsed < intervalMs) return false
        val changed = trackId != lastTrackId || abs(safePos - lastPositionMs) >= minPositionDeltaMs
        if (!changed) return false
        onPersisted(trackId, safePos, nowMs)
        return true
    }

    fun reset() {
        lastSavedAtMs = null
        lastTrackId = null
        lastPositionMs = -1L
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 20_000L
        const val DEFAULT_MIN_DELTA_MS = 1_500L
    }
}
