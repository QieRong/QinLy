package com.qinly.music.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.qinly.music.data.AppPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ReplayGain 运行时协调器：
 * - 持有独立的 [ReplayGainAudioProcessor]（挂载于 ExoPlayer AudioSink，不碰 `player.volume` 与 EQ）；
 * - 监听设置页/弹层中的 [AppPrefs.replayGainFlow]，切换模式、拖动预放大或切换防削波时毫秒级生效；
 * - 切歌时优先 0ms 命中内存缓存（含无缝预载提前预热），再叠加 `onTracksChanged` 与本地字节头回落解析。
 */
@OptIn(UnstableApi::class)
internal class ReplayGainCoordinator(
    private val scope: CoroutineScope,
    private val onResultChanged: (ReplayGainResult) -> Unit,
) {
    val processor = ReplayGainAudioProcessor()

    private var appContext: Context? = null
    private var settings: ReplayGainSettings = ReplayGainSettings()
    private var settingsJob: Job? = null
    private var probeJob: Job? = null
    private var preloadTagJob: Job? = null

    private var currentTrackId: String? = null
    private var currentTags: ReplayGainTags? = null
    private var lastResult: ReplayGainResult = ReplayGainResult()

    fun attach(context: Context) {
        val app = context.applicationContext
        appContext = app
        settings = AppPrefs.replayGain(app)
        settingsJob?.cancel()
        settingsJob = scope.launch {
            AppPrefs.replayGainFlow(app).collect { next ->
                settings = next
                recomputeAndApply()
            }
        }
        recomputeAndApply()
    }

    /** 切到新曲目时立即尝试从内存缓存命中并刷新目标线性增益；若未命中则异步探测本地文件头。 */
    fun onTrackActivated(trackId: String?, resolvedLocalUri: String?): ReplayGainResult {
        probeJob?.cancel()
        currentTrackId = trackId
        if (trackId == null) {
            currentTags = null
            return recomputeAndApply()
        }
        val cached = ReplayGainParser.peekCached(trackId)
        currentTags = cached?.takeIf { it.hasAnyGain }
        val immediate = recomputeAndApply()
        if (cached == null && !resolvedLocalUri.isNullOrBlank()) {
            scheduleLocalProbe(trackId, resolvedLocalUri)
        }
        return immediate
    }

    /** 收到 ExoPlayer 音轨元数据后优先抽取内嵌 ReplayGain；若仍缺且有本地 URI 则做字节头回落探测。 */
    fun onTracksMetadata(trackId: String, tracks: Tracks, resolvedLocalUri: String?) {
        if (trackId != currentTrackId) return
        val fromTracks = ReplayGainParser.extractFromTracks(tracks)
        if (fromTracks != null && fromTracks.hasAnyGain) {
            ReplayGainParser.putCached(trackId, fromTracks)
            currentTags = currentTags?.let { fromTracks.mergeMissing(it) } ?: fromTracks
            recomputeAndApply()
            return
        }
        if (currentTags?.hasAnyGain != true && !resolvedLocalUri.isNullOrBlank()) {
            val cached = ReplayGainParser.peekCached(trackId)
            if (cached == null) {
                scheduleLocalProbe(trackId, resolvedLocalUri)
            }
        }
    }

    /** 无缝预载下一首本地/已下载曲目时，后台提前预热其 ReplayGain 标签，切歌瞬间 0ms 生效。 */
    fun prewarmNext(trackId: String, localUri: String) {
        val ctx = appContext ?: return
        if (ReplayGainParser.peekCached(trackId) != null) return
        preloadTagJob?.cancel()
        preloadTagJob = scope.launch(Dispatchers.IO) {
            ReplayGainParser.readFromLocalUri(ctx, trackId, localUri)
        }
    }

    fun release() {
        settingsJob?.cancel()
        settingsJob = null
        probeJob?.cancel()
        probeJob = null
        preloadTagJob?.cancel()
        preloadTagJob = null
        currentTrackId = null
        currentTags = null
        processor.setTargetLinearGain(1f)
        lastResult = ReplayGainResult()
    }

    private fun scheduleLocalProbe(trackId: String, localUri: String) {
        val ctx = appContext ?: return
        probeJob?.cancel()
        probeJob = scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                ReplayGainParser.readFromLocalUri(ctx, trackId, localUri)
            } ?: return@launch
            if (currentTrackId != trackId) return@launch
            currentTags = currentTags?.mergeMissing(parsed) ?: parsed
            recomputeAndApply()
        }
    }

    private fun recomputeAndApply(): ReplayGainResult {
        val next = ReplayGainCalculator.compute(currentTags, settings)
        processor.setTargetLinearGain(next.linearGain)
        if (next != lastResult) {
            lastResult = next
            onResultChanged(next)
        }
        return next
    }
}
