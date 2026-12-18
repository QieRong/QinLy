package com.qinly.music.playback

import java.util.Locale

/**
 * 歌词滚动回正与逐曲时间轴偏移纯逻辑：
 * - 松手惯性停稳后停留 1.2 秒无条件递增 recenterTick 强制平滑回正当前播放句（含暂停/未切行场景）；
 * - 点击任意带时间戳歌词句立即退出浏览态、递增 recenterTick，并反向扣除该曲偏移反算真实音频时间。
 */
internal object LyricScrollPolicy {
    const val RECENTER_DELAY_MS: Long = 1_200L
    const val OFFSET_STEP_MS: Long = 500L
    const val OFFSET_MIN_MS: Long = -30_000L
    const val OFFSET_MAX_MS: Long = 30_000L

    fun clampOffset(offsetMs: Long): Long = offsetMs.coerceIn(OFFSET_MIN_MS, OFFSET_MAX_MS)

    fun stepOffset(currentMs: Long, deltaMs: Long): Long = clampOffset(currentMs + deltaMs)

    /** 正偏移表示歌词提前显示，负偏移表示歌词延后显示。 */
    fun effectivePositionMs(audioPositionMs: Long, offsetMs: Long): Long =
        (audioPositionMs + clampOffset(offsetMs)).coerceAtLeast(0L)

    /** 点击歌词句跳播时扣除偏移，保证点哪句就精准唱哪句。 */
    fun seekTargetForLine(lineTimeMs: Long, offsetMs: Long): Long =
        (lineTimeMs - clampOffset(offsetMs)).coerceAtLeast(0L)

    fun formatOffsetSeconds(offsetMs: Long): String {
        val clamped = clampOffset(offsetMs)
        val seconds = clamped / 1000.0
        val sign = if (clamped > 0L) "+" else ""
        return "$sign${String.format(Locale.ROOT, "%.1f", seconds)}s"
    }
}

/**
 * 歌词回正状态机：
 * 即使当前播放句索引未变化（例如暂停态或长副歌句内），只要 recenterTick 递增，
 * 界面侧的 LaunchedEffect 就会无条件触发一次平滑滚动回当前句居中。
 */
internal data class LyricRecenterState(
    val browsing: Boolean = false,
    val recenterTick: Int = 0,
) {
    fun onUserScrollStart(): LyricRecenterState =
        if (browsing) this else copy(browsing = true)

    fun onIdleRecenterTimeout(): LyricRecenterState =
        copy(browsing = false, recenterTick = recenterTick + 1)

    fun onManualRecenter(): LyricRecenterState =
        copy(browsing = false, recenterTick = recenterTick + 1)

    fun onTapLine(): LyricRecenterState =
        copy(browsing = false, recenterTick = recenterTick + 1)
}
