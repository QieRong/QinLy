package com.qinly.music.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.qinly.music.playback.CollectionGroup
import com.qinly.music.playback.CollectionTag
import com.qinly.music.playback.MusicCollection

/**
 * 发现页会话状态（托管于 SearchSession ViewModel）：
 * 按 platform 隔离榜单、分类、歌单、列表滚动位置、榜单展开态与分类条横向滚动位置，
 * 确保进出推荐歌单详情、切分类与切换音源均不跳回顶部、不丢展开态。
 */
internal class DiscoverSession {
    val chartsByPlatform = mutableStateMapOf<String, List<MusicCollection>>()
    val groupsByPlatform = mutableStateMapOf<String, List<CollectionGroup>>()
    val selectedGroupByPlatform = mutableStateMapOf<String, CollectionGroup?>()
    val selectedTagByPlatform = mutableStateMapOf<String, CollectionTag?>()
    val playlistsByPlatformTag = mutableStateMapOf<String, List<MusicCollection>>()
    val chartsExpandedByPlatform = mutableStateMapOf<String, Boolean>()
    val browseScrollByPlatform = mutableMapOf<String, Pair<Int, Int>>()
    val categoryScrollByPlatform = mutableMapOf<String, Pair<Int, Int>>()
    var opened by mutableStateOf<MusicCollection?>(null)

    fun playlistKey(platform: String, tag: CollectionTag?): String = "$platform:${tag?.id ?: "__hot__"}"

    fun select(platform: String, next: CollectionGroup?, selected: CollectionTag?) {
        if (selectedGroupByPlatform[platform] == next && selectedTagByPlatform[platform] == selected) return
        selectedGroupByPlatform[platform] = next
        selectedTagByPlatform[platform] = selected
    }

    fun isChartsExpanded(platform: String?): Boolean =
        platform != null && chartsExpandedByPlatform[platform] == true

    fun setChartsExpanded(platform: String, expanded: Boolean) {
        chartsExpandedByPlatform[platform] = expanded
    }

    fun saveBrowseScroll(platform: String?, index: Int, offset: Int) {
        val key = platform ?: return
        browseScrollByPlatform[key] = index.coerceAtLeast(0) to offset.coerceAtLeast(0)
    }

    fun browseScroll(platform: String?): Pair<Int, Int> =
        platform?.let { browseScrollByPlatform[it] } ?: (0 to 0)

    fun saveCategoryScroll(scrollKey: String, index: Int, offset: Int) {
        if (scrollKey.isBlank()) return
        categoryScrollByPlatform[scrollKey] = index.coerceAtLeast(0) to offset.coerceAtLeast(0)
    }

    fun categoryScroll(scrollKey: String): Pair<Int, Int> =
        categoryScrollByPlatform[scrollKey] ?: (0 to 0)
}
