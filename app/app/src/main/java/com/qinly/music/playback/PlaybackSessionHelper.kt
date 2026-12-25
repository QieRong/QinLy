package com.qinly.music.playback

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.extractor.metadata.id3.BinaryFrame
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 播放器的纯队列算法、元数据提取与持久化桥接辅助。
 * 从 PlaybackController 拆出，保持单文件易读（< 500 行）并可直接进行 JVM 单元测试。
 */
internal object PlaybackSessionHelper {

    /** 自动续播与移除当前曲目共用播放意图。微淡出期间播放器仍在工作，但用户已按暂停。 */
    fun shouldContinue(playWhenReady: Boolean, pausePending: Boolean, sleepDue: Boolean): Boolean =
        playWhenReady && !pausePending && !sleepDue

    /** 恢复/出错重试时优先取与当前曲目匹配的高频真实进度，避免回跳到低频主状态中已过期的旧进度。 */
    fun effectiveResumePositionMs(
        currentTrackId: String?,
        statePositionMs: Long,
        livePosition: PlaybackPosition,
    ): Long = if (currentTrackId != null && livePosition.trackId == currentTrackId) {
        livePosition.positionMs.coerceAtLeast(0L)
    } else {
        statePositionMs.coerceAtLeast(0L)
    }

    /**
     * 列表循环模式下的目标索引：首尾相连取正模，支持正负步进（下一首 / 上一首）。
     * 队列为空返回 -1；仅 1 首歌时无论前进还是后退均返回 0。
     */
    fun nextLoopIndex(size: Int, currentIndex: Int, delta: Int): Int {
        if (size <= 0) return -1
        val base = if (currentIndex in 0 until size) currentIndex else 0
        return ((base + delta) % size + size) % size
    }

    /** 将最新本地曲库扫描到的元信息（歌名/歌手/专辑/时长）同步回当前播放队列，保持原顺序与在线曲目不变。 */
    fun syncQueueMetadata(queue: List<Track>, freshTracks: List<Track>): Pair<List<Track>, Boolean> {
        if (queue.isEmpty() || freshTracks.isEmpty()) return queue to false
        val byId = freshTracks.associateBy { it.id }
        val byUri = freshTracks.mapNotNull { t -> t.uri?.let { it to t } }.toMap()
        var changed = false
        val updated = queue.map { item ->
            if (item.source != TrackSource.Local) return@map item
            val fresh = byId[item.id] ?: item.uri?.let(byUri::get) ?: return@map item
            val merged = item.copy(
                title = fresh.title,
                artist = fresh.artist,
                album = fresh.album,
                duration = fresh.duration,
                durationMs = fresh.durationMs,
                dateAdded = fresh.dateAdded,
            )
            if (merged != item) {
                changed = true
                merged
            } else {
                item
            }
        }
        return (if (changed) updated else queue) to changed
    }

    /** 恢复上次保存的播放列表与断点位置。 */
    fun restoreSession(context: Context): Pair<List<Track>, Pair<Int, Long>>? {
        val last = AppPrefs.readLast(context) ?: return null
        val queue = AppPrefs.readQueue(context).ifEmpty {
            listOf(
                Track(
                    id = last.id,
                    title = last.title,
                    artist = last.artist,
                    album = last.album,
                    duration = last.duration,
                    uri = last.uri,
                    source = TrackSource.forId(last.id),
                )
            )
        }
        val index = queue.indexOfFirst { it.id == last.id }.coerceAtLeast(0)
        val position = if (queue[index].id == last.id) last.positionMs else 0L
        return queue to (index to position)
    }

    /** 将指定曲目插入到当前曲目之后一位，并返回新队列、修正后的当前索引以及原先是否在队列中。 */
    fun insertPlayNext(queue: List<Track>, currentIndex: Int, track: Track): Triple<List<Track>, Int, Boolean> {
        val updated = queue.toMutableList()
        val oldIndex = updated.indexOfFirst { it.id == track.id }
        val adjustedCurrent = currentIndex - if (oldIndex in 0 until currentIndex) 1 else 0
        val nextTrack = if (oldIndex >= 0) updated.removeAt(oldIndex) else track
        updated.add(adjustedCurrent + 1, nextTrack)
        return Triple(updated, adjustedCurrent, oldIndex >= 0)
    }

    /** 按稳定曲目 ID 移除指定集合后，计算更新后的队列与下一播放索引。 */
    fun removeFromQueue(
        queue: List<Track>,
        currentIndex: Int,
        ids: Set<String>,
        shuffleReplacementId: String?,
    ): Pair<List<Track>, Int> {
        val remaining = queue.filterNot { it.id in ids }
        if (remaining.isEmpty()) return emptyList<Track>() to -1
        val sequentialIndex = queue.take(currentIndex.coerceAtLeast(0))
            .count { it.id !in ids }
            .coerceAtMost(remaining.lastIndex)
        val newIndex = if (shuffleReplacementId == null) {
            sequentialIndex
        } else {
            remaining.indexOfFirst { it.id == shuffleReplacementId }.takeIf { it >= 0 } ?: sequentialIndex
        }
        return remaining to newIndex
    }

    /** 移动非随机队列中的单首曲目，并维护当前播放索引跟随。 */
    fun moveSequential(
        queue: List<Track>,
        currentIndex: Int,
        trackId: String,
        step: Int,
    ): Pair<List<Track>, Int>? {
        val from = queue.indexOfFirst { it.id == trackId }
        val to = from + step
        if (from < 0 || to !in queue.indices) return null
        val updated = queue.toMutableList()
        val track = updated.removeAt(from)
        updated.add(to, track)
        val nextIndex = when {
            currentIndex == from -> to
            from < currentIndex && to >= currentIndex -> currentIndex - 1
            from > currentIndex && to <= currentIndex -> currentIndex + 1
            else -> currentIndex
        }
        return updated to nextIndex
    }

    /** 检查设备当前是否具备已验证外网连接；无权限或系统服务异常时保守返回 true，未验证网络按断网阻断连跳。 */
    fun hasActiveNetwork(context: Context?): Boolean {
        val ctx = context ?: return true
        return try {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
            val net = cm.activeNetwork
            val caps = net?.let(cm::getNetworkCapabilities)
            PlaybackFailureSkipPolicy.isGlobalNetworkAvailable(
                permissionAvailable = true,
                hasActiveNetwork = net != null,
                hasInternetCapability = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
                hasValidatedCapability = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            )
        } catch (_: SecurityException) {
            PlaybackFailureSkipPolicy.isGlobalNetworkAvailable(
                permissionAvailable = false,
                hasActiveNetwork = false,
                hasInternetCapability = false,
                hasValidatedCapability = false,
            )
        } catch (_: Exception) {
            true
        }
    }

    /** 检查异常原因链中是否包含权限拒绝，避免对存储权限失效触发连续跳歌。 */
    fun hasSecurityException(error: Throwable?): Boolean =
        generateSequence(error) { it.cause }.any { it is SecurityException }

    /** 构造保留已有封面字节的 MediaItem 更新副本，供元数据刷新共用。 */
    fun rebuildItemPreservingArtwork(context: Context?, track: Track, item: MediaItem): MediaItem {
        val rebuilt = track.toMediaItem(context, item.localConfiguration?.uri?.toString()).mediaMetadata
        val preserved = rebuilt.buildUpon()
            .setArtworkData(item.mediaMetadata.artworkData, item.mediaMetadata.artworkDataType)
            .build()
        return item.buildUpon().setMediaMetadata(preserved).build()
    }

    /** 将异步加载的封面字节写入当前 MediaItem 元数据。 */
    fun withArtworkMetadata(item: MediaItem, artworkBytes: ByteArray): MediaItem {
        val metadata = item.mediaMetadata.buildUpon()
            .setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .build()
        return item.buildUpon().setMediaMetadata(metadata).build()
    }

    /** 构造挂载 ReplayGain 处理器与音乐音频属性的 ExoPlayer 实例（唤醒模式由 S2 动态切换）。 */
    @androidx.annotation.OptIn(UnstableApi::class)
    fun buildExoPlayer(
        app: Context,
        processor: AudioProcessor,
        listener: androidx.media3.common.Player.Listener,
    ): ExoPlayer = ExoPlayer.Builder(app, createAudioRenderersFactory(app, processor))
        .setMediaSourceFactory(playbackMediaFactory(app))
        .setHandleAudioBecomingNoisy(true) // 拔出有线耳机或断开蓝牙时自动暂停，防止意外外放
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .build().apply {
            val attrs = androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
            setAudioAttributes(attrs, true)
            addListener(listener)
        }

    /** 构造附带随机轮次预览的状态副本。 */
    fun withShufflePreview(state: PlaybackState, shuffle: ShuffleRound): PlaybackState {
        val isShuffle = state.mode == PlayMode.Shuffle
        return state.copy(
            shuffleOrder = if (isShuffle) shuffle.playbackOrder else emptyList(),
            nextShuffleId = if (isShuffle) shuffle.peekNext() else null,
        )
    }

    /** 采样当前播放器进度快照，供高频流与低频状态同步共用。 */
    fun samplePosition(player: ExoPlayer, state: PlaybackState): PlaybackPosition? {
        val currentId = state.current?.id ?: return null
        if (currentId != player.currentMediaItem?.mediaId || !state.hasQueue) return null
        val pos = player.currentPosition.coerceAtLeast(0L)
        val duration = player.duration.coerceAtLeast(0L)
        val canSeek = state.error == null && duration > 0 && player.isCurrentMediaItemSeekable &&
            (player.playbackState == androidx.media3.common.Player.STATE_READY ||
                player.playbackState == androidx.media3.common.Player.STATE_ENDED)
        return PlaybackPosition(currentId, pos, duration, canSeek)
    }

    /** 持久化播放会话与断点，并返回已写入的进度位置。 */
    fun persistSnapshot(
        ctx: Context,
        state: PlaybackState,
        player: ExoPlayer?,
        livePosition: PlaybackPosition,
        writeQueue: Boolean,
        checkpoint: PlaybackCheckpointTracker,
    ) {
        val posMs = player?.takeIf { it.currentMediaItem?.mediaId == state.current?.id }?.currentPosition
            ?: livePosition.positionFor(state.current?.id).takeIf { it > 0L }
            ?: state.positionMs
        AppPrefs.savePlayback(ctx, state.current, state.queue.takeIf { writeQueue }, state.mode.name, posMs)
        checkpoint.onPersisted(state.current?.id, posMs, android.os.SystemClock.elapsedRealtime())
    }

    /** 统一将播放器异常归类为可跳过单曲故障或不可跳过故障。 */
    fun classifyPlayerFailure(
        context: Context?,
        error: PlaybackException,
        resolvedUri: String?,
        track: Track,
        wantsPlayback: Boolean,
        audioFocusLost: Boolean,
    ): PlaybackFailureSkipPolicy.FailureKind {
        val isNet = PlaybackWakeModePolicy.isNetworkUri(resolvedUri ?: track.uri) ||
            (resolvedUri == null && track.source != TrackSource.Local)
        return PlaybackFailureSkipPolicy.classifyPlayerError(
            errorCode = error.errorCode,
            hasSecurityException = hasSecurityException(error),
            offlineOnly = context?.let(AppPrefs::offlineOnly) == true,
            networkConnected = hasActiveNetwork(context),
            wantsPlayback = wantsPlayback,
            audioFocusLost = audioFocusLost,
            isNetworkMedia = isNet,
        )
    }

    /** 校验移除撤销闭包是否仍对当前会话有效，避免覆写切歌或二次编辑后的队列。 */
    fun canUndoQueueRemoval(now: PlaybackState, after: PlaybackState): Boolean =
        now.queue === after.queue && now.mode == after.mode &&
            now.current?.id == after.current?.id && now.shuffleOrder == after.shuffleOrder

    /** 统一将直链/本地 URI 解析空结果归类。 */
    fun classifyResolveFailure(
        context: Context?,
        isLocalTrack: Boolean,
        wantsPlayback: Boolean,
        audioFocusLost: Boolean,
    ): PlaybackFailureSkipPolicy.FailureKind = PlaybackFailureSkipPolicy.classifyResolveFailure(
        offlineOnly = context?.let(AppPrefs::offlineOnly) == true,
        networkConnected = hasActiveNetwork(context),
        wantsPlayback = wantsPlayback,
        audioFocusLost = audioFocusLost,
        isLocalTrack = isLocalTrack,
    )

    /** 在线曲目因临时直链过期返回 401/403/404/410 时，允许自动刷新直链重试一次。 */
    fun shouldRefreshLink(track: Track, error: PlaybackException, alreadyRefreshed: Boolean): Boolean {
        if (track.source == TrackSource.Local || track.uri != null || alreadyRefreshed) return false
        val status = generateSequence(error.cause) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()?.responseCode
        return status in setOf(401, 403, 404, 410)
    }

    /** 从 ExoPlayer 当前音轨 ID3 二进制帧提取内嵌歌词，并套用录音版本校验。 */
    @androidx.annotation.OptIn(UnstableApi::class)
    fun extractEmbeddedLyrics(tracks: Tracks, track: Track): TrackLyrics? {
        val version = LyricVersion(track.title, track.artist, track.album)
        return tracks.groups.asSequence().filter { it.isSelected }.flatMap { group ->
            (0 until group.length).asSequence().filter(group::isTrackSelected).mapNotNull {
                group.getTrackFormat(it).metadata
            }
        }.flatMap { metadata -> (0 until metadata.length()).asSequence().map(metadata::get) }
            .filterIsInstance<BinaryFrame>()
            .firstNotNullOfOrNull { frame ->
                Lyrics.fromId3(frame)?.let { Lyrics.fromAutomatic(it, version) }
            }
    }

    /** 从 ExoPlayer 当前选中的音频轨 Format 读取真实格式、采样率、位深或码率，绝不编造参数。 */
    @androidx.annotation.OptIn(UnstableApi::class)
    fun extractAudioSpec(tracks: Tracks): AudioSpec? {
        val format = tracks.groups.asSequence()
            .filter { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            .flatMap { group ->
                (0 until group.length).asSequence()
                    .filter(group::isTrackSelected)
                    .map(group::getTrackFormat)
            }
            .firstOrNull() ?: return null
        val mimeLabel = AudioSpec.formatLabelFromMime(format.sampleMimeType)
            ?: AudioSpec.formatLabelFromMime(format.containerMimeType)
        val sampleRate = format.sampleRate.takeIf { it > 0 }
        val bitDepth = if (mimeLabel == "FLAC" || mimeLabel == "ALAC" || mimeLabel == "WAV") {
            AudioSpec.bitDepthFromPcmEncoding(format.pcmEncoding)
        } else {
            null
        }
        val bitrate = format.bitrate.takeIf { it > 0 }
            ?: format.averageBitrate.takeIf { it > 0 }
            ?: format.peakBitrate.takeIf { it > 0 }
        val spec = AudioSpec(
            formatLabel = mimeLabel,
            sampleRateHz = sampleRate,
            bitDepth = bitDepth,
            bitrateBps = bitrate,
        )
        return spec.takeIf { it.badgeText() != null }
    }

    /** 若解码器 Format 未提供码率，对本地音频用 MediaMetadataRetriever 补齐真实比特率。 */
    fun probeLocalBitrate(context: Context, uriString: String): Int? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(uriString))
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** 构造挂载独立 ReplayGain AudioProcessor 的渲染器工厂，不触碰 `player.volume` 与 EQ。 */
    @androidx.annotation.OptIn(UnstableApi::class)
    fun createAudioRenderersFactory(
        appContext: Context,
        processor: AudioProcessor,
    ): DefaultRenderersFactory = object : DefaultRenderersFactory(appContext) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf(processor))
            .build()
    }
}

internal fun Track.toMediaItem(
    context: Context?,
    uriOverride: String? = uri,
    artworkBytes: ByteArray? = null,
): MediaItem {
    val edit = context?.let { SongEdits.get(it, this) }
    val metadataBuilder = MediaMetadata.Builder()
        .setTitle(edit?.title ?: title)
        .setArtist(edit?.artist ?: artist)
        .setAlbumTitle(edit?.album ?: album)
    if (artworkBytes != null) {
        metadataBuilder.setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
    }
    val builder = MediaItem.Builder().setMediaId(id).setMediaMetadata(metadataBuilder.build())
    if (uriOverride != null) builder.setUri(uriOverride)
    return builder.build()
}

/**
 * 统一音量淡入淡出控制器：收口睡眠 4 秒淡出与播停 180ms/150ms 微淡入淡出。
 * 连点播停键或快速切歌时通过单调递增 generation + 取消旧任务确保音量永不卡在 0f。
 */
internal class VolumeFadeController {
    private var savedVolume: Float? = null
    private var generation = 0
    private var activeJob: Job? = null
    var pausePending = false
        private set

    /** 生成平滑步进音量序列（纯函数，供微淡入淡出与单测共用）。 */
    internal fun computeSteps(start: Float, target: Float, steps: Int): List<Float> {
        if (steps <= 0) return listOf(target.coerceIn(0f, 1f))
        val s = start.coerceIn(0f, 1f)
        val t = target.coerceIn(0f, 1f)
        return List(steps) { index ->
            val ratio = (index + 1).toFloat() / steps.toFloat()
            (s + (t - s) * ratio).coerceIn(0f, 1f)
        }
    }

    /** 睡眠定时器 4 秒渐弱后暂停。 */
    suspend fun fadeOutAndPause(player: ExoPlayer) {
        stop(player)
        val gen = generation
        val start = player.volume.takeIf { it > 0.05f } ?: 1f
        savedVolume = start
        try {
            for (v in computeSteps(start, 0f, 10)) {
                player.volume = v
                delay(400)
                if (gen != generation) return
            }
            player.pause()
        } finally {
            if (gen == generation) stop(player)
        }
    }

    /** 恢复/开始播放 180ms 微淡入（6 步 × 30ms），避免冷启动或切歌突兀爆音。 */
    fun microFadeIn(scope: CoroutineScope, player: ExoPlayer) {
        stop(player)
        val gen = generation
        val target = player.volume.takeIf { it > 0.05f } ?: 1f
        savedVolume = target
        player.volume = (target * 0.08f).coerceAtLeast(0.02f)
        player.play()
        activeJob = scope.launch {
            try {
                for (v in computeSteps(player.volume, target, MICRO_FADE_IN_STEPS)) {
                    delay(MICRO_STEP_MS)
                    if (gen != generation) return@launch
                    player.volume = v
                }
            } finally {
                if (gen == generation) {
                    player.volume = target
                    savedVolume = null
                    activeJob = null
                }
            }
        }
    }

    /** 暂停 150ms 微淡出（5 步 × 30ms），落停后立即恢复原音量防止下次唤醒静音。 */
    fun microFadeOutAndPause(scope: CoroutineScope, player: ExoPlayer) {
        stop(player)
        pausePending = true
        val gen = generation
        val start = player.volume.takeIf { it > 0.05f } ?: 1f
        savedVolume = start
        activeJob = scope.launch {
            try {
                for (v in computeSteps(start, 0f, MICRO_FADE_OUT_STEPS)) {
                    player.volume = v
                    delay(MICRO_STEP_MS)
                    if (gen != generation) return@launch
                }
                player.pause()
            } finally {
                if (gen == generation) {
                    pausePending = false
                    player.volume = start
                    savedVolume = null
                    activeJob = null
                }
            }
        }
    }

    fun stop(player: ExoPlayer?) {
        generation++
        pausePending = false
        activeJob?.cancel()
        activeJob = null
        val restore = savedVolume
        savedVolume = null
        if (restore != null) {
            player?.volume = restore.coerceIn(0.05f, 1f)
        }
    }

    companion object {
        const val MICRO_STEP_MS = 30L
        const val MICRO_FADE_IN_STEPS = 6   // 180ms
        const val MICRO_FADE_OUT_STEPS = 5  // 150ms
    }
}
