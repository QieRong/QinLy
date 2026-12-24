package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import java.security.MessageDigest
import java.util.Locale

internal data class PendingRequest(
    val track: Track,
    val downloadFrom: Track,
    val quality: Quality,
    val allowCrossFallback: Boolean = false,
    val targetSourceId: String? = null,
)

/** 仅确定续传键，不做文件操作。默认项沿用旧键。 */
internal fun partFileName(track: Track, downloadFrom: Track, quality: Quality, targetSourceId: String?): String {
    val baseKey = if (track.source == TrackSource.Kuwo && track.id == downloadFrom.id && targetSourceId == null) {
        track.id.replace(':', '-')
    } else {
        val raw = "${track.id}\n${downloadFrom.id}\n${targetSourceId.orEmpty()}"
        MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
    }
    val key = if (quality == Downloader.DEFAULT_QUALITY) baseKey else "$baseKey-${quality.name.lowercase(Locale.ROOT)}"
    return "$key.part"
}

internal fun taggedFileName(track: Track, container: AudioContainer = AudioContainer.MP3): String {
    val base = track.artist.ifBlank { "未知艺人" } + " - " + track.title
    val safe = base.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
    return (if (safe.length > 100) safe.take(100) else safe) + container.extension
}

/** 失败发生在哪个阶段都不能覆盖最初选择。旧任务保留原始换源策略。 */
internal fun DownloadTaskRecord.retryRequest() =
    PendingRequest(track, downloadFrom, quality, allowCrossFallback && targetSourceId == null, targetSourceId)

internal fun retryAfterFailure(
    initial: PendingRequest?,
    record: DownloadTaskRecord?,
    fallback: PendingRequest,
): PendingRequest {
    val request = initial ?: record?.retryRequest() ?: fallback
    return if (request.targetSourceId == null) request else request.copy(allowCrossFallback = false)
}
