package com.qinly.music.playback

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.StatFs
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.MusicSourcePrefs
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection

private const val MIN_REQUIRED_FREE_BYTES = 24L * 1024L * 1024L

internal fun downloadPartFile(
    context: Context,
    track: Track,
    downloadFrom: Track,
    quality: Quality = Downloader.DEFAULT_QUALITY,
    targetSourceId: String? = null,
): File = File(File(context.cacheDir, "download"), partFileName(track, downloadFrom, quality, targetSourceId))

internal fun activeWifiNetwork(context: Context): Network? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val network = connectivity.activeNetwork ?: return null
    return network.takeIf {
        connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }
}

internal fun isDownloadOfflineBlocked(context: Context): Boolean = AppPrefs.offlineOnly(context)

internal fun isDownloadWifiAllowed(context: Context): Boolean =
    !AppPrefs.wifiDownloadsOnly(context) || activeWifiNetwork(context) != null

internal fun canUseDownloadNetwork(context: Context): Boolean =
    !isDownloadOfflineBlocked(context) && isDownloadWifiAllowed(context)

internal fun openDownloadTransfer(context: Context, url: URL): URLConnection {
    if (AppPrefs.offlineOnly(context)) throw IOException(Downloader.OFFLINE_PAUSED)
    if (!AppPrefs.wifiDownloadsOnly(context)) return url.openConnection()
    val wifi = activeWifiNetwork(context) ?: throw IOException(Downloader.WIFI_REQUIRED)
    // 绑定网络先用同一 Network 的 DNS 复核，降低指向私网风险；解析与实际建连仍可能分离。
    if (QinlyHttp.resolveAndValidateHost(url.host, dnsResolver = wifi::getAllByName) != null) {
        throw IOException(Downloader.REDIRECT_BLOCKED)
    }
    return wifi.openConnection(url)
}

internal fun hasEnoughDownloadDiskSpace(dir: File, expectedBytes: Long = -1L): Boolean = try {
    dir.mkdirs()
    val needed = if (expectedBytes > 0L) maxOf(expectedBytes * 3L, MIN_REQUIRED_FREE_BYTES) else MIN_REQUIRED_FREE_BYTES
    StatFs(dir.absolutePath).availableBytes >= needed
} catch (_: Exception) {
    true
}

internal fun hasDownloadWritePermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
        context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

internal suspend fun fetchDownloadLyricsText(context: Context, track: Track): String? = try {
    val l = OnlineLyrics.match(context, track)
    when {
        l == null -> null
        l.timed.isNotEmpty() -> Lyrics.formatTimedLrc(l.timed)
        l.plain.isNotEmpty() -> l.plain.joinToString("\n")
        else -> null
    }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

internal suspend fun prepareTaggedAudioFile(
    context: Context,
    part: File,
    prepared: File,
    track: Track,
    album: String,
    durationMs: Long,
    container: AudioContainer,
): File {
    if (container != AudioContainer.MP3 && container != AudioContainer.FLAC) return part
    part.copyTo(prepared, overwrite = true)
    val lyric = fetchDownloadLyricsText(context, track.copy(durationMs = durationMs))
    val artwork = KuwoSource.fetchArtwork(track)
    val cover = artwork?.bytes
    val coverMime = artwork?.mimeType ?: "image/jpeg"
    val tagged = when (container) {
        AudioContainer.MP3 -> Id3Writer.write(prepared, track.title, track.artist, album, lyric, cover, coverMime)
        AudioContainer.FLAC -> FlacTagWriter.write(prepared, track.title, track.artist, album, lyric, cover, coverMime)
        else -> false
    }
    return if (tagged && AudioContainerProbe.verify(prepared, durationMs) != null) prepared else part
}

internal suspend fun inspectRemoteDownloadFile(
    context: Context,
    track: Track,
    quality: Quality,
    userAgent: String,
): Downloader.FileDetails? = withContext(Dispatchers.IO) {
    if (!canUseDownloadNetwork(context)) return@withContext null
    val candidates = if (track.source == TrackSource.Kuwo && (quality == Quality.HIGH || quality == Quality.LOSSLESS)) {
        listOf(quality, Quality.NORMAL)
    } else {
        listOf(quality)
    }
    var lastUrl: String? = null
    for (candidate in candidates) {
        val url = OnlineMusicSources.downloadUrl(context, track, candidate) ?: continue
        if (url == lastUrl) continue
        lastUrl = url
        val details = DownloadMediaImporter.probeRemoteFile(url, userAgent) { openDownloadTransfer(context, it) }
            ?: continue
        return@withContext details
    }
    null
}

/** 解析批量指定目标源时的合规曲目（必须通过来源下载权限与同录音校验）。 */
internal suspend fun resolveEffectiveDownloadFrom(
    context: Context,
    track: Track,
    downloadFrom: Track,
    targetSourceId: String?,
): Track? {
    if (targetSourceId == null) return downloadFrom
    val sel = MusicSourcePrefs.observe(context).value
    val targetCfg = sel.activeSearchSources.firstOrNull { it.id == targetSourceId }
    val originCfg = OnlineMusicSources.sourceOfTrack(sel, downloadFrom)
    return when {
        !canSourceDownload(sel, targetCfg) -> null
        originCfg?.id == targetCfg?.id -> downloadFrom.takeIf {
            canDownloadMatchedCandidate(track, it, targetCfg, sel)
        }
        else -> OnlineMusicSources.findSameTrackInSource(targetCfg!!, track, sel.activeLxSource)?.takeIf {
            canDownloadMatchedCandidate(track, it, targetCfg, sel)
        }
    }
}

/** 执行传输并在 403/404/410 直链过期时仅作一次失效刷新重取（政策暂停绝不重取）。 */
internal suspend fun fetchDownloadWithSingleRefresh(
    context: Context,
    initialUrl: String,
    effectiveFrom: Track?,
    part: File,
    quality: Quality,
    allowCross: Boolean,
    userAgent: String,
    onProgress: (Float) -> Unit,
    onConnectionOpened: (HttpURLConnection?) -> Unit,
): DownloadTransfer.TransferResult {
    var url = initialUrl
    var transfer = DownloadTransfer.fetchResult(
        url = url,
        part = part,
        userAgent = userAgent,
        networkAllowed = { isDownloadWifiAllowed(context) },
        offlineAllowed = { !isDownloadOfflineBlocked(context) },
        onProgress = onProgress,
        open = { openDownloadTransfer(context, it) },
        onConnectionOpened = onConnectionOpened,
    )
    if (!transfer.ok &&
        transfer.failure != TransferFailure.OfflinePaused &&
        transfer.failure != TransferFailure.WifiRequired &&
        transfer.httpStatus in setOf(403, 404, 410) &&
        effectiveFrom != null
    ) {
        OnlineMusicSources.invalidateDownloadUrl(effectiveFrom.id)
        val refreshed = OnlineMusicSources.downloadUrl(
            context = context,
            track = effectiveFrom,
            quality = quality,
            allowCrossFallback = allowCross,
            bypassCache = true,
        )
        if (!refreshed.isNullOrBlank() && refreshed != url) {
            url = refreshed
            transfer = DownloadTransfer.fetchResult(
                url = url,
                part = part,
                userAgent = userAgent,
                networkAllowed = { isDownloadWifiAllowed(context) },
                offlineAllowed = { !isDownloadOfflineBlocked(context) },
                onProgress = onProgress,
                open = { openDownloadTransfer(context, it) },
                onConnectionOpened = onConnectionOpened,
            )
        }
    }
    return transfer
}
