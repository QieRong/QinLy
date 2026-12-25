package com.qinly.music.playback

import androidx.media3.common.C
import com.qinly.music.data.TrackSource

/**
 * 息屏在线播放唤醒模式策略（纯 Kotlin，无 Android 运行时依赖，供 [PlaybackController] 与 JVM 单测共用）。
 *
 * - 实际播放网络流（`http://` / `https://`）或在活跃播态下异步解析在线曲目时选用 `WAKE_MODE_NETWORK`；
 * - 本地文件（`content://` / `file://` / `android.resource://` / 绝对路径）及暂停、结束、出错、空队列、释放时
 *   统一保持或回落 `WAKE_MODE_LOCAL`，避免遗留额外 Wi-Fi 锁。
 */
internal object PlaybackWakeModePolicy {

    fun isNetworkUri(uri: String?): Boolean {
        val normalized = uri?.trim()?.lowercase() ?: return false
        return normalized.startsWith("http://") || normalized.startsWith("https://")
    }

    fun isLocalUri(uri: String?): Boolean {
        val normalized = uri?.trim()?.lowercase() ?: return false
        return normalized.startsWith("content://") ||
            normalized.startsWith("file://") ||
            normalized.startsWith("android.resource://") ||
            normalized.startsWith("/")
    }

    /** 按解析后的实际 URI、曲目来源与当前活跃播态选择 Media3 唤醒模式。 */
    fun resolveWakeMode(
        resolvedUri: String?,
        trackSource: TrackSource?,
        activePlayback: Boolean,
    ): Int {
        if (!activePlayback) return C.WAKE_MODE_LOCAL
        if (isLocalUri(resolvedUri)) return C.WAKE_MODE_LOCAL
        if (isNetworkUri(resolvedUri)) return C.WAKE_MODE_NETWORK
        return if (trackSource != null && trackSource != TrackSource.Local) {
            C.WAKE_MODE_NETWORK
        } else {
            C.WAKE_MODE_LOCAL
        }
    }
}
