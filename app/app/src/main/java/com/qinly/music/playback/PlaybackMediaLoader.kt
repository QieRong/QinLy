package com.qinly.music.playback

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import com.qinly.music.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 播放器的异步媒体加载、元数据补齐与定时任务辅助（普通类，零全局可变状态）。
 *
 * 从 [PlaybackController] 局部提取以严守单文件 ≤ 800 行，集中管理：
 * - 在线曲目解析（本机已下载优先，回退在线直链）与过渡期无 URI 占位项挂载（防空时间线掉前台）；
 * - 异步封面写入 MediaSession 与本地音频码率回退探测；
 * - 100ms 进度轮询与 350ms 队列排序防抖落盘；
 * - 切歌、暂停、停播与释放时一次性取消旧异步任务，防止迟到回调污染新曲目。
 */
internal class PlaybackMediaLoader(
    private val scope: CoroutineScope,
) {
    private var resolveJob: Job? = null
    private var artworkJob: Job? = null
    private var specProbeJob: Job? = null
    private var tickerJob: Job? = null
    private var queueSaveJob: Job? = null
    var pendingResolveTrackId: String? = null
        private set

    val isResolving: Boolean get() = resolveJob?.isActive == true
    val hasPendingQueueSave: Boolean get() = queueSaveJob != null

    fun markPendingResolve(trackId: String) {
        pendingResolveTrackId = trackId
    }

    fun clearPendingResolve() {
        pendingResolveTrackId = null
    }

    fun cancelResolve() {
        resolveJob?.cancel()
        resolveJob = null
    }

    fun cancelQueueSave() {
        queueSaveJob?.cancel()
        queueSaveJob = null
    }

    fun scheduleQueueSave(delayMs: Long, onSave: () -> Unit) {
        queueSaveJob?.cancel()
        queueSaveJob = scope.launch {
            delay(delayMs)
            queueSaveJob = null
            onSave()
        }
    }

    fun startTicker(intervalMs: Long, onTick: () -> Unit) {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (true) {
                onTick()
                delay(intervalMs)
            }
        }
    }

    fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    fun cancelAll() {
        resolveJob?.cancel()
        resolveJob = null
        artworkJob?.cancel()
        artworkJob = null
        specProbeJob?.cancel()
        specProbeJob = null
    }

    /**
     * 在线曲目异步取链或自动跳歌过渡期准备：
     * - 绝不传入无 URI 的假/空占位 `MediaItem`（避免 ExoPlayer `createMediaSource` 崩溃）；
     * - 调用 `stop()` 彻底停止旧曲解码（不调 `prepare()`，杜绝旧曲误重播），同时不调 `clearMediaItems()`，
     *   保留已有合法时间线以维持 Media3 前台通知不断链；空播放器首播则保持空态直至解析拿到真实 URI 再 `setMediaItem`。
     */
    fun prepareOnlineTransition(player: ExoPlayer, trackId: String) {
        pendingResolveTrackId = trackId
        player.stop()
        player.playWhenReady = true
    }

    /** 后台解析在线曲目可播地址（优先命中本机已下载/本地曲库零流量秒播）。 */
    fun launchResolve(
        context: Context,
        track: Track,
        refresh: Boolean,
        isStillValid: () -> Boolean,
        onResult: (uri: String?, localUri: String?) -> Unit,
    ) {
        resolveJob?.cancel()
        resolveJob = scope.launch {
            val localUri = if (!refresh) Downloader.resolveLocalPlayableUri(context, track) else null
            if (!isStillValid()) return@launch
            val uri = localUri ?: OnlineMusicSources.playUrl(context, track, refresh)
            if (!isStillValid()) return@launch
            onResult(uri, localUri)
        }
    }

    /** 异步加载并回写 MediaItem 封面字节，切歌后丢弃过期结果。 */
    fun publishArtwork(
        context: Context?,
        player: ExoPlayer?,
        track: Track,
        isStillCurrent: (ExoPlayer, String) -> Boolean,
    ) {
        val ctx = context ?: return
        val p = player ?: return
        artworkJob?.cancel()
        artworkJob = scope.launch {
            val artwork = loadSessionArtwork(ctx, track)
            val item = p.currentMediaItem ?: return@launch
            if (!isStillCurrent(p, track.id) || item.mediaId != track.id) return@launch
            p.replaceMediaItem(p.currentMediaItemIndex, PlaybackSessionHelper.withArtworkMetadata(item, artwork.bytes))
        }
    }

    /** 若解码器 Format 未提供码率，对本地音频用 MediaMetadataRetriever 补齐真实比特率。 */
    fun probeLocalSpecFallback(
        context: Context?,
        track: Track,
        currentSpec: AudioSpec?,
        isCurrentTrack: (String) -> Boolean,
        onSpecReady: (AudioSpec) -> Unit,
    ) {
        val ctx = context ?: return
        val uriString = track.uri ?: return
        specProbeJob?.cancel()
        specProbeJob = scope.launch {
            val probedBitrate = withContext(Dispatchers.IO) { PlaybackSessionHelper.probeLocalBitrate(ctx, uriString) }
                ?: return@launch
            if (!isCurrentTrack(track.id)) return@launch
            val merged = (currentSpec ?: AudioSpec()).copy(bitrateBps = probedBitrate)
            if (merged.badgeText() != null) onSpecReady(merged)
        }
    }
}
