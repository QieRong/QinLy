package com.qinly.music.playback

import com.qinly.music.data.BackupJson
import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.OpenCatalogCatalog
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import java.net.URLEncoder

/**
 * 公开开放扩展源（音源 G / 音源 H）纯 Kotlin JSON 解析与直链构造器：
 * 复用 BackupJson，不依赖 Android stub org.json，支持纯 JVM 回归测试。
 */
internal object OpenCatalogParsers {
    private const val APP_NAME = "Qinly"
    private val safeRemoteId = Regex("[A-Za-z0-9._-]{1,80}")
    private val allowedAudioExt = setOf("flac", "mp3", "ogg", "wav", "m4a")

    internal data class OpenAudioFile(
        val url: String,
        val ext: String,
        val durationSec: Long,
    )

    fun parseOpenGSearch(
        rawJson: String,
        query: String,
        page: Int,
        pageSize: Int,
        source: MusicSourceConfig = OpenCatalogCatalog.OPEN_G,
    ): MusicSearchPage? {
        val root = BackupJson.parseObject(rawJson) ?: return null
        val rows = root["data"] as? List<*> ?: return null
        val hits = rows.mapNotNull { item ->
            val obj = item as? Map<*, *> ?: return@mapNotNull null
            if (obj["is_streamable"] == false) return@mapNotNull null
            val remoteId = obj["id"]?.toString()?.trim()?.takeIf(safeRemoteId::matches) ?: return@mapNotNull null
            val trackId = source.trackId(remoteId) ?: return@mapNotNull null
            val title = (obj["title"] as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val user = obj["user"] as? Map<*, *>
            val artist = (user?.get("name") as? String)?.trim().orEmpty()
            val genre = (obj["genre"] as? String)?.trim().orEmpty()
            val sec = numberToLong(obj["duration"]).coerceIn(0L, 86_400L)
            val durationMs = sec * 1000L
            val artMap = obj["artwork"] as? Map<*, *>
            val cover = listOf("480x480", "1000x1000", "150x150")
                .firstNotNullOfOrNull { k -> (artMap?.get(k) as? String)?.trim()?.takeIf { it.isNotEmpty() } }
                ?.let(MusicSourceConfig::httpsUri)
                ?.toASCIIString()
            SearchHit(
                Track(
                    id = trackId,
                    title = title.take(300),
                    artist = artist.take(300),
                    album = genre.take(300),
                    duration = formatDuration(sec),
                    durationMs = durationMs,
                    source = TrackSource.Imported,
                    artworkUrl = cover,
                    downloadable = true,
                ),
            )
        }
        if (rows.isNotEmpty() && hits.isEmpty()) return null
        val nextPage = if (rows.size >= pageSize && hits.isNotEmpty()) page + 1 else null
        return MusicSearchPage(SearchRanking.rank(hits, query), nextPage)
    }

    fun buildOpenGStreamUrl(
        remoteId: String,
        source: MusicSourceConfig = OpenCatalogCatalog.OPEN_G,
    ): String? {
        val clean = remoteId.trim().takeIf(safeRemoteId::matches) ?: return null
        val encoded = URLEncoder.encode(clean, "UTF-8")
        return "${source.origin}${source.playPath}/$encoded/stream?app_name=$APP_NAME"
    }

    fun parseOpenHSearch(
        rawJson: String,
        query: String,
        page: Int,
        pageSize: Int,
        source: MusicSourceConfig = OpenCatalogCatalog.OPEN_H,
    ): MusicSearchPage? {
        val rows = BackupJson.parseArray(rawJson) ?: return null
        val hits = rows.mapNotNull { item ->
            val obj = item as? Map<*, *> ?: return@mapNotNull null
            val remoteId = obj["upload_id"]?.toString()?.trim()?.takeIf(safeRemoteId::matches) ?: return@mapNotNull null
            val trackId = source.trackId(remoteId) ?: return@mapNotNull null
            val title = (obj["upload_name"] as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val files = extractOpenHFiles(obj)
            if (files.isEmpty()) return@mapNotNull null
            val artist = (obj["user_name"] as? String)?.trim().orEmpty()
            val sec = files.firstOrNull { it.durationSec > 0L }?.durationSec ?: 0L
            SearchHit(
                Track(
                    id = trackId,
                    title = title.take(300),
                    artist = artist.take(300),
                    album = "",
                    duration = formatDuration(sec),
                    durationMs = sec * 1000L,
                    source = TrackSource.Imported,
                    artworkUrl = null,
                    downloadable = true,
                ),
            )
        }
        if (rows.isNotEmpty() && hits.isEmpty()) return null
        val nextPage = if (rows.size >= pageSize && hits.isNotEmpty()) page + 1 else null
        return MusicSearchPage(SearchRanking.rank(hits, query), nextPage)
    }

    fun resolveOpenHStreamFromJson(rawJson: String, quality: Quality): String? {
        val rows = BackupJson.parseArray(rawJson) ?: return null
        val first = rows.firstOrNull() as? Map<*, *> ?: return null
        val files = extractOpenHFiles(first)
        if (files.isEmpty()) return null
        val preferLossless = quality == Quality.LOSSLESS
        val picked = when {
            preferLossless -> files.firstOrNull { it.ext == "flac" }
                ?: files.firstOrNull { it.ext == "mp3" }
                ?: files.first()
            else -> files.firstOrNull { it.ext == "mp3" }
                ?: files.firstOrNull { it.ext == "flac" }
                ?: files.first()
        }
        return picked.url
    }

    internal fun extractOpenHFiles(uploadObj: Map<*, *>): List<OpenAudioFile> {
        val rawFiles = uploadObj["files"] as? List<*> ?: return emptyList()
        return rawFiles.mapNotNull { item ->
            val fileObj = item as? Map<*, *> ?: return@mapNotNull null
            val rawUrl = (fileObj["download_url"] as? String)?.trim() ?: return@mapNotNull null
            val validUri = MusicSourceConfig.httpsUri(rawUrl) ?: return@mapNotNull null
            val path = validUri.path.orEmpty().lowercase()
            val ext = path.substringAfterLast('.', "")
            if (ext !in allowedAudioExt) return@mapNotNull null
            val formatInfo = fileObj["file_format_info"] as? Map<*, *>
            val sec = parseClockOrSeconds(formatInfo?.get("ps"))
            OpenAudioFile(validUri.toASCIIString(), ext, sec)
        }
    }

    private fun parseClockOrSeconds(value: Any?): Long {
        if (value == null) return 0L
        if (value is Number) return value.toLong().coerceIn(0L, 86_400L)
        val text = value.toString().trim()
        if (text.isEmpty()) return 0L
        text.toDoubleOrNull()?.let { return it.toLong().coerceIn(0L, 86_400L) }
        val parts = text.split(':')
        if (parts.size == 2) {
            val m = parts[0].toLongOrNull() ?: return 0L
            val s = parts[1].toLongOrNull() ?: return 0L
            return (m * 60 + s).coerceIn(0L, 86_400L)
        }
        if (parts.size == 3) {
            val h = parts[0].toLongOrNull() ?: return 0L
            val m = parts[1].toLongOrNull() ?: return 0L
            val s = parts[2].toLongOrNull() ?: return 0L
            return (h * 3600 + m * 60 + s).coerceIn(0L, 86_400L)
        }
        return 0L
    }

    private fun numberToLong(value: Any?): Long = when (value) {
        is Number -> value.toLong()
        is String -> value.trim().toDoubleOrNull()?.toLong() ?: 0L
        else -> 0L
    }

    private fun formatDuration(seconds: Long): String =
        if (seconds <= 0L) "--:--" else "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
