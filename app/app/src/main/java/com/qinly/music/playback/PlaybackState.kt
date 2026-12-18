package com.qinly.music.playback

import com.qinly.music.data.Track

/** 播放模式：Sequential 表示列表循环（保留枚举名兼容既有持久化键值）。 */
enum class PlayMode { Sequential, RepeatOne, Shuffle }

/**
 * 高频播放进度流快照（100ms 刷新）。
 * 与低频 [PlaybackState] 拆离，确保普通列表、歌单与设置页不会因进度更新每秒重组 10 次。
 */
data class PlaybackPosition(
    val trackId: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val canSeek: Boolean = false,
) {
    fun progressFor(expectedTrackId: String?): Float {
        if (expectedTrackId == null || trackId != expectedTrackId || durationMs <= 0L) return 0f
        return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    fun positionFor(expectedTrackId: String?): Long =
        if (expectedTrackId != null && trackId == expectedTrackId) positionMs else 0L
}

/** 低频播放会话状态：曲目、队列、播停、模式、音效与元数据变化时更新，不再随 100ms ticker 刷新。 */
data class PlaybackState(
    val queue: List<Track> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val canSeek: Boolean = false,
    val speed: Float = 1f,
    val error: String? = null,
    val mode: PlayMode = PlayMode.Sequential,
    val shuffleOrder: List<String> = emptyList(),
    val nextShuffleId: String? = null,
    val embeddedLyrics: TrackLyrics? = null,
    val lyricsMetadataReady: Boolean = false,
    val audioSpec: AudioSpec? = null,
    val replayGain: ReplayGainResult = ReplayGainResult(),
) {
    val current: Track? get() = queue.getOrNull(index)
    val hasQueue: Boolean get() = queue.isNotEmpty() && index in queue.indices
}
