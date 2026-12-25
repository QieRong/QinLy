package com.qinly.music.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFailureSkipPolicyTest {

    private fun track(id: String) = Track(id, "Song $id", "Artist", "Album", "3:00", source = TrackSource.Kuwo)

    @Test
    fun twoFailuresThenSuccessResetsStreakAndAllowsLaterSkip() {
        val policy = PlaybackFailureSkipPolicy()
        val queue = listOf(track("a"), track("b"), track("c"), track("d"))

        val a1 = policy.beginAttempt(resetStreak = true)
        val d1 = policy.onTerminalFailure(
            attemptId = a1,
            reason = "ERROR_CODE_IO_BAD_HTTP_STATUS",
            failureKind = PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
            queue = queue,
            currentIndex = 0,
            mode = PlayMode.Sequential,
            nextShuffleCandidate = null,
            wantsPlayback = true,
        )
        assertEquals(PlaybackFailureSkipPolicy.Decision.SkipTo(1, "b", false, 1), d1)

        // 切至第二首（不重置连败计数），先经历一次链接刷新重试也不清零连败计数
        val a2 = policy.beginAttempt(resetStreak = false)
        val a2Refresh = policy.beginAttempt(resetStreak = false)
        assertEquals(1, policy.failureCount)
        val d2 = policy.onTerminalFailure(
            attemptId = a2Refresh,
            reason = "NO_PLAY_URL",
            failureKind = PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
            queue = queue,
            currentIndex = 1,
            mode = PlayMode.Sequential,
            nextShuffleCandidate = null,
            wantsPlayback = true,
        )
        assertEquals(PlaybackFailureSkipPolicy.Decision.SkipTo(2, "c", false, 2), d2)
        // 旧尝试 a2 的迟到回调被直接过滤
        assertEquals(
            PlaybackFailureSkipPolicy.Decision.Ignore,
            policy.onTerminalFailure(
                a2, "STALE", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
                queue, 1, PlayMode.Sequential, null, true,
            ),
        )

        // 第三首成功实际起播后连败计数归零
        val a3 = policy.beginAttempt(resetStreak = false)
        policy.onPlaybackStarted(a3)
        assertEquals(0, policy.failureCount)

        // 起播成功后后续再坏歌重新从 1 计数并可正常跳过
        val a3FailLater = policy.beginAttempt(resetStreak = false)
        val d3 = policy.onTerminalFailure(
            a3FailLater, "ERROR_CODE_DECODING_FAILED", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
            queue, 2, PlayMode.Sequential, null, true,
        )
        assertEquals(PlaybackFailureSkipPolicy.Decision.SkipTo(3, "d", false, 1), d3)
    }

    @Test
    fun threeConsecutiveFailuresStopImmediatelyAndDeduplicateRepeatedCallback() {
        val policy = PlaybackFailureSkipPolicy()
        val queue = listOf(track("a"), track("b"), track("c"), track("d"))

        val a1 = policy.beginAttempt(resetStreak = true)
        assertTrue(
            policy.onTerminalFailure(
                a1, "BAD_1", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
                queue, 0, PlayMode.Sequential, null, true,
            ) is PlaybackFailureSkipPolicy.Decision.SkipTo,
        )
        // 同一 attemptId 重复回调仅计一次
        assertEquals(
            PlaybackFailureSkipPolicy.Decision.Ignore,
            policy.onTerminalFailure(
                a1, "BAD_1_DUP", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
                queue, 0, PlayMode.Sequential, null, true,
            ),
        )

        val a2 = policy.beginAttempt(resetStreak = false)
        assertTrue(
            policy.onTerminalFailure(
                a2, "BAD_2", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
                queue, 1, PlayMode.Sequential, null, true,
            ) is PlaybackFailureSkipPolicy.Decision.SkipTo,
        )

        val a3 = policy.beginAttempt(resetStreak = false)
        val d3 = policy.onTerminalFailure(
            a3, "BAD_3", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
            queue, 2, PlayMode.Sequential, null, true,
        )
        assertEquals(PlaybackFailureSkipPolicy.Decision.Stop("BAD_3", 3, "MAX_CONSECUTIVE_FAILURES"), d3)
        assertEquals(0, policy.failureCount)
    }

    @Test
    fun tailOfQueueSingleTrackRepeatOneAndExhaustedShuffleStopWithoutLooping() {
        val queue = listOf(track("a"), track("b"))

        // 队尾无候选直接停止，不绕回索引 0
        val tailPolicy = PlaybackFailureSkipPolicy()
        val tailAttempt = tailPolicy.beginAttempt(true)
        assertEquals(
            PlaybackFailureSkipPolicy.Decision.Stop("ERR", 1, "EXHAUSTED"),
            tailPolicy.onTerminalFailure(
                tailAttempt, "ERR", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
                queue, 1, PlayMode.Sequential, null, true,
            ),
        )

        // 单首队列提前停止
        val singlePolicy = PlaybackFailureSkipPolicy()
        val singleAttempt = singlePolicy.beginAttempt(true)
        assertEquals(
            PlaybackFailureSkipPolicy.Decision.Stop("ERR", 1, "SINGLE_TRACK"),
            singlePolicy.onTerminalFailure(
                singleAttempt, "ERR", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
                listOf(track("only")), 0, PlayMode.Sequential, null, true,
            ),
        )

        // 单曲循环绝不无限重试或跳歌
        val repeatPolicy = PlaybackFailureSkipPolicy()
        val repeatAttempt = repeatPolicy.beginAttempt(true)
        assertEquals(
            PlaybackFailureSkipPolicy.Decision.Stop("ERR", 1, "REPEAT_ONE"),
            repeatPolicy.onTerminalFailure(
                repeatAttempt, "ERR", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
                queue, 0, PlayMode.RepeatOne, null, true,
            ),
        )

        // 随机模式按本轮随机序前进，本轮队尾或已试尽直接停止
        val shufflePolicy = PlaybackFailureSkipPolicy()
        val order = listOf("a", "b")
        assertEquals("b", PlaybackFailureSkipPolicy.peekShuffleNextInRound(order, "a"))
        assertNull(PlaybackFailureSkipPolicy.peekShuffleNextInRound(order, "b"))

        val s1 = shufflePolicy.beginAttempt(true)
        assertEquals(
            PlaybackFailureSkipPolicy.Decision.SkipTo(1, "b", advanceShuffle = true, consecutiveFailures = 1),
            shufflePolicy.onTerminalFailure(
                s1, "ERR1", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
                queue, 0, PlayMode.Shuffle, "b", true,
            ),
        )
        val s2 = shufflePolicy.beginAttempt(false)
        assertEquals(
            PlaybackFailureSkipPolicy.Decision.Stop("ERR2", 2, "EXHAUSTED"),
            shufflePolicy.onTerminalFailure(
                s2, "ERR2", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
                queue, 1, PlayMode.Shuffle, null, true,
            ),
        )
    }

    @Test
    fun offlineGlobalDisconnectPermissionFocusLossUserPauseAndDeviceErrorsNeverSkip() {
        val queue = listOf(track("a"), track("b"), track("c"))
        val policy = PlaybackFailureSkipPolicy()

        // 全局网络可用性：未验证网络判不可用；权限缺失保守返回可用
        assertTrue(PlaybackFailureSkipPolicy.isGlobalNetworkAvailable(true, true, true, true))
        assertFalse(PlaybackFailureSkipPolicy.isGlobalNetworkAvailable(true, true, true, false))
        assertFalse(PlaybackFailureSkipPolicy.isGlobalNetworkAvailable(true, false, false, false))
        assertTrue(PlaybackFailureSkipPolicy.isGlobalNetworkAvailable(false, false, false, false))

        // 设备级音频输出与解码器查询/初始化错误不可归因于单曲，严禁误跳三首
        val deviceErrors = listOf(
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        )
        for (code in deviceErrors) {
            val kind = PlaybackFailureSkipPolicy.classifyPlayerError(
                errorCode = code,
                hasSecurityException = false,
                offlineOnly = false,
                networkConnected = true,
                wantsPlayback = true,
                audioFocusLost = false,
                isNetworkMedia = true,
            )
            assertEquals(PlaybackFailureSkipPolicy.FailureKind.OtherNonSkippable, kind)
            val attempt = policy.beginAttempt(true)
            assertTrue(
                policy.onTerminalFailure(attempt, "DEV_$code", kind, queue, 0, PlayMode.Sequential, null, true)
                    is PlaybackFailureSkipPolicy.Decision.Stop,
            )
        }

        // 离线、全局断网、权限拒绝、音频焦点丢失与用户暂停全部不连跳
        assertEquals(
            PlaybackFailureSkipPolicy.FailureKind.Offline,
            PlaybackFailureSkipPolicy.classifyResolveFailure(true, true, true, false, isLocalTrack = false),
        )
        assertEquals(
            PlaybackFailureSkipPolicy.FailureKind.NetworkUnavailable,
            PlaybackFailureSkipPolicy.classifyResolveFailure(false, false, true, false, isLocalTrack = false),
        )
        assertEquals(
            PlaybackFailureSkipPolicy.FailureKind.PermissionDenied,
            PlaybackFailureSkipPolicy.classifyPlayerError(
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED, hasSecurityException = true,
                offlineOnly = false, networkConnected = true, wantsPlayback = true, audioFocusLost = false, isNetworkMedia = false,
            ),
        )
        assertEquals(
            PlaybackFailureSkipPolicy.FailureKind.AudioFocusLost,
            PlaybackFailureSkipPolicy.classifyPlayerError(
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, hasSecurityException = false,
                offlineOnly = false, networkConnected = true, wantsPlayback = true, audioFocusLost = true, isNetworkMedia = true,
            ),
        )
        val pausedAttempt = policy.beginAttempt(true)
        assertEquals(
            PlaybackFailureSkipPolicy.Decision.Stop("PAUSED", 0, "NOT_PLAYING_INTENT"),
            policy.onTerminalFailure(
                pausedAttempt, "PAUSED", PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode,
                queue, 0, PlayMode.Sequential, null, wantsPlayback = false,
            ),
        )
    }

    @Test
    fun preloadedErrorTargetSessionTransitionStateAndResumeReloadGuardWorkTogether() {
        val queue = listOf(track("a"), track("b"), track("c"))
        val plannedNext = GaplessQueuePlanner.predictNext(queue, 0, PlayMode.Sequential, null, false, false)?.track?.id
        assertEquals("b", plannedNext)

        // 错误目标区分：
        // 1. 当前曲目错误
        assertEquals(
            PlaybackFailureSkipPolicy.ErrorTarget.CurrentTrack,
            PlaybackFailureSkipPolicy.resolveErrorTarget("a", "a", playerCurrentIndex = 0, previousWindowMediaId = null, plannedPreloadedNextId = plannedNext),
        )
        // 2. 双项窗口 [a(0), b(1)] 真正推进到预载下一首 b(1) 后失败 -> 识别为 PreloadedNext("b")
        assertEquals(
            PlaybackFailureSkipPolicy.ErrorTarget.PreloadedNext("b"),
            PlaybackFailureSkipPolicy.resolveErrorTarget("a", "b", playerCurrentIndex = 1, previousWindowMediaId = "a", plannedPreloadedNextId = plannedNext),
        )
        // 3. 旧时间线残留（curIdx == 0 或前一项不是当前曲目 a），即使恰好与 plannedNext 同 ID 也不错认
        assertEquals(
            PlaybackFailureSkipPolicy.ErrorTarget.StaleIgnore,
            PlaybackFailureSkipPolicy.resolveErrorTarget("a", "b", playerCurrentIndex = 0, previousWindowMediaId = null, plannedPreloadedNextId = plannedNext),
        )
        assertEquals(
            PlaybackFailureSkipPolicy.ErrorTarget.StaleIgnore,
            PlaybackFailureSkipPolicy.resolveErrorTarget("a", "b", playerCurrentIndex = 1, previousWindowMediaId = "other", plannedPreloadedNextId = plannedNext),
        )
        // 4. 非播放意图或在线解析中旧流晚到 -> 一律过滤
        assertEquals(
            PlaybackFailureSkipPolicy.ErrorTarget.StaleIgnore,
            PlaybackFailureSkipPolicy.resolveErrorTarget("a", "b", playerCurrentIndex = 1, previousWindowMediaId = "a", plannedPreloadedNextId = plannedNext, wantsPlayback = false),
        )
        assertEquals(
            PlaybackFailureSkipPolicy.ErrorTarget.StaleIgnore,
            PlaybackFailureSkipPolicy.resolveErrorTarget("a", "a", playerCurrentIndex = 0, previousWindowMediaId = null, plannedPreloadedNextId = null, isAwaitingOnlineResolve = true),
        )

        // 本地曲目缺 URI 首次点播（playIntent=true）：即使此前播放器暂停，按显式意图仍归类为单曲失败可跳过下一首
        val localMissingKind = PlaybackFailureSkipPolicy.classifyResolveFailure(
            offlineOnly = true,
            networkConnected = false,
            wantsPlayback = true,
            audioFocusLost = false,
            isLocalTrack = true,
        )
        assertEquals(PlaybackFailureSkipPolicy.FailureKind.TrackLoadOrDecode, localMissingKind)

        // 后台跳歌过渡期间：时间线非空且 playWhenReady=true 时向 MediaSession 暴露 BUFFERING；空时间线或停播即还原 IDLE
        assertEquals(
            Player.STATE_BUFFERING,
            PlaybackFailureSkipPolicy.effectiveSessionPlaybackState(
                rawPlaybackState = Player.STATE_IDLE,
                playWhenReady = true,
                timelineEmpty = false,
                transitioningForPlayback = true,
            ),
        )
        assertEquals(
            Player.STATE_IDLE,
            PlaybackFailureSkipPolicy.effectiveSessionPlaybackState(
                rawPlaybackState = Player.STATE_IDLE,
                playWhenReady = true,
                timelineEmpty = true,
                transitioningForPlayback = true,
            ),
        )
        assertEquals(
            Player.STATE_IDLE,
            PlaybackFailureSkipPolicy.effectiveSessionPlaybackState(
                rawPlaybackState = Player.STATE_IDLE,
                playWhenReady = false,
                timelineEmpty = false,
                transitioningForPlayback = false,
            ),
        )

        // onTaskRemoved：播放或过渡期间保活，停播后正常停服
        assertFalse(PlaybackFailureSkipPolicy.shouldStopServiceOnTaskRemoved(playWhenReady = true, transitioningForPlayback = false))
        assertFalse(PlaybackFailureSkipPolicy.shouldStopServiceOnTaskRemoved(playWhenReady = false, transitioningForPlayback = true))
        assertTrue(PlaybackFailureSkipPolicy.shouldStopServiceOnTaskRemoved(playWhenReady = false, transitioningForPlayback = false))

        // 暂停/恢复不误重播旧歌或过期直链：
        // 1. 切到 B 期间时间线保留旧歌 A，用户暂停后再点恢复 -> 必须重载 B
        assertTrue(PlaybackFailureSkipPolicy.shouldReloadOnResume("b", "a", "b", isResolving = false))
        // 2. 同曲 A 403 刷新被暂停后再点恢复 -> pendingResolveTrackId == A，必须重载新直链而非 prepare 旧直链
        assertTrue(PlaybackFailureSkipPolicy.shouldReloadOnResume("a", "a", "a", isResolving = false))
        // 3. 正在解析中点恢复 -> 不重复发起加载，交由解析回调继续
        assertFalse(PlaybackFailureSkipPolicy.shouldReloadOnResume("b", "a", "b", isResolving = true))
        // 4. 已加载完成的正常曲目暂停后恢复 -> 直接续播不重载
        assertFalse(PlaybackFailureSkipPolicy.shouldReloadOnResume("a", "a", null, isResolving = false))
    }
}
