package com.qinly.music.playback

import androidx.media3.common.PlaybackException
import com.qinly.music.data.Track

/**
 * 坏歌自动跳过与防循环策略（普通类，零全局可变单例，供 [PlaybackController] 持有并可纯 JVM 直测）。
 *
 * 并发与重入规则：
 * - 每次加载或切换曲目递增 `attemptId`，同一次尝试只计一次失败，过期回调直接丢弃；
 * - 仅可归因于单曲加载/解码的终态失败才计数（既有 401/403/404/410 直链刷新机会须由调用方先消耗）；
 * - 连续第 3 首失败、单首队列、单曲循环、队尾无候选或已试尽全部候选时立即停播，不改写原队列；
 * - 离线、全局断网、权限拒绝、音频焦点丢失、用户暂停或睡眠到期绝不连跳；
 * - 实际起播成功或用户主动选曲/切歌/重试/暂停后立即清零连败窗口。
 */
internal class PlaybackFailureSkipPolicy(
    private val maxConsecutiveFailures: Int = DEFAULT_MAX_CONSECUTIVE_FAILURES,
) {
    enum class FailureKind {
        TrackLoadOrDecode,
        Offline,
        NetworkUnavailable,
        PermissionDenied,
        AudioFocusLost,
        UserPausedOrSleep,
        OtherNonSkippable,
    }

    sealed interface ErrorTarget {
        data object CurrentTrack : ErrorTarget
        data class PreloadedNext(val trackId: String) : ErrorTarget
        data object StaleIgnore : ErrorTarget
    }

    sealed interface Decision {
        data object Ignore : Decision

        /** 中间跳过不写入终态 error，防止主界面触发连环报错提示。 */
        data class SkipTo(
            val targetIndex: Int,
            val targetTrackId: String,
            val advanceShuffle: Boolean,
            val consecutiveFailures: Int,
        ) : Decision

        data class Stop(
            val reason: String,
            val consecutiveFailures: Int,
            val stopCause: String,
        ) : Decision
    }

    private var currentAttemptId: Long = 0L
    private var lastHandledFailureAttemptId: Long = 0L
    private var consecutiveFailures: Int = 0
    private val failedTrackIds = linkedSetOf<String>()

    val currentAttempt: Long get() = currentAttemptId
    val failureCount: Int get() = consecutiveFailures

    /** 开启一次新的曲目播放尝试；自动跳过或直链刷新时保留已有连败计数，用户主动选曲时清零。 */
    fun beginAttempt(resetStreak: Boolean): Long {
        if (resetStreak) resetStreak()
        currentAttemptId += 1L
        return currentAttemptId
    }

    /** 仅在当前尝试实际起播后清零连败计数与已试失败集合。 */
    fun onPlaybackStarted(attemptId: Long) {
        if (attemptId == currentAttemptId) resetStreak()
    }

    /** 用户主动操作、暂停、清空或释放后清零连败窗口。 */
    fun resetStreak() {
        consecutiveFailures = 0
        failedTrackIds.clear()
    }

    /**
     * 对单曲终态失败做出跳过或停止决策。
     *
     * @param nextShuffleCandidate 随机模式下本轮随机序中位于当前项之后的下一首 ID（不跨轮循环）。
     */
    fun onTerminalFailure(
        attemptId: Long,
        reason: String,
        failureKind: FailureKind,
        queue: List<Track>,
        currentIndex: Int,
        mode: PlayMode,
        nextShuffleCandidate: String?,
        wantsPlayback: Boolean,
    ): Decision {
        if (attemptId != currentAttemptId || attemptId == lastHandledFailureAttemptId) {
            return Decision.Ignore
        }
        lastHandledFailureAttemptId = attemptId

        if (!wantsPlayback || failureKind != FailureKind.TrackLoadOrDecode) {
            val cause = if (!wantsPlayback) "NOT_PLAYING_INTENT" else failureKind.name
            resetStreak()
            return Decision.Stop(reason = reason, consecutiveFailures = 0, stopCause = cause)
        }

        val currentTrack = queue.getOrNull(currentIndex)
        if (currentTrack == null) {
            resetStreak()
            return Decision.Stop(reason = reason, consecutiveFailures = 0, stopCause = "EMPTY_QUEUE")
        }

        consecutiveFailures += 1
        failedTrackIds += currentTrack.id

        if (consecutiveFailures >= maxConsecutiveFailures) {
            val count = consecutiveFailures
            resetStreak()
            return Decision.Stop(reason = reason, consecutiveFailures = count, stopCause = "MAX_CONSECUTIVE_FAILURES")
        }

        if (mode == PlayMode.RepeatOne || queue.size <= 1) {
            val count = consecutiveFailures
            resetStreak()
            val cause = if (mode == PlayMode.RepeatOne) "REPEAT_ONE" else "SINGLE_TRACK"
            return Decision.Stop(reason = reason, consecutiveFailures = count, stopCause = cause)
        }

        val next = findNextUntriedCandidate(queue, currentIndex, mode, nextShuffleCandidate)
        if (next == null) {
            val count = consecutiveFailures
            resetStreak()
            return Decision.Stop(reason = reason, consecutiveFailures = count, stopCause = "EXHAUSTED")
        }

        return Decision.SkipTo(
            targetIndex = next.first,
            targetTrackId = next.second,
            advanceShuffle = mode == PlayMode.Shuffle,
            consecutiveFailures = consecutiveFailures,
        )
    }

    private fun findNextUntriedCandidate(
        queue: List<Track>,
        currentIndex: Int,
        mode: PlayMode,
        nextShuffleCandidate: String?,
    ): Pair<Int, String>? {
        val currentId = queue.getOrNull(currentIndex)?.id ?: return null
        return when (mode) {
            PlayMode.RepeatOne -> null
            PlayMode.Sequential -> {
                // 顺序模式遇到队尾立即停止，绝不回绕到队首循环试错。
                val nextIdx = currentIndex + 1
                if (nextIdx !in queue.indices) return null
                val track = queue[nextIdx]
                if (track.id == currentId || track.id in failedTrackIds) null else nextIdx to track.id
            }
            PlayMode.Shuffle -> {
                val nextId = nextShuffleCandidate ?: return null
                if (nextId == currentId || nextId in failedTrackIds) return null
                val nextIdx = queue.indexOfFirst { it.id == nextId }
                if (nextIdx !in queue.indices) null else nextIdx to nextId
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_CONSECUTIVE_FAILURES = 3

        /**
         * 评估全局网络是否可用：
         * - 缺少网络状态权限时保守返回 true，避免误杀单曲重试；
         * - 无活动网络、缺少 INTERNET 或网络未通过 VALIDATED 连通性校验时判定全局不可用，阻断盲目连跳。
         */
        fun isGlobalNetworkAvailable(
            permissionAvailable: Boolean,
            hasActiveNetwork: Boolean,
            hasInternetCapability: Boolean,
            hasValidatedCapability: Boolean,
        ): Boolean {
            if (!permissionAvailable) return true
            return hasActiveNetwork && hasInternetCapability && hasValidatedCapability
        }

        /**
         * 供 MediaSession ForwardingPlayer 在后台息屏跳歌异步取链期间维持活跃态：
         * 当且仅当时间线非空、playWhenReady=true 且正在过渡取链时将短暂 IDLE 映射为 BUFFERING；
         * 过渡结束、终态失败或用户暂停立即恢复底层真实状态，避免服务空转。
         */
        fun effectiveSessionPlaybackState(
            rawPlaybackState: Int,
            playWhenReady: Boolean,
            timelineEmpty: Boolean,
            transitioningForPlayback: Boolean,
        ): Int = if (
            transitioningForPlayback &&
            playWhenReady &&
            !timelineEmpty &&
            rawPlaybackState == androidx.media3.common.Player.STATE_IDLE
        ) {
            androidx.media3.common.Player.STATE_BUFFERING
        } else {
            rawPlaybackState
        }

        /** `onTaskRemoved` 停服决策：播放中或后台跳歌过渡期间保留服务，仅在空闲/已暂停时停服。 */
        fun shouldStopServiceOnTaskRemoved(playWhenReady: Boolean, transitioningForPlayback: Boolean): Boolean =
            !playWhenReady && !transitioningForPlayback

        /**
         * 恢复播放时判定是否必须重新解析/加载目标曲目：
         * - 播放器时间线保留的是上一首旧歌（防空时间线掉前台）或同曲刷新尚未拿到新直链时，
         *   必须走重新加载，绝不可直接 `prepare()` 误重播旧歌或过期直链。
         */
        fun shouldReloadOnResume(
            currentTrackId: String?,
            playerMediaId: String?,
            pendingResolveTrackId: String?,
            isResolving: Boolean,
        ): Boolean {
            if (currentTrackId == null || isResolving) return false
            return playerMediaId != currentTrackId || pendingResolveTrackId == currentTrackId
        }

        /** 取随机模式本轮顺序中位于当前曲目之后的下一首 ID；已到本轮末尾返回 null，避免回绕循环。 */
        fun peekShuffleNextInRound(shuffleOrder: List<String>, currentTrackId: String?): String? {
            if (currentTrackId == null || shuffleOrder.size < 2) return null
            val idx = shuffleOrder.indexOf(currentTrackId)
            return if (idx in 0 until shuffleOrder.lastIndex) shuffleOrder[idx + 1] else null
        }

        /**
         * 区分当前曲目错误、预载下一首错误与旧曲目/旧时间线过期回调：
         * - 仅当未处于在线解析等待中、具备播放意图、播放器已推进至双项窗口后一位（`playerCurrentIndex > 0` 且前一项等于当前曲目）、
         *   且当前媒体项等于 `GaplessQueuePlanner` 预测的合法下一首时，才确认为预载切入失败，杜绝错认旧时间线。
         */
        fun resolveErrorTarget(
            expectedCurrentId: String?,
            playerMediaId: String?,
            playerCurrentIndex: Int,
            previousWindowMediaId: String?,
            plannedPreloadedNextId: String?,
            isAwaitingOnlineResolve: Boolean = false,
            wantsPlayback: Boolean = true,
        ): ErrorTarget = when {
            isAwaitingOnlineResolve -> ErrorTarget.StaleIgnore
            expectedCurrentId == null || playerMediaId == null -> ErrorTarget.StaleIgnore
            playerMediaId == expectedCurrentId -> ErrorTarget.CurrentTrack
            wantsPlayback &&
                plannedPreloadedNextId != null &&
                playerCurrentIndex > 0 &&
                previousWindowMediaId == expectedCurrentId &&
                playerMediaId == plannedPreloadedNextId -> ErrorTarget.PreloadedNext(plannedPreloadedNextId)
            else -> ErrorTarget.StaleIgnore
        }

        fun classifyResolveFailure(
            offlineOnly: Boolean,
            networkConnected: Boolean,
            wantsPlayback: Boolean,
            audioFocusLost: Boolean,
            isLocalTrack: Boolean,
        ): FailureKind = when {
            audioFocusLost -> FailureKind.AudioFocusLost
            !wantsPlayback -> FailureKind.UserPausedOrSleep
            !isLocalTrack && offlineOnly -> FailureKind.Offline
            !isLocalTrack && !networkConnected -> FailureKind.NetworkUnavailable
            else -> FailureKind.TrackLoadOrDecode
        }

        fun classifyPlayerError(
            errorCode: Int,
            hasSecurityException: Boolean,
            offlineOnly: Boolean,
            networkConnected: Boolean,
            wantsPlayback: Boolean,
            audioFocusLost: Boolean,
            isNetworkMedia: Boolean,
        ): FailureKind = when {
            audioFocusLost -> FailureKind.AudioFocusLost
            !wantsPlayback -> FailureKind.UserPausedOrSleep
            hasSecurityException || errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
                FailureKind.PermissionDenied
            isNetworkMedia && offlineOnly -> FailureKind.Offline
            isNetworkMedia && !networkConnected -> FailureKind.NetworkUnavailable
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED && !networkConnected ->
                FailureKind.NetworkUnavailable
            isSkippableErrorCode(errorCode) -> FailureKind.TrackLoadOrDecode
            else -> FailureKind.OtherNonSkippable
        }

        internal fun isSkippableErrorCode(errorCode: Int): Boolean = when (errorCode) {
            // 仅将可归因于单曲加载、容器解析或该曲目解码失败的错误计入跳过；
            // AudioTrack 初始化/写入失败、解码器查询/初始化失败属于设备或音频输出异常，不连跳。
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> true
            else -> false
        }
    }
}
