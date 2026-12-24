package com.qinly.music.playback

import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.Track

/** 公开版本占位目录适配器：不内置商业平台目录或直链接口，仅保留纯工具方法。 */
internal object NetEaseCatalog {
    val source = MusicSourceSelection.NET_EASE

    suspend fun search(query: String, page: Int, unlockedByLx: Boolean = false): MusicSearchPage? = null
    suspend fun charts(): List<MusicCollection>? = null
    suspend fun playlistGroups(): List<CollectionGroup>? = null
    suspend fun playlists(tag: String?): List<MusicCollection>? = null
    suspend fun chartTracks(playlistId: String): MusicSearchPage? = null
    suspend fun playUrl(id: String, quality: Quality = Quality.HIGH): String? = null
    suspend fun findFreeAlternativeUrl(
        track: Track,
        excludeId: String,
        quality: Quality = Quality.HIGH,
    ): String? = null

    internal fun isFullAudio(status: Int, hasTrial: Boolean): Boolean = status == 200 && !hasTrial
}
