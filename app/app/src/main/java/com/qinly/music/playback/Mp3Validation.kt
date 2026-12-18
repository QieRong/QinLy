package com.qinly.music.playback

import java.io.File

/** 下载与本地 MP3 回写共用。内部委托给多容器探测器 AudioContainerProbe，保持既有调用与单测完全兼容。 */
internal object Mp3Validation {
    fun verifiedDurationMs(file: File, expectedMs: Long = 0L): Long? =
        AudioContainerProbe.verify(file, expectedMs = expectedMs, requireMp3Only = true)?.durationMs

    internal fun acceptsDuration(expectedMs: Long, measuredMs: Long): Boolean =
        measuredMs > 0L && (expectedMs <= 0L || LocalTrackMatcher.isSameDuration(expectedMs, measuredMs))
}
