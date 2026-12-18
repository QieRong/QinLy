package com.qinly.music.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.qinly.music.playback.CollectionGroup
import com.qinly.music.playback.CollectionTag
import com.qinly.music.playback.MusicCollection

/** 页面缓存按平台隔离榜单、分类与歌单，切源不串数据、打开播放器不重刷。 */
internal class DiscoverSession {
    val chartsByPlatform = mutableStateMapOf<String, List<MusicCollection>>()
    val groupsByPlatform = mutableStateMapOf<String, List<CollectionGroup>>()
    val selectedGroupByPlatform = mutableStateMapOf<String, CollectionGroup?>()
    val selectedTagByPlatform = mutableStateMapOf<String, CollectionTag?>()
    val playlistsByPlatformTag = mutableStateMapOf<String, List<MusicCollection>>()
    var opened by mutableStateOf<MusicCollection?>(null)

    fun playlistKey(platform: String, tag: CollectionTag?): String = "$platform:${tag?.id ?: "__hot__"}"

    fun select(platform: String, next: CollectionGroup?, selected: CollectionTag?) {
        if (selectedGroupByPlatform[platform] == next && selectedTagByPlatform[platform] == selected) return
        selectedGroupByPlatform[platform] = next
        selectedTagByPlatform[platform] = selected
    }
}
