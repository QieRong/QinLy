package com.qinly.music.playback

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection

/**
 * 下载模块的远端文件探测、MediaStore 入库与本机已下载音频解析辅助。
 * 从 Downloader.kt 拆分以保持单文件职责清晰且低于 800 行。
 */
internal object DownloadMediaImporter {
    private const val DOWNLOAD_DIRECTORY = "Music/Qinly"
    private const val FILE_PROBE_BYTES = 128 * 1024
    private val initialContentRange = Regex("""bytes 0-(\d+)/(\d+|\*)""")

    fun downloadCollection(): Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }

    /** 检查该在线曲目是否已在 MediaStore 存在可读的非空本地文件。 */
    fun hasDownload(context: Context, track: Track): Boolean =
        verifiedDownloadedUri(context, track) != null

    /**
     * 查找曲目在本机已下载或本地曲库中真实存在的可播 URI：
     * 1. 先校验 AppPrefs 记录的已下载 URI（含兼容旧版无记录的 Music/Qinly 扫描）；
     * 2. 再按同录音标准（歌名 + 艺人 + 时长误差 ≤ 3s）查找本机曲库文件。
     * 命中即可直接离线秒播，避免“列表已打勾却因在线直链失效播不了”。
     */
    suspend fun resolveLocalPlayableUri(context: Context, track: Track): String? = withContext(Dispatchers.IO) {
        verifiedDownloadedUri(context, track)?.let { return@withContext it }
        LocalLibrary.findMatchingLocalUri(context, track)
    }

    private fun verifiedDownloadedUri(context: Context, track: Track): String? = try {
        val savedUri = AppPrefs.downloadedUri(context, track.id)
        if (savedUri == null) {
            findLegacyDownloadUri(context, track)
        } else {
            val valid = context.contentResolver.query(
                Uri.parse(savedUri),
                arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DURATION),
                "${MediaStore.Audio.Media.SIZE} > 0",
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use false
                val mediaDuration = cursor.getLong(1)
                track.durationMs <= 0L || mediaDuration <= 0L ||
                    LocalTrackMatcher.isSameDuration(track.durationMs, mediaDuration)
            } == true
            if (valid) savedUri else null
        }
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun findLegacyDownloadUri(context: Context, track: Track): String? {
        val collection = downloadCollection()
        val conditions = mutableListOf(
            "${MediaStore.Audio.Media.TITLE} = ?",
            "${MediaStore.Audio.Media.SIZE} > 0",
        )
        val args = mutableListOf(track.title)
        if (track.artist.isNotBlank()) {
            conditions += "${MediaStore.Audio.Media.ARTIST} = ?"
            args += track.artist
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            conditions += "${MediaStore.Audio.Media.RELATIVE_PATH} = ?"
            conditions += "${MediaStore.Audio.Media.OWNER_PACKAGE_NAME} = ?"
            args += "$DOWNLOAD_DIRECTORY/"
            args += context.packageName
        }
        return context.contentResolver.query(
            collection,
            arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DURATION),
            conditions.joinToString(" AND "),
            args.toTypedArray(),
            null,
        )?.use { cursor ->
            if (cursor.count != 1 || !cursor.moveToFirst()) return@use null
            val id = cursor.getLong(0)
            val mediaDuration = cursor.getLong(1)
            val durationOk = track.durationMs <= 0L || mediaDuration <= 0L ||
                LocalTrackMatcher.isSameDuration(track.durationMs, mediaDuration)
            if (durationOk) ContentUris.withAppendedId(collection, id).toString() else null
        }
    }

    suspend fun probeRemoteFile(
        initialUrl: String,
        userAgent: String,
        dnsResolver: (String) -> Array<java.net.InetAddress> = java.net.InetAddress::getAllByName,
        open: (URL) -> URLConnection,
    ): Downloader.FileDetails? {
        val coroutine = currentCoroutineContext()
        var currentUrl = initialUrl
        var connection: HttpURLConnection? = null
        return try {
            var activeConn: HttpURLConnection? = null
            var status = -1
            for (hop in 0..DownloadTransfer.MAX_REDIRECT_HOPS) {
                coroutine.ensureActive()
                if (QinlyHttp.validateAndResolveUrl(currentUrl, dnsResolver = dnsResolver) != null) return null
                val parsed = URL(currentUrl)
                val req = (open(parsed) as? HttpURLConnection)?.apply {
                    connectTimeout = 4_000
                    readTimeout = 5_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty("Accept-Encoding", "identity")
                    setRequestProperty("Range", "bytes=0-${FILE_PROBE_BYTES - 1}")
                } ?: return null
                connection = req
                val code = req.responseCode
                if (code in 300..399) {
                    val loc = req.getHeaderField("Location")?.trim().orEmpty()
                    req.disconnect()
                    if (loc.isEmpty() || hop >= DownloadTransfer.MAX_REDIRECT_HOPS) return null
                    currentUrl = URL(parsed, loc).toExternalForm()
                    continue
                }
                activeConn = req
                status = code
                break
            }
            val request = activeConn ?: return null
            connection = request
            val encoding = request.contentEncoding
            if (encoding != null && !encoding.equals("identity", ignoreCase = true)) return null
            val sizeBytes = when (status) {
                HttpURLConnection.HTTP_OK -> request.contentLengthLong.takeIf { it > 0 }
                HttpURLConnection.HTTP_PARTIAL -> {
                    val range = initialContentRange.matchEntire(request.getHeaderField("Content-Range")?.trim().orEmpty())
                        ?: return null
                    val end = range.groupValues[1].toLongOrNull() ?: return null
                    range.groupValues[2].toLongOrNull()?.takeIf { it > end }
                }
                else -> return null
            }
            val prefix = ByteArray(minOf(sizeBytes ?: FILE_PROBE_BYTES.toLong(), FILE_PROBE_BYTES.toLong()).toInt())
            var prefixSize = 0
            request.inputStream.use { input ->
                while (prefixSize < prefix.size) {
                    coroutine.ensureActive()
                    val read = input.read(prefix, prefixSize, prefix.size - prefixSize)
                    if (read < 0) break
                    prefixSize += read
                }
            }
            coroutine.ensureActive()
            if (prefixSize == 0) null else AudioContainerProbe.probePrefix(prefix, prefixSize, sizeBytes)
        } catch (_: IOException) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    fun importToMediaStore(
        context: Context,
        file: File,
        track: Track,
        album: String,
        durationMs: Long,
        container: AudioContainer,
    ): Pair<Uri, Track>? {
        val name = Downloader.fileName(track, container)
        val nowSeconds = System.currentTimeMillis() / 1000L
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.TITLE, track.title)
            put(MediaStore.Audio.Media.ARTIST, track.artist)
            put(MediaStore.Audio.Media.ALBUM, album)
            put(MediaStore.Audio.Media.MIME_TYPE, container.mimeType)
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            put(MediaStore.Audio.Media.SIZE, file.length())
            if (durationMs > 0L) put(MediaStore.Audio.Media.DURATION, durationMs)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, "$DOWNLOAD_DIRECTORY/")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(downloadCollection(), values) ?: return null
        return try {
            checkNotNull(context.contentResolver.openOutputStream(uri)).use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // 置 IS_PENDING=0 时同步重申 IS_MUSIC 与完整元数据，避免部分 ROM 现代扫描器重置字段。
                val done = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                    put(MediaStore.Audio.Media.TITLE, track.title)
                    put(MediaStore.Audio.Media.ARTIST, track.artist)
                    put(MediaStore.Audio.Media.ALBUM, album)
                    put(MediaStore.Audio.Media.SIZE, file.length())
                    if (durationMs > 0L) put(MediaStore.Audio.Media.DURATION, durationMs)
                }
                check(context.contentResolver.update(uri, done, null, null) == 1)
            }
            val mediaId = uri.lastPathSegment ?: track.id
            val normalizedUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaId.all(Char::isDigit)) {
                ContentUris.withAppendedId(
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
                    mediaId.toLong(),
                )
            } else {
                uri
            }
            val localTrack = Track(
                id = mediaId,
                title = track.title.ifBlank { "未知曲目" },
                artist = track.artist.ifBlank { "未知艺人" },
                album = album,
                duration = LocalLibrary.formatDuration(durationMs),
                uri = normalizedUri.toString(),
                durationMs = durationMs,
                dateAdded = nowSeconds,
                source = TrackSource.Local,
            )
            // 先登记 recentInserted 再触发 MediaStore 变更通知，彻底杜绝 ContentObserver 抢跑覆盖。
            LocalLibrary.recordInserted(localTrack)
            notifyMediaStoreInserted(context, normalizedUri, uri, container.mimeType)
            normalizedUri to localTrack
        } catch (_: Exception) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            null
        }
    }

    private fun notifyMediaStoreInserted(context: Context, normalizedUri: Uri, rawUri: Uri, mimeType: String) {
        val resolver = context.contentResolver
        runCatching { resolver.notifyChange(normalizedUri, null) }
        if (rawUri != normalizedUri) runCatching { resolver.notifyChange(rawUri, null) }
        runCatching { resolver.notifyChange(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, null) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+ 通过 insert + IS_PENDING=0 已由 MediaProvider 原生入库；
            // 严禁再重复调用 MediaScannerConnection.scanFile 触发 ModernMediaScanner 覆盖 IS_MUSIC/标签。
            runCatching { resolver.notifyChange(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), null) }
            return
        }
        val insertedPath = runCatching {
            resolver.query(rawUri, arrayOf("_data"), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        if (!insertedPath.isNullOrBlank()) {
            runCatching {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(insertedPath),
                    arrayOf(mimeType),
                ) { _, scannedUri ->
                    if (scannedUri != null) runCatching { resolver.notifyChange(scannedUri, null) }
                    runCatching { resolver.notifyChange(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, null) }
                }
            }
        }
    }
}
