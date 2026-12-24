package com.qinly.music.playback

import com.qinly.music.data.Track
import org.json.JSONObject

/** 公开版本占位目录适配器：不内置商业平台抓取或签名逻辑，仅保留通用解析工具函数。 */
internal object NativeCatalogs {
    private val htmlTag = Regex("<[^>]+>")

    suspend fun searchQQ(query: String, page: Int, downloadable: Boolean): MusicSearchPage? = null
    suspend fun qqCharts(): List<MusicCollection>? = null
    suspend fun qqChartTracks(topId: String, downloadable: Boolean): MusicSearchPage? = null
    suspend fun qqPlaylistGroups(): List<CollectionGroup>? = null
    suspend fun qqPlaylists(tagId: String?): List<MusicCollection>? = null
    suspend fun qqPlaylistTracks(dissId: String, downloadable: Boolean): MusicSearchPage? = null

    suspend fun searchKugou(
        query: String,
        page: Int,
        downloadable: Boolean = true,
        prioritizeFree: Boolean = true,
    ): MusicSearchPage? = null
    suspend fun kugouFreePlayUrl(hash: String): String? = null
    suspend fun findKugouFreeAlternativeUrl(track: Track, excludeHash: String): String? = null
    suspend fun kugouCharts(): List<MusicCollection>? = null
    suspend fun kugouChartTracks(rankId: String, page: Int, downloadable: Boolean = true): MusicSearchPage? = null
    suspend fun kugouPlaylistGroups(): List<CollectionGroup>? = null
    suspend fun kugouPlaylists(tagId: String?): List<MusicCollection>? = null
    suspend fun kugouPlaylistTracks(specialId: String, page: Int, downloadable: Boolean = true): MusicSearchPage? = null

    suspend fun searchMigu(query: String, page: Int, downloadable: Boolean): MusicSearchPage? = null
    suspend fun searchFiveSing(query: String, page: Int): MusicSearchPage? = null
    suspend fun fiveSingAudioUrl(remoteId: String, quality: Quality): String? = null

    internal fun cleanHtml(raw: String): String =
        KuwoSource.decode(raw.replace(htmlTag, "")).trim()

    /** 兼容秒数、毫秒数与 mm:ss / hh:mm:ss 字符串格式的时长解析。 */
    internal fun parseDurationSeconds(raw: Any?): Long? {
        if (raw == null || raw == JSONObject.NULL) return null
        if (raw is Number) {
            val v = raw.toLong()
            return when {
                v <= 0L -> null
                v > 86_400L -> (v / 1000L).coerceIn(1L, 86_400L)
                else -> v
            }
        }
        val text = raw.toString().trim()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { num ->
            return when {
                num <= 0L -> null
                num > 86_400L -> (num / 1000L).coerceIn(1L, 86_400L)
                else -> num
            }
        }
        val parts = text.split(':').mapNotNull { it.trim().toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]).takeIf { it in 1L..86_400L }
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]).takeIf { it in 1L..86_400L }
            else -> null
        }
    }
}
