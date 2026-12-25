package com.qinly.music.playback

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.RecentTracks
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 全应用唯一的播放器持有者。
 * 迷你播放器、全屏播放页、队列与系统媒体会话共享同一份状态，由 PlaybackService 管理生命周期。
 */
object PlaybackController {

    private const val TICK_MS = 100L

    private var player: ExoPlayer? = null
    private var appContext: Context? = null
    private var restored = false
    private var pendingAction: (() -> Unit)? = null
    private val shuffle = ShuffleRound()
    private val fader = VolumeFadeController()
    private val checkpoint = PlaybackCheckpointTracker()
    private val failureSkip = PlaybackFailureSkipPolicy()
    private var refreshedLink = false
    private var appliedWakeMode = C.WAKE_MODE_LOCAL
    private var audioFocusLost = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mediaLoader = PlaybackMediaLoader(scope)
    private var currentResolvedUri: String? = null

    private val _transitioningForPlayback = MutableStateFlow(false)
    internal val transitioningForPlayback: StateFlow<Boolean> = _transitioningForPlayback.asStateFlow()
    internal val isTransitioningForPlayback: Boolean get() = _transitioningForPlayback.value

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    /** 高频进度流（100ms 刷新），与低频 [state] 解耦避免普通列表/设置页随进度高频重组。 */
    private val _position = MutableStateFlow(PlaybackPosition())
    val position: StateFlow<PlaybackPosition> = _position.asStateFlow()

    private val replayGain = ReplayGainCoordinator(scope) { result ->
        if (_state.value.replayGain != result) {
            _state.value = _state.value.copy(replayGain = result)
        }
    }
    private val gapless = GaplessWindowController(scope, replayGain)

    /** 可选锁屏/蓝牙 AVRCP 实时单行歌词，由 PlaybackService 叠加到 MediaMetadata.subtitle。 */
    private val _systemLyricLine = MutableStateFlow<String?>(null)
    val systemLyricLine: StateFlow<String?> = _systemLyricLine.asStateFlow()

    fun updateSystemLyric(line: String?) {
        val cleaned = line?.trim()?.takeIf { it.isNotEmpty() }
        if (_systemLyricLine.value != cleaned) {
            _systemLyricLine.value = cleaned
        }
    }

    internal fun canDirectPrepareSessionPlayer(): Boolean {
        val current = _state.value; val p = player ?: return false
        return current.error == null && !mediaLoader.isResolving &&
            !PlaybackFailureSkipPolicy.shouldReloadOnResume(current.current?.id, p.currentMediaItem?.mediaId, mediaLoader.pendingResolveTrackId, false)
    }

    private fun clearPendingPlayback() {
        mediaLoader.cancelResolve(); setTransitioning(false); failureSkip.resetStreak(); syncWakeMode(activePlayback = false)
    }

    private fun setTransitioning(active: Boolean) {
        if (_transitioningForPlayback.value != active) _transitioningForPlayback.value = active
    }

    /** 按解析后实际媒体来源切换同一 ExoPlayer 实例的唤醒模式，绝不重建播放器或叠加常驻锁。 */
    private fun syncWakeMode(activePlayback: Boolean) {
        val p = player ?: return
        val target = PlaybackWakeModePolicy.resolveWakeMode(currentResolvedUri, _state.value.current?.source, activePlayback)
        if (appliedWakeMode != target) {
            appliedWakeMode = target
            p.setWakeMode(target)
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    internal fun init(context: Context): ExoPlayer {
        player?.let { return it }
        val app = context.applicationContext
        appContext = app
        Downloader.cleanupStalePartsAsync(app)
        AudioEffectsEngine.init(app)
        replayGain.attach(app)
        appliedWakeMode = C.WAKE_MODE_LOCAL
        val p = PlaybackSessionHelper.buildExoPlayer(app, replayGain.processor, playerListener())
        player = p
        AudioEffectsEngine.attachToSession(p.audioSessionId)
        AudioRouteMonitor.start(app)
        val savedMode = AppPrefs.readMode(app)
        _state.value = PlaybackState(mode = PlayMode.entries.firstOrNull { it.name == savedMode } ?: PlayMode.Sequential)
        applyRepeatMode()
        return p
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun playerListener() = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updatePosition()
            _state.value = _state.value.copy(isPlaying = isPlaying)
            if (isPlaying) {
                val track = _state.value.current
                if (track != null && player?.currentMediaItem?.mediaId == track.id) {
                    // 曲目实际起播成功后才清零连败窗口并退出过渡态，避免准备阶段误清零。
                    setTransitioning(false)
                    failureSkip.onPlaybackStarted(failureSkip.currentAttempt)
                    syncWakeMode(activePlayback = true)
                    appContext?.let { RecentTracks.record(it, track) }
                }
                AudioRouteMonitor.refresh()
                startTicker()
            } else {
                stopTicker()
                updateSystemLyric(null)
                if (!isTransitioningForPlayback) syncWakeMode(activePlayback = false)
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            AudioEffectsEngine.attachToSession(audioSessionId)
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) updatePosition()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                handleGaplessAutoTransition(mediaItem?.mediaId)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val p = player ?: return
            if (p.currentMediaItem?.mediaId != _state.value.current?.id) return
            when (playbackState) {
                Player.STATE_READY -> {
                    updatePosition()
                    if (!_state.value.lyricsMetadataReady) {
                        _state.value = _state.value.copy(lyricsMetadataReady = true)
                    }
                    if (p.playWhenReady) syncWakeMode(activePlayback = true)
                    syncGaplessNext()
                }
                Player.STATE_ENDED -> {
                    if (shouldContinue() && advance(1)) return
                    setTransitioning(false)
                    updatePosition()
                    pause()
                    syncWakeMode(activePlayback = false)
                    persist()
                }
                else -> Unit
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                audioFocusLost = false
                return
            }
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) audioFocusLost = true
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) AudioRouteMonitor.onNoisyPause()
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST ||
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
            ) {
                // 外部暂停、失焦或拔耳机立即取消残余微淡入/淡出并复原音量，防止下次恢复静音或迟到暂停。
                stopFade()
                clearPendingPlayback()
            }
            updatePosition()
            persist()
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) =
            syncSpeedFromSession(playbackParameters.speed)

        override fun onPlayerError(error: PlaybackException) = handlePlayerError(error)

        override fun onTracksChanged(tracks: Tracks) {
            val p = player ?: return
            val track = _state.value.current ?: return
            if (p.currentMediaItem?.mediaId != track.id) return
            val extractedSpec = PlaybackSessionHelper.extractAudioSpec(tracks)
            _state.value = _state.value.copy(
                embeddedLyrics = PlaybackSessionHelper.extractEmbeddedLyrics(tracks, track),
                audioSpec = extractedSpec ?: _state.value.audioSpec,
            )
            replayGain.onTracksMetadata(track.id, tracks, currentResolvedUri ?: track.uri)
            if (extractedSpec?.bitrateBps == null && extractedSpec?.bitDepth == null) {
                mediaLoader.probeLocalSpecFallback(appContext, track, extractedSpec, { _state.value.current?.id == it }) { merged ->
                    _state.value = _state.value.copy(audioSpec = merged)
                }
            }
        }
    }

    private fun handlePlayerError(error: PlaybackException) {
        val p = player ?: return
        val s = _state.value
        val curIdx = p.currentMediaItemIndex
        val prevId = if (curIdx > 0 && curIdx - 1 < p.mediaItemCount) p.getMediaItemAt(curIdx - 1).mediaId else null
        val plannedNextId = GaplessQueuePlanner.predictNext(
            s.queue, s.index, s.mode, if (s.mode == PlayMode.Shuffle) shuffle.peekNext() else null, SleepTimer.isDue, fader.pausePending,
        )?.track?.id
        val awaiting = mediaLoader.isResolving && mediaLoader.pendingResolveTrackId == s.current?.id
        when (val target = PlaybackFailureSkipPolicy.resolveErrorTarget(
            s.current?.id, p.currentMediaItem?.mediaId, curIdx, prevId, plannedNextId, awaiting, shouldContinue() && !audioFocusLost,
        )) {
            PlaybackFailureSkipPolicy.ErrorTarget.StaleIgnore -> return
            is PlaybackFailureSkipPolicy.ErrorTarget.PreloadedNext -> {
                // 预载下一首提前切入失败时对齐至该曲目再交由统一跳过策略，防止后台无缝连播卡死。
                clearPreloadedNext()
                val badIdx = s.queue.indexOfFirst { it.id == target.trackId }.takeIf { it in s.queue.indices } ?: return
                if (s.mode == PlayMode.Shuffle) shuffle.select(target.trackId)
                _state.value = withShufflePreview(s.copy(index = badIdx))
                val badTrack = s.queue[badIdx]
                val uri = badTrack.uri ?: gapless.peekResolvedUri(badTrack.id)
                handleTrackFailure(failureSkip.beginAttempt(false), error.errorCodeName, PlaybackSessionHelper.classifyPlayerFailure(appContext, error, uri, badTrack, shouldContinue(), audioFocusLost))
            }
            PlaybackFailureSkipPolicy.ErrorTarget.CurrentTrack -> {
                val track = s.current ?: return
                clearPreloadedNext()
                if (PlaybackSessionHelper.shouldRefreshLink(track, error, refreshedLink)) {
                    refreshedLink = true
                    loadCurrent(shouldContinue(), p.currentPosition, refresh = true, resetFailureStreak = false)
                    return
                }
                handleTrackFailure(failureSkip.currentAttempt, error.errorCodeName, PlaybackSessionHelper.classifyPlayerFailure(appContext, error, currentResolvedUri, track, shouldContinue(), audioFocusLost))
            }
        }
    }

    /** 在 MediaSession 建立完成后恢复上次播放记录或消费冷启动期间的待播意图。 */
    internal fun restoreIfNeeded() {
        if (restored) return
        val app = appContext ?: return
        if (player == null) return
        restored = true
        pendingAction?.let { action ->
            pendingAction = null
            action()
            return
        }
        val restoredSession = PlaybackSessionHelper.restoreSession(app) ?: return
        val (queue, cursor) = restoredSession
        _state.value = _state.value.copy(queue = queue, index = cursor.first)
        resetShuffle()
        loadCurrent(play = false, positionMs = cursor.second)
    }

    fun persist(queueChanged: Boolean = false) {
        val ctx = appContext ?: return
        val writeQueue = queueChanged || mediaLoader.hasPendingQueueSave
        mediaLoader.cancelQueueSave()
        PlaybackSessionHelper.persistSnapshot(ctx, _state.value, player, _position.value, writeQueue, checkpoint)
    }

    fun play(track: Track, queue: List<Track>) {
        if (player == null) { pendingAction = { play(track, queue) }; return }
        val idx = queue.indexOfFirst { it.id == track.id }.takeIf { it >= 0 } ?: return
        if (_state.value.queue == queue) { playAt(idx); return }
        _state.value = _state.value.copy(queue = queue, index = idx)
        resetShuffle(); loadCurrent(play = true); persist(queueChanged = true)
    }

    fun playNext(track: Track): Boolean {
        val activePlayer = player ?: return false
        val before = _state.value
        if (before.current?.id == track.id) return false
        if (before.hasQueue) {
            val (queue, index, existed) = PlaybackSessionHelper.insertPlayNext(before.queue, before.index, track)
            if (before.mode == PlayMode.Shuffle) shuffle.queueNext(track.id) else if (!existed) shuffle.append(track.id)
            _state.value = withShufflePreview(before.copy(queue = queue, index = index))
            syncGaplessNext()
        } else {
            activePlayer.pause()
            _state.value = before.copy(queue = listOf(track), index = 0)
            resetShuffle(); loadCurrent(play = false)
        }
        persist(queueChanged = true)
        return true
    }

    fun playShuffled(queue: List<Track>) {
        if (queue.isEmpty()) return
        if (player == null) { pendingAction = { playShuffled(queue) }; return }
        _state.value = _state.value.copy(mode = PlayMode.Shuffle, queue = queue, index = queue.indices.random())
        applyRepeatMode(); resetShuffle(); loadCurrent(play = true); persist(queueChanged = true)
    }

    fun playSequential(queue: List<Track>) {
        val first = queue.firstOrNull() ?: return
        if (player == null) { pendingAction = { playSequential(queue) }; return }
        _state.value = _state.value.copy(mode = PlayMode.Sequential)
        applyRepeatMode(); resetShuffle(); play(first, queue); persist()
    }

    fun toggle() {
        val p = player ?: return
        if (p.playWhenReady && !fader.pausePending) pause() else resume()
    }

    private fun shouldContinue(): Boolean = PlaybackSessionHelper.shouldContinue(
        playWhenReady = player?.playWhenReady == true,
        pausePending = fader.pausePending,
        sleepDue = SleepTimer.isDue,
    )

    fun resume() {
        val p = player ?: return
        val current = _state.value
        if (!current.hasQueue) return
        audioFocusLost = false
        failureSkip.resetStreak()
        val resumePos = PlaybackSessionHelper.effectiveResumePositionMs(current.current?.id, current.positionMs, _position.value)
        if (current.error != null) {
            loadCurrent(play = true, positionMs = resumePos, refresh = true)
            return
        }
        val needsLoad = PlaybackFailureSkipPolicy.shouldReloadOnResume(
            current.current?.id, p.currentMediaItem?.mediaId, mediaLoader.pendingResolveTrackId, mediaLoader.isResolving,
        )
        if (needsLoad) { loadCurrent(play = true, positionMs = resumePos); return }
        if (mediaLoader.isResolving) {
            // 正在异步解析目标新曲时仅恢复待播意图，绝不 prepare() 时间线里残留的旧曲。
            setTransitioning(true); p.playWhenReady = true; syncWakeMode(true)
            return
        }
        // 重复 play/setPlayWhenReady(true) 幂等：已在正常出声播放且无待淡出时不重走微淡入，不影响取消淡出与重试。
        if (p.isPlaying && !fader.pausePending && p.playbackState == Player.STATE_READY) {
            syncWakeMode(activePlayback = true)
            return
        }
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        syncWakeMode(activePlayback = true)
        playWithOptionalFade(p)
        syncGaplessNext()
    }

    private fun playWithOptionalFade(p: ExoPlayer) {
        val useFade = appContext?.let(AppPrefs::microFade) == true
        if (useFade) fader.microFadeIn(scope, p) else {
            stopFade()
            p.play()
        }
    }

    fun playAt(trackId: String) = playAt(_state.value.queue.indexOfFirst { it.id == trackId })

    private fun playAt(index: Int) {
        val s = _state.value
        val track = s.queue.getOrNull(index) ?: return
        if (index == s.index) {
            if (player?.playWhenReady == false) toggle()
        } else {
            if (s.mode == PlayMode.Shuffle) shuffle.select(track.id)
            select(index)
        }
    }

    fun next() { advance(1) }

    fun previous() { advance(-1) }

    /** 循环切换播放模式（列表循环 ↔ 单曲循环 ↔ 随机播放），返回最新模式供界面提示。 */
    fun cycleMode(): PlayMode {
        val mode = PlayMode.entries[(_state.value.mode.ordinal + 1) % PlayMode.entries.size]
        val current = _state.value
        if (mode == PlayMode.Shuffle) shuffle.resume(current.queue.map { it.id }, current.current?.id)
        _state.value = withShufflePreview(current.copy(mode = mode))
        applyRepeatMode()
        syncGaplessNext()
        persist()
        return mode
    }

    private fun applyRepeatMode() {
        player?.repeatMode = if (_state.value.mode == PlayMode.RepeatOne) {
            Player.REPEAT_MODE_ONE
        } else {
            Player.REPEAT_MODE_OFF
        }
    }

    private fun resetShuffle() {
        val s = _state.value
        if (s.mode == PlayMode.Shuffle) shuffle.reset(s.queue.map { it.id }, s.current?.id)
        else shuffle.reset(emptyList(), null)
        _state.value = withShufflePreview(s)
    }

    private fun withShufflePreview(state: PlaybackState): PlaybackState =
        PlaybackSessionHelper.withShufflePreview(state, shuffle)

    private fun advance(delta: Int): Boolean {
        val s = _state.value
        val target = if (s.mode == PlayMode.Shuffle) {
            val id = if (delta > 0) shuffle.next() else shuffle.previous()
            s.queue.indexOfFirst { it.id == id }
        } else {
            // 列表循环：队尾下一首回第一首，第一首上一首回队尾。
            PlaybackSessionHelper.nextLoopIndex(s.queue.size, s.index, delta)
        }
        if (target !in s.queue.indices) return false
        select(target)
        return true
    }

    private fun select(index: Int) {
        _state.value = withShufflePreview(_state.value.copy(index = index))
        loadCurrent(play = true)
        persist()
    }

    private fun loadCurrent(play: Boolean, positionMs: Long = 0L, refresh: Boolean = false, resetFailureStreak: Boolean = true) {
        val p = player ?: return
        val s = _state.value
        val track = s.current ?: return
        stopFade(); updateSystemLyric(null); refreshedLink = refresh
        if (play) audioFocusLost = false
        val attemptId = failureSkip.beginAttempt(resetStreak = resetFailureStreak && !refresh)
        gapless.clearPreloaded(null); mediaLoader.cancelAll()
        val initialUri = track.uri
        currentResolvedUri = initialUri
        val rgResult = replayGain.onTrackActivated(track.id, initialUri)
        _state.value = s.copy(
            positionMs = positionMs, durationMs = track.durationMs, canSeek = false, error = null,
            embeddedLyrics = null, lyricsMetadataReady = false, audioSpec = null, replayGain = rgResult,
        )
        _position.value = PlaybackPosition(track.id, positionMs, track.durationMs, canSeek = false)
        val known = track.uri
        if (known != null || track.source == TrackSource.Local) {
            if (!play) p.pause()
            setTransitioning(play); syncWakeMode(activePlayback = play)
            val loaded = loadWith(known, positionMs, attemptId, playIntent = play)
            // 仅在目标曲目真实装入且仍是本次尝试时才起播；若缺 URI 已触发跳过/停播，绝不误播旧项。
            if (loaded && play && attemptId == failureSkip.currentAttempt && _state.value.error == null) {
                playWithOptionalFade(p)
            } else if (!play) {
                setTransitioning(false)
            }
            return
        }
        if (!play) {
            mediaLoader.clearPendingResolve(); setTransitioning(false); p.pause(); p.clearMediaItems(); syncWakeMode(activePlayback = false)
            return
        }
        val ctx = appContext ?: return
        // 先标记过渡态再调 p.stop()，避免 stop 同步触发 STATE_IDLE 瞬间误撤后台前台会话。
        setTransitioning(true); syncWakeMode(activePlayback = true)
        mediaLoader.prepareOnlineTransition(p, track.id)
        mediaLoader.launchResolve(
            ctx, track, refresh,
            isStillValid = { attemptId == failureSkip.currentAttempt && _state.value.current?.id == track.id },
        ) { uri, localUri ->
            if (uri == null) {
                handleTrackFailure(attemptId, "NO_PLAY_URL", PlaybackSessionHelper.classifyResolveFailure(ctx, false, shouldContinue(), audioFocusLost))
                return@launchResolve
            }
            if (!shouldContinue() || audioFocusLost) {
                setTransitioning(false); syncWakeMode(activePlayback = false)
                return@launchResolve
            }
            currentResolvedUri = uri
            if (localUri != null) replayGain.onTrackActivated(track.id, localUri)
            syncWakeMode(activePlayback = true)
            loadWith(uri, positionMs, attemptId, playIntent = true)
        }
    }

    /** 统一处理单曲终态失败：按策略决定静默跳至下一首或仅上报一次终态错误。 */
    private fun handleTrackFailure(
        attemptId: Long,
        reason: String,
        kind: PlaybackFailureSkipPolicy.FailureKind,
        wantsPlaybackOverride: Boolean? = null,
    ) {
        val s = _state.value
        val nextShuffle = if (s.mode == PlayMode.Shuffle) {
            PlaybackFailureSkipPolicy.peekShuffleNextInRound(shuffle.playbackOrder, s.current?.id)
        } else null
        val wantsPlayback = (wantsPlaybackOverride ?: shouldContinue()) && !audioFocusLost
        when (val decision = failureSkip.onTerminalFailure(
            attemptId, reason, kind, s.queue, s.index, s.mode, nextShuffle, wantsPlayback,
        )) {
            PlaybackFailureSkipPolicy.Decision.Ignore -> Unit
            is PlaybackFailureSkipPolicy.Decision.SkipTo -> {
                if (decision.advanceShuffle) {
                    if (shuffle.next() != decision.targetTrackId) shuffle.select(decision.targetTrackId)
                }
                _state.value = withShufflePreview(s.copy(index = decision.targetIndex, error = null))
                loadCurrent(play = true, resetFailureStreak = false)
                persist()
            }
            is PlaybackFailureSkipPolicy.Decision.Stop -> playbackFailed(decision.reason)
        }
    }

    /** 睡眠定时到期前主动移除已预载的下一首，确保淡出期间绝不自动越界续播。 */
    internal fun onSleepTimerDue() = clearPreloadedNext()

    internal fun onSleepTimerChanged() = syncGaplessNext()

    private fun clearPreloadedNext() = gapless.clearPreloaded(player)

    private fun syncGaplessNext() {
        val s = _state.value
        gapless.syncNext(appContext, player, s, if (s.mode == PlayMode.Shuffle) shuffle.peekNext() else null, SleepTimer.isDue, fader.pausePending) { p, id ->
            player === p && _state.value.current?.id == id
        }
    }

    /** 处理 ExoPlayer 原生无缝自动衔接：同步索引、随机游标、封面、ReplayGain 与落盘，不触发微淡入。 */
    private fun handleGaplessAutoTransition(newMediaId: String?) {
        val p = player ?: return
        val s = _state.value
        when (val result = GaplessQueuePlanner.resolveAutoTransition(
            s.queue, s.index, s.mode, if (s.mode == PlayMode.Shuffle) shuffle.peekNext() else null,
            newMediaId, SleepTimer.isDue, fader.pausePending,
        )) {
            GaplessQueuePlanner.AutoTransitionResult.AbortAndPause -> {
                clearPreloadedNext(); stopFade(); setTransitioning(false); p.pause(); syncWakeMode(false); persist()
            }
            GaplessQueuePlanner.AutoTransitionResult.Ignore -> Unit
            is GaplessQueuePlanner.AutoTransitionResult.AdvanceTo -> {
                if (result.advanceShuffle) shuffle.next() else if (result.syncShuffleToId != null) shuffle.select(result.syncShuffleToId)
                gapless.trimPlayedPrefix(p); mediaLoader.cancelAll(); mediaLoader.clearPendingResolve(); refreshedLink = false
                val attemptId = failureSkip.beginAttempt(resetStreak = true)
                updateSystemLyric(null)
                val nextTrack = result.track
                val resolvedUri = nextTrack.uri ?: gapless.peekResolvedUri(nextTrack.id)
                currentResolvedUri = resolvedUri
                syncWakeMode(activePlayback = shouldContinue())
                val rgResult = replayGain.onTrackActivated(nextTrack.id, resolvedUri)
                val (nextState, nextPos) = gapless.buildTransitionSnapshots(p, s, result.index, nextTrack, rgResult)
                _state.value = withShufflePreview(nextState)
                _position.value = nextPos
                appContext?.let { ctx ->
                    if (p.isPlaying) { setTransitioning(false); failureSkip.onPlaybackStarted(attemptId); RecentTracks.record(ctx, nextTrack) }
                    if (peekSessionArtwork(ctx, nextTrack) == null) publishArtwork(nextTrack)
                }
                persist(); syncGaplessNext()
            }
        }
    }

    private fun loadWith(localUri: String?, positionMs: Long, attemptId: Long, playIntent: Boolean): Boolean {
        val p = player ?: return false
        val track = _state.value.current ?: return false
        if (localUri == null) {
            // 首次点播缺 URI 本地曲目时以显式 playIntent 判定播放意图，并先 stop 旧曲防后续误重播。
            p.stop()
            val activeIntent = playIntent && !fader.pausePending && !SleepTimer.isDue
            val kind = PlaybackSessionHelper.classifyResolveFailure(appContext, track.source == TrackSource.Local, activeIntent, audioFocusLost)
            handleTrackFailure(attemptId, "NO_MEDIA_URI", kind, wantsPlaybackOverride = activeIntent)
            return false
        }
        val cached = appContext?.let { peekSessionArtwork(it, track) }
        mediaLoader.clearPendingResolve()
        p.setMediaItem(track.toMediaItem(appContext, localUri, cached?.bytes), positionMs)
        p.prepare()
        if (cached == null) publishArtwork(track)
        return true
    }

    private fun publishArtwork(track: Track) {
        mediaLoader.publishArtwork(appContext, player, track) { p, id ->
            player === p && _state.value.current?.id == id
        }
    }

    /** 本地曲库重扫后静默同步队列与当前曲目元信息（含专辑名），绝不中断播放或重置进度。 */
    fun syncLocalMetadata(freshTracks: List<Track>) {
        val before = _state.value
        val (synced, changed) = PlaybackSessionHelper.syncQueueMetadata(before.queue, freshTracks)
        if (!changed) return
        val prevCurrent = before.current
        _state.value = before.copy(queue = synced)
        val nextCurrent = _state.value.current
        if (nextCurrent != null && nextCurrent != prevCurrent) refreshMetadata(nextCurrent.id)
        persist(queueChanged = true)
    }

    fun refreshMetadata(trackId: String) {
        val p = player ?: return
        val current = _state.value.current ?: return
        val item = p.currentMediaItem ?: return
        if (current.id == trackId && item.mediaId == trackId) {
            p.replaceMediaItem(p.currentMediaItemIndex, PlaybackSessionHelper.rebuildItemPreservingArtwork(appContext, current, item))
            publishArtwork(current)
        }
    }

    fun setSpeed(value: Float) {
        if (!value.isFinite() || value <= 0f) return
        val p = player ?: return
        p.setPlaybackSpeed(value); syncSpeedFromSession(p.playbackParameters.speed)
    }

    internal fun syncSpeedFromSession(value: Float) {
        if (value.isFinite() && value > 0f && _state.value.speed != value) _state.value = _state.value.copy(speed = value)
    }

    fun pause() {
        val p = player ?: return
        clearPendingPlayback()
        // 快速连按暂停：若已处于 150ms 微淡出尾声则立刻取消淡出并落停，避免弹回满音量重启淡出。
        if (appContext?.let(AppPrefs::microFade) == true && p.isPlaying && !fader.pausePending) {
            clearPreloadedNext(); fader.microFadeOutAndPause(scope, p)
        } else {
            stopFade(); p.pause()
        }
    }

    /** 响应外部/系统媒体控制器的停止命令：绕过微淡出立即落停、清理待播状态，同时保留队列与原位恢复能力。 */
    internal fun stopFromSession() {
        val p = player ?: return
        clearPreloadedNext(); stopFade(); clearPendingPlayback()
        p.pause(); updatePosition(); persist()
    }

    suspend fun fadeOutAndPause() {
        val p = player ?: return
        clearPreloadedNext()
        if (p.isPlaying && !fader.pausePending) fader.fadeOutAndPause(p)
        // 切歌、刷新流地址可中断音量动画，不能撤回已到期的暂停。取消定时器时协程直接退出。
        if (player === p && SleepTimer.isDue) {
            setTransitioning(false)
            failureSkip.resetStreak()
            stopFade()
            p.pause()
            syncWakeMode(activePlayback = false)
        }
    }

    private fun stopFade() = fader.stop(player)

    fun move(trackId: String, step: Int): Boolean {
        val s = _state.value
        if (step != -1 && step != 1) return false
        if (s.mode == PlayMode.Shuffle) {
            if (!shuffle.movePending(trackId, step)) return false
            _state.value = withShufflePreview(s)
            syncGaplessNext()
            return true
        }
        val moved = PlaybackSessionHelper.moveSequential(s.queue, s.index, trackId, step) ?: return false
        _state.value = s.copy(queue = moved.first, index = moved.second)
        syncGaplessNext()
        // 快速拖动时每次交换立即更新 UI，停下 350ms 后只写最终顺序。暂停、退后台和销毁先刷新。
        mediaLoader.scheduleQueueSave(350L) { persist(queueChanged = true) }
        return true
    }

    /** 撤销只对本次移除后的队列生效。切换曲库、再次编辑或服务重建后不覆写新会话。 */
    fun removeById(id: String): (() -> Unit)? {
        val p = player ?: return null
        val before = _state.value
        val index = before.queue.indexOfFirst { it.id == id }
        if (index < 0) return null
        val previousRound = shuffle.snapshot()
        val previousPosition = p.takeIf { it.currentMediaItem?.mediaId == id }?.currentPosition ?: before.positionMs
        val wasPlaying = shouldContinue()
        removeAt(index)
        val after = _state.value
        return undo@{
            val now = _state.value
            if (player !== p || !PlaybackSessionHelper.canUndoQueueRemoval(now, after)) return@undo
            shuffle.restore(previousRound)
            _state.value = withShufflePreview(now.copy(queue = before.queue, index = before.index))
            if (before.current?.id == id) {
                loadCurrent(play = if (after.hasQueue) shouldContinue() else wasPlaying && !SleepTimer.isDue, positionMs = previousPosition)
            } else syncGaplessNext()
            persist(queueChanged = true)
        }
    }

    fun removeAt(index: Int) {
        val track = _state.value.queue.getOrNull(index) ?: return
        removeTracks(setOf(track.id), continuePlaying = shouldContinue())
    }

    fun removeFiles(uris: Set<String>) {
        val ids = _state.value.queue.filter { it.uri in uris }.map { it.id }.toSet()
        removeTracks(ids, continuePlaying = shouldContinue())
    }

    private fun removeTracks(ids: Set<String>, continuePlaying: Boolean) {
        val s = _state.value
        val p = player ?: return
        if (ids.isEmpty()) return
        val wasCurrent = s.current?.id in ids
        ids.forEach(shuffle::remove)
        val replacementId = if (wasCurrent && s.mode == PlayMode.Shuffle) shuffle.next() else null
        val (remaining, newIndex) = PlaybackSessionHelper.removeFromQueue(s.queue, s.index, ids, replacementId)
        if (remaining.size == s.queue.size) return
        if (remaining.isEmpty()) {
            gapless.reset(); mediaLoader.cancelAll(); mediaLoader.clearPendingResolve(); stopFade()
            setTransitioning(false); failureSkip.resetStreak(); currentResolvedUri = null
            replayGain.onTrackActivated(null, null); checkpoint.reset()
            _state.value = PlaybackState(mode = s.mode, speed = s.speed)
            _position.value = PlaybackPosition()
            p.pause(); p.clearMediaItems(); syncWakeMode(false); persist(queueChanged = true)
            return
        }
        if (wasCurrent && s.mode == PlayMode.Shuffle) shuffle.select(remaining[newIndex].id)
        _state.value = withShufflePreview(
            s.copy(queue = remaining, index = newIndex, positionMs = if (wasCurrent) 0L else s.positionMs)
        )
        if (wasCurrent) loadCurrent(play = continuePlaying) else syncGaplessNext()
        persist(queueChanged = true)
    }

    fun seekTo(ms: Long) {
        val p = player ?: return
        val state = _state.value
        val cur = state.current ?: return
        val duration = _position.value.takeIf { it.trackId == cur.id && it.durationMs > 0L }?.durationMs ?: state.durationMs
        if (!state.canSeek || p.currentMediaItem?.mediaId != cur.id) return
        val position = ms.coerceIn(0L, duration)
        p.seekTo(position)
        _position.value = PlaybackPosition(cur.id, position, duration, state.canSeek)
        _state.value = state.copy(positionMs = position)
        persist()
    }

    fun playFrom(ms: Long) {
        if (!_state.value.canSeek) return
        seekTo(ms)
        resume()
    }

    private fun playbackFailed(reason: String) {
        mediaLoader.cancelResolve()
        setTransitioning(false)
        _state.value = _state.value.copy(error = reason, canSeek = false)
        stopFade()
        player?.pause()
        syncWakeMode(activePlayback = false)
    }

    private fun updatePosition() {
        val p = player ?: return
        val s = _state.value
        val snap = PlaybackSessionHelper.samplePosition(p, s) ?: return
        _position.value = snap
        // 仅在总时长或可拖动能力变更时更新低频主状态，常规 100ms 进位不触发顶层 UI 重组。
        if (s.durationMs != snap.durationMs || s.canSeek != snap.canSeek) {
            _state.value = s.copy(durationMs = snap.durationMs, canSeek = snap.canSeek)
        }
        // 播放中每 20 秒执行一次轻量标量检查点落盘，进程被杀重启后位置误差 ≤ 20s。
        if (checkpoint.shouldCheckpoint(p.isPlaying, snap.trackId, snap.positionMs, SystemClock.elapsedRealtime())) {
            appContext?.let { AppPrefs.savePlaybackPosition(it, snap.trackId!!, snap.positionMs) }
        }
    }

    private fun startTicker() = mediaLoader.startTicker(TICK_MS, ::updatePosition)

    private fun stopTicker() = mediaLoader.stopTicker()

    fun release() {
        mediaLoader.cancelQueueSave(); gapless.reset(); mediaLoader.cancelAll(); mediaLoader.clearPendingResolve()
        setTransitioning(false); failureSkip.resetStreak(); audioFocusLost = false
        currentResolvedUri = null; checkpoint.reset(); pendingAction = null; restored = false
        updateSystemLyric(null); shuffle.reset(emptyList(), null); stopFade(); stopTicker()
        SleepTimer.cancel(); replayGain.release(); AudioEffectsEngine.release(); AudioRouteMonitor.stop()
        syncWakeMode(activePlayback = false); player?.release(); player = null
    }
}
