package com.qinly.music.playback

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 本地音频库：
 * 1. 读取 MediaStore 音频并通过 LocalMusicFilter 科学过滤（不再死卡 IS_MUSIC != 0）；
 * 2. 合并用户通过 SAF 关联的外部音乐目录（方案 3B，只关联不复制文件），精准跨源去重；
 * 3. 在新下载刚入库时保留短窗口增量兜底，消除 MediaStore 索引延迟闪烁。
 */
object LocalLibrary {

    private const val RECENT_INSERT_TTL_MS = 60_000L

    private data class RecentEntry(val track: Track, val recordedAtMs: Long)

    private val recentInserted = CopyOnWriteArrayList<RecentEntry>()

    /** 下载入库完成后登记新曲目，防止 MediaStore 异步索引延迟期间被全量扫描覆盖。 */
    internal fun recordInserted(track: Track, nowMs: Long = System.currentTimeMillis()) {
        recentInserted.removeAll { it.track.uri == track.uri || it.track.id == track.id }
        recentInserted.add(RecentEntry(track, nowMs))
    }

    /** 增量合并刚入库曲目：同 uri/id 去重更新，新曲目按标题升序插入以对齐 MediaStore 查询序。 */
    internal fun mergeTrack(current: List<Track>, inserted: Track): List<Track> {
        val filtered = current.filterNot {
            (inserted.uri != null && it.uri == inserted.uri) || it.id == inserted.id
        }
        return (filtered + inserted).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    }

    internal fun clearRecentForTest() {
        recentInserted.clear()
    }

    /** 仅扫描用户关联的 SAF 外部文件夹（无全盘音频权限时也可独立工作）。 */
    suspend fun scanLinkedOnly(context: Context): List<Track> {
        val minDurationSec = AppPrefs.minLocalDurationSec(context)
        return LinkedFolderScanner.scanAll(context, minDurationSec)
    }

    /** 手动触发公共 Music/ 与 Download/ 目录媒体扫描，帮助把第三方刚下载的新歌刷入系统 MediaStore。 */
    fun triggerPublicMediaScan(context: Context, onComplete: (() -> Unit)? = null) {
        val roots = buildList {
            runCatching { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC) }
                .getOrNull()?.takeIf { it.isDirectory }?.let { musicDir ->
                    add(musicDir.absolutePath)
                    File(musicDir, "Qinly").takeIf { it.isDirectory }?.let { add(it.absolutePath) }
                }
            runCatching { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }
                .getOrNull()?.takeIf { it.isDirectory }?.let { add(it.absolutePath) }
        }.distinct()
        if (roots.isEmpty()) {
            onComplete?.invoke()
            return
        }
        var remaining = roots.size
        runCatching {
            MediaScannerConnection.scanFile(context.applicationContext, roots.toTypedArray(), null) { _, _ ->
                remaining--
                if (remaining <= 0) onComplete?.invoke()
            }
        }.onFailure { onComplete?.invoke() }
    }

    suspend fun scan(context: Context, artist: String? = null, includeLinked: Boolean = true): List<Track> =
        withContext(Dispatchers.IO) {
            val minDurationSec = AppPrefs.minLocalDurationSec(context)
            val resolver: ContentResolver = context.contentResolver
            val projection = buildList {
                add(MediaStore.Audio.Media._ID)
                add(MediaStore.Audio.Media.TITLE)
                add(MediaStore.Audio.Media.ARTIST)
                add(MediaStore.Audio.Media.ALBUM)
                add(MediaStore.Audio.Media.DURATION)
                add(MediaStore.Audio.Media.DATE_ADDED)
                add(MediaStore.Audio.Media.SIZE)
                add(MediaStore.Audio.Media.DISPLAY_NAME)
                add(MediaStore.Audio.Media.MIME_TYPE)
                add(MediaStore.Audio.Media.IS_MUSIC)
                add(MediaStore.Audio.Media.IS_RINGTONE)
                add(MediaStore.Audio.Media.IS_NOTIFICATION)
                add(MediaStore.Audio.Media.IS_ALARM)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    add(MediaStore.Audio.Media.RELATIVE_PATH)
                } else {
                    add("_data")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    add(MediaStore.Audio.Media.IS_RECORDING)
                }
            }.toTypedArray()

            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }

            val conditions = mutableListOf("${MediaStore.Audio.Media.SIZE} > 0")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                conditions += "${MediaStore.Audio.Media.IS_PENDING} = 0"
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                conditions += "${MediaStore.Audio.Media.IS_TRASHED} = 0"
            }
            val args = mutableListOf<String>()
            if (artist != null) {
                conditions += "${MediaStore.Audio.Media.ARTIST} = ? COLLATE NOCASE"
                args += artist
            }

            val result = mutableListOf<Track>()
            resolver.query(
                uri,
                projection,
                conditions.joinToString(" AND "),
                args.takeIf { it.isNotEmpty() }?.toTypedArray(),
                "${MediaStore.Audio.Media.TITLE} ASC",
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val addedCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val nameCol = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
                val isMusicCol = c.getColumnIndex(MediaStore.Audio.Media.IS_MUSIC)
                val isRingtoneCol = c.getColumnIndex(MediaStore.Audio.Media.IS_RINGTONE)
                val isNotifCol = c.getColumnIndex(MediaStore.Audio.Media.IS_NOTIFICATION)
                val isAlarmCol = c.getColumnIndex(MediaStore.Audio.Media.IS_ALARM)
                val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                } else {
                    c.getColumnIndex("_data")
                }
                val isRecCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    c.getColumnIndex(MediaStore.Audio.Media.IS_RECORDING)
                } else -1

                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val durMs = c.getLong(durCol).coerceAtLeast(0L)
                    val size = c.getLong(sizeCol).coerceAtLeast(0L)
                    val displayName = if (nameCol >= 0) c.getString(nameCol).orEmpty() else ""
                    val mime = if (mimeCol >= 0) c.getString(mimeCol).orEmpty() else ""
                    val relPath = if (pathCol >= 0) c.getString(pathCol).orEmpty() else ""
                    val fullPath = if (relPath.isNotEmpty() && displayName.isNotEmpty() && !relPath.endsWith(displayName)) {
                        if (relPath.endsWith("/")) "$relPath$displayName" else "$relPath/$displayName"
                    } else relPath.ifEmpty { displayName }

                    val candidate = LocalMusicFilter.AudioCandidate(
                        displayName = displayName,
                        mimeType = mime,
                        path = fullPath,
                        sizeBytes = size,
                        durationMs = durMs,
                        isMusic = isMusicCol >= 0 && c.getInt(isMusicCol) != 0,
                        isRingtone = isRingtoneCol >= 0 && c.getInt(isRingtoneCol) != 0,
                        isNotification = isNotifCol >= 0 && c.getInt(isNotifCol) != 0,
                        isAlarm = isAlarmCol >= 0 && c.getInt(isAlarmCol) != 0,
                        isRecording = isRecCol >= 0 && c.getInt(isRecCol) != 0,
                    )
                    if (!LocalMusicFilter.isMusic(candidate, minDurationSec = minDurationSec)) continue

                    result += Track(
                        id = id.toString(),
                        title = c.getString(titleCol)?.takeIf(String::isNotBlank)
                            ?: LinkedFolderScanner.extractFromDisplayName(displayName).first,
                        artist = c.getString(artistCol)?.takeUnless { it == "<unknown>" || it.isBlank() } ?: "未知艺人",
                        album = c.getString(albumCol)?.takeUnless { it == "<unknown>" || it.isBlank() } ?: "未知专辑",
                        duration = formatDuration(durMs),
                        uri = ContentUris.withAppendedId(uri, id).toString(),
                        durationMs = durMs,
                        dateAdded = c.getLong(addedCol),
                    )
                }
            }
            val reconciled = reconcileRecent(result, artist)
            if (!includeLinked) return@withContext reconciled
            val linked = LinkedFolderScanner.scanAll(context, minDurationSec).let { all ->
                if (artist == null) all else all.filter { it.artist.equals(artist, ignoreCase = true) }
            }
            LocalMusicFilter.deduplicateWithLinked(reconciled, linked)
        }

    internal fun reconcileRecent(
        scanned: List<Track>,
        artist: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): List<Track> {
        if (recentInserted.isEmpty()) return scanned
        val scannedUris = scanned.mapNotNull { it.uri }.toSet()
        val scannedIds = scanned.map { it.id }.toSet()
        var merged = scanned
        for (entry in recentInserted) {
            val expired = nowMs - entry.recordedAtMs > RECENT_INSERT_TTL_MS
            val alreadyIndexed = (entry.track.uri != null && entry.track.uri in scannedUris) || entry.track.id in scannedIds
            if (expired || alreadyIndexed) {
                recentInserted.remove(entry)
                continue
            }
            if (artist == null || entry.track.artist.equals(artist, ignoreCase = true)) {
                merged = mergeTrack(merged, entry.track)
            }
        }
        return merged
    }

    internal fun formatDuration(ms: Long): String {
        if (ms <= 0) return "--:--"
        val total = ms / 1000
        val m = total / 60
        val s = total % 60
        return "%d:%02d".format(m, s)
    }

    /** 按歌名查询本机曲库并以同录音标准校验（不再死卡 IS_MUSIC != 0），供已下载/本地已有曲目零流量秒播。 */
    internal fun findMatchingLocalUri(context: Context, track: Track): String? {
        val cleanTitle = track.title.trim()
        if (cleanTitle.isEmpty()) return null
        recentInserted.firstOrNull { entry ->
            !entry.track.uri.isNullOrBlank() && LocalTrackMatcher.isSameRecording(track, entry.track)
        }?.track?.uri?.let { return it }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val projection = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.SIZE)
            add(MediaStore.Audio.Media.DISPLAY_NAME)
            add(MediaStore.Audio.Media.MIME_TYPE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.Audio.Media.RELATIVE_PATH)
        }.toTypedArray()
        val conds = mutableListOf(
            "${MediaStore.Audio.Media.SIZE} > 0",
            "${MediaStore.Audio.Media.TITLE} = ? COLLATE NOCASE",
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            conds += "${MediaStore.Audio.Media.IS_PENDING} = 0"
        }
        return try {
            context.contentResolver.query(
                collection,
                projection,
                conds.joinToString(" AND "),
                arrayOf(cleanTitle),
                null,
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val nameCol = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
                val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                } else -1
                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val durMs = c.getLong(durCol)
                    val candFilter = LocalMusicFilter.AudioCandidate(
                        displayName = if (nameCol >= 0) c.getString(nameCol).orEmpty() else "",
                        mimeType = if (mimeCol >= 0) c.getString(mimeCol).orEmpty() else "",
                        path = if (pathCol >= 0) c.getString(pathCol).orEmpty() else "",
                        sizeBytes = c.getLong(sizeCol),
                        durationMs = durMs,
                        isMusic = true,
                    )
                    if (!LocalMusicFilter.isMusic(candFilter, minDurationSec = 0)) continue
                    val candidate = Track(
                        id = id.toString(),
                        title = c.getString(titleCol).orEmpty(),
                        artist = c.getString(artistCol)?.takeUnless { it == "<unknown>" }.orEmpty(),
                        album = "",
                        duration = "",
                        durationMs = durMs,
                    )
                    val matched = if (track.durationMs > 0L && candidate.durationMs > 0L) {
                        LocalTrackMatcher.isSameRecording(track, candidate)
                    } else {
                        LocalTrackMatcher.normalizeText(track.title) == LocalTrackMatcher.normalizeText(candidate.title) &&
                            (track.artist.isBlank() || LocalTrackMatcher.normalizeText(track.artist) == LocalTrackMatcher.normalizeText(candidate.artist))
                    }
                    if (matched) {
                        return@use ContentUris.withAppendedId(collection, id).toString()
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
