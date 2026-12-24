package com.qinly.music.playback

internal data class MusicCollection(
    val id: String,
    val title: String,
    val cover: String?,
    val chart: Boolean,
    val date: String = "",
    val platform: String = "kw",
)

internal data class CollectionTag(val id: String, val name: String)
internal data class CollectionGroup(val name: String, val tags: List<CollectionTag>)

/** 公开版本占位目录适配器：不内置任何商业平台榜单与歌单抓取接口。 */
internal object KuwoCollections {
    suspend fun charts(): List<MusicCollection>? = null
    suspend fun groups(): List<CollectionGroup>? = null
    suspend fun playlists(tag: String?): List<MusicCollection>? = null
    suspend fun tracks(item: MusicCollection, page: Int): MusicSearchPage? = null
}
