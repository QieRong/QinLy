package com.qinly.music.playback

import android.content.Context
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.SongEdits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 独立于界面的后台歌词追踪器：挂载于 PlaybackService 生命周期内，
 * 按当前曲目与 100ms 播放进度统一输出当前句原文，同时驱动桌面歌词与锁屏/蓝牙单行歌词，
 * 避免切到桌面或离开播放页后歌词停滞不刷新。
 */
internal class BackgroundLyricsTracker(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private data class TimedTrack(
        val id: String? = null,
        val lines: List<LyricLine> = emptyList(),
        val offsetMs: Long = 0L,
    )
    private val _timedLines = MutableStateFlow(TimedTrack())
    private val _currentOriginalLine = MutableStateFlow<String?>(null)
    val currentOriginalLine: StateFlow<String?> = _currentOriginalLine.asStateFlow()

    private var loadJob: Job? = null
    private var started = false

    private data class TrackKey(
        val needLyrics: Boolean,
        val trackId: String?,
        val durationMs: Long,
        val lyricsMetadataReady: Boolean,
        val embedded: TrackLyrics?,
        val editRevision: Int,
    )

    fun start() {
        if (started) return
        started = true
        val needLyricsFlow = combine(
            AppPrefs.desktopLyricsFlow(appContext),
            AppPrefs.lockScreenLyricsFlow(appContext),
            AppPrefs.bluetoothLyricsFlow(appContext),
        ) { desktop, lockScreen, bluetooth -> desktop || lockScreen || bluetooth }.distinctUntilChanged()

        // 曲目、编辑版本、内嵌歌词或开关变化时按需加载；开关全关时不触碰磁盘与网络。
        scope.launch {
            combine(
                needLyricsFlow,
                PlaybackController.state,
                SongEdits.revision,
            ) { need, playback, revision ->
                val track = playback.current
                val effectiveDuration = if (playback.lyricsMetadataReady) playback.durationMs else track?.durationMs ?: 0L
                TrackKey(
                    needLyrics = need,
                    trackId = track?.id,
                    durationMs = effectiveDuration,
                    lyricsMetadataReady = playback.lyricsMetadataReady,
                    embedded = playback.embeddedLyrics,
                    editRevision = revision,
                )
            }.distinctUntilChanged().collect { key ->
                // 快速切歌时取消旧曲目加载任务，确保只落盘最新曲目的歌词。
                loadJob?.cancel()
                if (_timedLines.value.id != key.trackId) _timedLines.value = TimedTrack()
                if (!key.needLyrics || key.trackId == null) {
                    _timedLines.value = TimedTrack()
                    return@collect
                }
                val snapshot = PlaybackController.state.value
                val track = snapshot.current
                if (track == null || track.id != key.trackId) {
                    _timedLines.value = TimedTrack()
                    return@collect
                }
                loadJob = scope.launch {
                    val (resolved, offsetMs) = resolveTimedLyrics(snapshot)
                    if (PlaybackController.state.value.current?.id == track.id) {
                        _timedLines.value = TimedTrack(track.id, resolved, offsetMs)
                    }
                }
            }
        }

        // 随 100ms 独立进度流实时计算当前句原文；暂停或无词时立即归零为 null（后台服务独立订阅不受前台生命周期暂停影响）。
        scope.launch {
            combine(
                needLyricsFlow,
                PlaybackController.state,
                PlaybackController.position,
                _timedLines,
            ) { need, playback, pos, lines ->
                val trackId = playback.current?.id
                if (!need || !playback.isPlaying || trackId == null || trackId != lines.id) null
                else extractOriginalLyricLine(
                    lines.lines,
                    LyricScrollPolicy.effectivePositionMs(pos.positionFor(trackId), lines.offsetMs),
                )
            }.distinctUntilChanged().collect { line ->
                _currentOriginalLine.value = line
            }
        }
    }

    fun stop() {
        loadJob?.cancel()
        loadJob = null
        _timedLines.value = TimedTrack()
        _currentOriginalLine.value = null
        started = false
    }

    private suspend fun resolveTimedLyrics(playback: PlaybackState): Pair<List<LyricLine>, Long> {
        val track = playback.current ?: return emptyList<LyricLine>() to 0L
        return try {
            val edit = SongEdits.get(appContext, track)
            val offsetMs = edit?.lyricOffsetMs ?: 0L
            val display = edit?.applyTo(track) ?: track
            val editedLyrics = edit?.lyrics?.takeIf(String::isNotBlank)?.let(Lyrics::fromEmbedded)
            val raw: TrackLyrics? = when {
                editedLyrics != null -> editedLyrics
                else -> {
                    val fileLines = withContext(Dispatchers.IO) { Lyrics.loadFile(appContext, track) }
                    when {
                        fileLines.isNotEmpty() -> TrackLyrics(fileLines)
                        !playback.embeddedLyrics?.timed.isNullOrEmpty() -> playback.embeddedLyrics
                        else -> {
                            val dur = if (playback.lyricsMetadataReady && playback.durationMs > 0L) {
                                playback.durationMs
                            } else {
                                track.durationMs
                            }
                            if (dur > 0L) {
                                OnlineLyrics.match(appContext, display.copy(durationMs = dur))
                            } else {
                                null
                            }
                        }
                    }
                }
            }
            if (raw == null || raw.timed.isEmpty()) return emptyList<LyricLine>() to offsetMs
            val simplified = LyricDisplay.simplified(appContext, raw)
            simplified.timed to offsetMs
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList<LyricLine>() to 0L
        }
    }

    companion object {
        /**
         * 从带时间戳歌词中仅提取当前句原文：
         * 粤语/外文歌统一剥离罗马音、粤拼与中文译文，避免单行桌面词条拥挤或折行。
         */
        internal fun extractOriginalLyricLine(lines: List<LyricLine>, positionMs: Long): String? {
            if (lines.isEmpty()) return null
            val idx = Lyrics.indexAt(lines, positionMs)
            if (idx !in lines.indices) return null
            val line = lines[idx]
            val raw = line.primaryText.ifBlank { line.texts.firstOrNull().orEmpty() }
            return raw.replace('\n', ' ').trim().takeIf { it.isNotEmpty() }
        }

        /**
         * 独立决定是否向系统媒体会话（MediaSession.subtitle）推送单行歌词：
         * - 开启「锁屏与通知歌词」时常驻推送；
         * - 仅开启「车载与蓝牙歌词」时，仅当音频路由处于蓝牙外设（车载/手表/耳机）才推送。
         */
        internal fun resolveSystemMetadataLyric(
            lockScreenEnabled: Boolean,
            bluetoothEnabled: Boolean,
            isBluetoothRoute: Boolean,
            lyricLine: String?,
        ): String? {
            val cleaned = lyricLine?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return if (lockScreenEnabled || (bluetoothEnabled && isBluetoothRoute)) cleaned else null
        }
    }
}
