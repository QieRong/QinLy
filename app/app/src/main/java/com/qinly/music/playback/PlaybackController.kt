package com.qinly.music.playback

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private var refreshedLink = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var ticker: Job? = null
    private var resolveJob: Job? = null
    private var artworkJob: Job? = null
    private var specProbeJob: Job? = null
    private var queueSaveJob: Job? = null
    private var currentResolvedUri: String? = null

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

    @androidx.annotation.OptIn(UnstableApi::class)
    internal fun init(context: Context): ExoPlayer {
        player?.let { return it }
        val app = context.applicationContext
        appContext = app
        Downloader.cleanupStalePartsAsync(app)
        AudioEffectsEngine.init(app)
        replayGain.attach(app)
        val p = ExoPlayer.Builder(app, PlaybackSessionHelper.createAudioRenderersFactory(app, replayGain.processor))
            .setMediaSourceFactory(playbackMediaFactory(app))
            .setHandleAudioBecomingNoisy(true) // 拔出有线耳机或断开蓝牙时自动暂停，防止意外外放
            .setWakeMode(androidx.media3.common.C.WAKE_MODE_LOCAL) // 防止国产 ROM 最小化或息屏后挂起播放与歌词同步
            .build().apply {
                setAudioAttributes(
                    androidx.media3.common.AudioAttributes.Builder()
                        .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                        .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true,
                )
                addListener(playerListener())
            }
        player = p
        AudioEffectsEngine.attachToSession(p.audioSessionId)
        AudioRouteMonitor.start(app)
        val savedMode = AppPrefs.readMode(app)
        val mode = PlayMode.entries.firstOrNull { it.name == savedMode } ?: PlayMode.Sequential
        _state.value = PlaybackState(mode = mode)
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
                    appContext?.let { RecentTracks.record(it, track) }
                }
                AudioRouteMonitor.refresh()
                startTicker()
            } else {
                stopTicker()
                updateSystemLyric(null)
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            AudioEffectsEngine.attachToSession(audioSessionId)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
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
                    syncGaplessNext()
                }
                Player.STATE_ENDED -> {
                    if (shouldContinue() && advance(1)) return
                    updatePosition()
                    pause()
                    persist()
                }
                else -> Unit
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                AudioRouteMonitor.onNoisyPause()
            }
            if (!playWhenReady) { updatePosition(); persist() }
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = player ?: return
            val track = _state.value.current ?: return
            if (p.currentMediaItem?.mediaId != track.id) return
            clearPreloadedNext()
            if (PlaybackSessionHelper.shouldRefreshLink(track, error, refreshedLink)) {
                refreshedLink = true
                loadCurrent(shouldContinue(), p.currentPosition, refresh = true)
            } else {
                playbackFailed(error.errorCodeName)
            }
        }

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
                probeLocalSpecFallback(track, extractedSpec)
            }
        }
    }

    /** 若解码器 Format 未提供码率，对本地音频用 MediaMetadataRetriever 补齐真实比特率。 */
    private fun probeLocalSpecFallback(track: Track, currentSpec: AudioSpec?) {
        val ctx = appContext ?: return
        val uriString = track.uri ?: return
        specProbeJob?.cancel()
        specProbeJob = scope.launch {
            val probedBitrate = withContext(Dispatchers.IO) { PlaybackSessionHelper.probeLocalBitrate(ctx, uriString) }
                ?: return@launch
            if (_state.value.current?.id != track.id) return@launch
            val merged = (currentSpec ?: AudioSpec()).copy(bitrateBps = probedBitrate)
            if (merged.badgeText() != null) _state.value = _state.value.copy(audioSpec = merged)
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
        val s = _state.value
        val writeQueue = queueChanged || queueSaveJob != null
        queueSaveJob?.cancel()
        queueSaveJob = null
        val posMs = player?.takeIf { it.currentMediaItem?.mediaId == s.current?.id }?.currentPosition
            ?: _position.value.positionFor(s.current?.id).takeIf { it > 0L }
            ?: s.positionMs
        AppPrefs.savePlayback(
            ctx = ctx,
            current = s.current,
            queue = s.queue.takeIf { writeQueue },
            mode = s.mode.name,
            positionMs = posMs,
        )
        checkpoint.onPersisted(s.current?.id, posMs, SystemClock.elapsedRealtime())
    }

    fun play(track: Track, queue: List<Track>) {
        if (player == null) {
            pendingAction = { play(track, queue) }
            return
        }
        val idx = queue.indexOfFirst { it.id == track.id }
        if (idx < 0) return
        if (_state.value.queue == queue) {
            playAt(idx)
            return
        }
        _state.value = _state.value.copy(queue = queue, index = idx)
        resetShuffle()
        loadCurrent(play = true)
        persist(queueChanged = true)
    }

    fun playNext(track: Track): Boolean {
        val activePlayer = player ?: return false
        val before = _state.value
        if (before.current?.id == track.id) return false
        if (before.hasQueue) {
            val (queue, index, existed) = PlaybackSessionHelper.insertPlayNext(before.queue, before.index, track)
            if (before.mode == PlayMode.Shuffle) shuffle.queueNext(track.id)
            else if (!existed) shuffle.append(track.id)
            _state.value = withShufflePreview(before.copy(queue = queue, index = index))
            syncGaplessNext()
        } else {
            activePlayer.pause()
            _state.value = before.copy(queue = listOf(track), index = 0)
            resetShuffle()
            loadCurrent(play = false)
        }
        persist(queueChanged = true)
        return true
    }

    fun playShuffled(queue: List<Track>) {
        if (queue.isEmpty()) return
        if (player == null) {
            pendingAction = { playShuffled(queue) }
            return
        }
        val index = queue.indices.random()
        _state.value = _state.value.copy(mode = PlayMode.Shuffle, queue = queue, index = index)
        applyRepeatMode()
        resetShuffle()
        loadCurrent(play = true)
        persist(queueChanged = true)
    }

    fun playSequential(queue: List<Track>) {
        val first = queue.firstOrNull() ?: return
        if (player == null) {
            pendingAction = { playSequential(queue) }
            return
        }
        _state.value = _state.value.copy(mode = PlayMode.Sequential)
        applyRepeatMode()
        resetShuffle()
        play(first, queue)
        persist()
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
        val resumePos = PlaybackSessionHelper.effectiveResumePositionMs(current.current?.id, current.positionMs, _position.value)
        if (current.error != null) {
            loadCurrent(play = true, positionMs = resumePos, refresh = true)
            return
        }
        if (p.currentMediaItem?.mediaId != current.current?.id && resolveJob?.isActive != true) {
            loadCurrent(play = true, positionMs = resumePos)
            return
        }
        if (resolveJob?.isActive == true) {
            p.play()
            return
        }
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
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

    private fun withShufflePreview(state: PlaybackState): PlaybackState {
        val isShuffle = state.mode == PlayMode.Shuffle
        return state.copy(
            shuffleOrder = if (isShuffle) shuffle.playbackOrder else emptyList(),
            nextShuffleId = if (isShuffle) shuffle.peekNext() else null,
        )
    }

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

    private fun loadCurrent(play: Boolean, positionMs: Long = 0L, refresh: Boolean = false) {
        val p = player ?: return
        val s = _state.value
        val track = s.current ?: return
        stopFade()
        updateSystemLyric(null)
        refreshedLink = refresh
        gapless.clearPreloaded(null)
        resolveJob?.cancel()
        artworkJob?.cancel()
        specProbeJob?.cancel()
        val initialUri = track.uri
        currentResolvedUri = initialUri
        val rgResult = replayGain.onTrackActivated(track.id, initialUri)
        _state.value = s.copy(
            positionMs = positionMs, durationMs = track.durationMs, canSeek = false, error = null,
            embeddedLyrics = null, lyricsMetadataReady = false, audioSpec = null, replayGain = rgResult,
        )
        _position.value = PlaybackPosition(track.id, positionMs, track.durationMs, canSeek = false)
        p.pause()
        val known = track.uri
        if (known != null || track.source == TrackSource.Local) {
            loadWith(known, positionMs)
            if (play && _state.value.error == null) playWithOptionalFade(p)
            return
        }
        p.clearMediaItems()
        p.playWhenReady = play
        if (!play) return
        resolveJob = scope.launch {
            val ctx = appContext ?: return@launch
            // 优先使用本机已下载或本地曲库同录音音频零流量秒播，彻底杜绝「列表已打钩却因在线直链失效播不了」。
            val localUri = if (!refresh) Downloader.resolveLocalPlayableUri(ctx, track) else null
            if (_state.value.current?.id != track.id) return@launch
            val uri = localUri ?: OnlineMusicSources.playUrl(ctx, track, refresh)
            if (_state.value.current?.id != track.id) return@launch
            if (uri == null) {
                playbackFailed("NO_PLAY_URL")
                return@launch
            }
            if (localUri != null) {
                currentResolvedUri = localUri
                replayGain.onTrackActivated(track.id, localUri)
            }
            loadWith(uri, positionMs)
        }
    }

    /** 睡眠定时到期前主动移除已预载的下一首，确保淡出期间绝不自动越界续播。 */
    internal fun onSleepTimerDue() = clearPreloadedNext()

    internal fun onSleepTimerChanged() = syncGaplessNext()

    private fun clearPreloadedNext() = gapless.clearPreloaded(player)

    private fun syncGaplessNext() {
        val s = _state.value
        gapless.syncNext(
            context = appContext,
            player = player,
            state = s,
            nextShuffleId = if (s.mode == PlayMode.Shuffle) shuffle.peekNext() else null,
            sleepDue = SleepTimer.isDue,
            pausePending = fader.pausePending,
            isCurrentStillValid = { p, trackId -> player === p && _state.value.current?.id == trackId },
        )
    }

    /** 处理 ExoPlayer 原生无缝自动衔接：同步索引、随机游标、封面、ReplayGain 与落盘，不触发微淡入。 */
    private fun handleGaplessAutoTransition(newMediaId: String?) {
        val p = player ?: return
        val s = _state.value
        val result = GaplessQueuePlanner.resolveAutoTransition(
            queue = s.queue,
            currentIndex = s.index,
            mode = s.mode,
            expectedShuffleNextId = if (s.mode == PlayMode.Shuffle) shuffle.peekNext() else null,
            newMediaId = newMediaId,
            sleepDue = SleepTimer.isDue,
            pausePending = fader.pausePending,
        )
        when (result) {
            GaplessQueuePlanner.AutoTransitionResult.AbortAndPause -> {
                clearPreloadedNext()
                stopFade()
                p.pause()
                persist()
            }
            GaplessQueuePlanner.AutoTransitionResult.Ignore -> Unit
            is GaplessQueuePlanner.AutoTransitionResult.AdvanceTo -> {
                if (result.advanceShuffle) shuffle.next()
                else if (result.syncShuffleToId != null) shuffle.select(result.syncShuffleToId)
                gapless.trimPlayedPrefix(p)
                resolveJob?.cancel()
                artworkJob?.cancel()
                specProbeJob?.cancel()
                refreshedLink = false
                updateSystemLyric(null)
                val nextTrack = result.track
                val resolvedUri = nextTrack.uri ?: gapless.peekResolvedUri(nextTrack.id)
                currentResolvedUri = resolvedUri
                val rgResult = replayGain.onTrackActivated(nextTrack.id, resolvedUri)
                val (nextState, nextPos) = gapless.buildTransitionSnapshots(p, s, result.index, nextTrack, rgResult)
                _state.value = withShufflePreview(nextState)
                _position.value = nextPos
                appContext?.let { ctx ->
                    if (p.isPlaying) RecentTracks.record(ctx, nextTrack)
                    if (peekSessionArtwork(ctx, nextTrack) == null) publishArtwork(nextTrack)
                }
                persist()
                syncGaplessNext()
            }
        }
    }

    private fun loadWith(localUri: String?, positionMs: Long) {
        val p = player ?: return
        val track = _state.value.current ?: return
        if (localUri == null) {
            p.clearMediaItems()
            playbackFailed("NO_MEDIA_URI")
            return
        }
        val cached = appContext?.let { peekSessionArtwork(it, track) }
        p.setMediaItem(track.toMediaItem(appContext, localUri, cached?.bytes), positionMs)
        p.prepare()
        if (cached == null) publishArtwork(track)
    }

    private fun publishArtwork(track: Track) {
        val context = appContext ?: return
        val p = player ?: return
        artworkJob?.cancel()
        artworkJob = scope.launch {
            val artwork = loadSessionArtwork(context, track)
            val item = p.currentMediaItem ?: return@launch
            if (player !== p || item.mediaId != track.id || _state.value.current?.id != track.id) return@launch
            val metadata = item.mediaMetadata.buildUpon()
                .setArtworkData(artwork.bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                .build()
            p.replaceMediaItem(p.currentMediaItemIndex, item.buildUpon().setMediaMetadata(metadata).build())
        }
    }

    fun refreshMetadata(trackId: String) {
        val p = player ?: return
        val current = _state.value.current ?: return
        val item = p.currentMediaItem ?: return
        if (current.id == trackId && item.mediaId == trackId) {
            val rebuilt = current.toMediaItem(appContext, item.localConfiguration?.uri?.toString()).mediaMetadata
            val preserved = rebuilt.buildUpon()
                .setArtworkData(item.mediaMetadata.artworkData, item.mediaMetadata.artworkDataType)
                .build()
            p.replaceMediaItem(p.currentMediaItemIndex, item.buildUpon().setMediaMetadata(preserved).build())
            publishArtwork(current)
        }
    }

    fun setSpeed(value: Float) {
        val p = player ?: return
        p.setPlaybackSpeed(value)
        _state.value = _state.value.copy(speed = value)
    }

    fun pause() {
        val p = player ?: return
        val useFade = appContext?.let(AppPrefs::microFade) == true
        if (useFade && p.isPlaying) {
            clearPreloadedNext()
            fader.microFadeOutAndPause(scope, p)
        } else {
            stopFade()
            p.pause()
        }
    }

    suspend fun fadeOutAndPause() {
        val p = player ?: return
        clearPreloadedNext()
        if (p.isPlaying && !fader.pausePending) fader.fadeOutAndPause(p)
        // 切歌、刷新流地址可中断音量动画，不能撤回已到期的暂停。取消定时器时协程直接退出。
        if (player === p && SleepTimer.isDue) {
            stopFade()
            p.pause()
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
        queueSaveJob?.cancel()
        queueSaveJob = scope.launch {
            delay(350)
            queueSaveJob = null
            persist(queueChanged = true)
        }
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
            if (player !== p || now.queue !== after.queue || now.mode != after.mode ||
                now.current?.id != after.current?.id || now.shuffleOrder != after.shuffleOrder
            ) return@undo
            shuffle.restore(previousRound)
            _state.value = withShufflePreview(now.copy(queue = before.queue, index = before.index))
            if (before.current?.id == id) {
                val resume = if (after.hasQueue) shouldContinue() else wasPlaying && !SleepTimer.isDue
                loadCurrent(play = resume, positionMs = previousPosition)
            } else {
                syncGaplessNext()
            }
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
            gapless.reset()
            resolveJob?.cancel()
            artworkJob?.cancel()
            stopFade()
            currentResolvedUri = null
            replayGain.onTrackActivated(null, null)
            checkpoint.reset()
            _state.value = PlaybackState(mode = s.mode, speed = s.speed)
            _position.value = PlaybackPosition()
            p.pause()
            p.clearMediaItems()
            persist(queueChanged = true)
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
        _state.value = _state.value.copy(error = reason, canSeek = false)
        stopFade()
        player?.pause()
    }

    private fun updatePosition() {
        val p = player ?: return
        val s = _state.value
        val currentId = s.current?.id ?: return
        if (currentId != p.currentMediaItem?.mediaId || !s.hasQueue) return
        val pos = p.currentPosition.coerceAtLeast(0L)
        val duration = p.duration.coerceAtLeast(0L)
        val canSeek = s.error == null && duration > 0 && p.isCurrentMediaItemSeekable &&
            (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_ENDED)
        _position.value = PlaybackPosition(
            trackId = currentId,
            positionMs = pos,
            durationMs = duration,
            canSeek = canSeek,
        )
        // 仅在总时长或可拖动能力变更时更新低频主状态，常规 100ms 进位不触发顶层 UI 重组。
        if (s.durationMs != duration || s.canSeek != canSeek) {
            _state.value = s.copy(durationMs = duration, canSeek = canSeek)
        }
        // 播放中每 20 秒执行一次轻量标量检查点落盘，进程被杀重启后位置误差 ≤ 20s。
        if (checkpoint.shouldCheckpoint(p.isPlaying, currentId, pos, SystemClock.elapsedRealtime())) {
            appContext?.let { AppPrefs.savePlaybackPosition(it, currentId, pos) }
        }
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (true) {
                updatePosition()
                delay(TICK_MS)
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    fun release() {
        queueSaveJob?.cancel()
        queueSaveJob = null
        gapless.reset()
        resolveJob?.cancel()
        artworkJob?.cancel()
        specProbeJob?.cancel()
        currentResolvedUri = null
        checkpoint.reset()
        pendingAction = null
        restored = false
        updateSystemLyric(null)
        shuffle.reset(emptyList(), null)
        stopFade()
        stopTicker()
        SleepTimer.cancel()
        replayGain.release()
        AudioEffectsEngine.release()
        AudioRouteMonitor.stop()
        player?.release()
        player = null
    }
}
