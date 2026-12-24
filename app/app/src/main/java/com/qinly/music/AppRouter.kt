package com.qinly.music

import com.qinly.music.data.Track
import com.qinly.music.ui.components.Tab

/** 这次切页是怎么发生的：决定转场方向，避免前进和后退看起来一样。 */
enum class NavMotion { Tab, Push, Pop }

/** 页面路由。保持轻量状态机，零 Navigation-Compose 体积开销。 */
sealed interface Route {
    data class Playlist(val id: String) : Route
    data object Player : Route
    data object Search : Route
    data object Library : Route
    data object Settings : Route
    data object MusicSources : Route
    data object Downloads : Route
    data object Backup : Route
    data object ListeningReview : Route
    data object Local : Route
    data object Recent : Route
    data object Added : Route
    data object Favorites : Route
}

/** 只保存路由和歌单 ID，队列、搜索结果和曲库由原来的持有者负责。 */
internal val routeStackSaver = androidx.compose.runtime.saveable.listSaver<
    androidx.compose.runtime.snapshots.SnapshotStateList<Route>, String
>(
    save = { stack ->
        stack.map { route ->
            when (route) {
                Route.Local -> "local"
                Route.Library -> "library"
                Route.Search -> "search"
                Route.Player -> "player"
                Route.Favorites -> "favorites"
                Route.Added -> "added"
                Route.Recent -> "recent"
                Route.Settings -> "settings"
                Route.MusicSources -> "sources"
                Route.Downloads -> "downloads"
                Route.Backup -> "backup"
                Route.ListeningReview -> "listening_review"
                is Route.Playlist -> "playlist/" + route.id
            }
        }
    },
    restore = { names ->
        androidx.compose.runtime.mutableStateListOf<Route>().apply {
            for (name in names) {
                val route = when (name) {
                    "local" -> Route.Local
                    "library" -> Route.Library
                    "search" -> Route.Search
                    "player" -> Route.Player
                    "favorites" -> Route.Favorites
                    "added" -> Route.Added
                    "recent" -> Route.Recent
                    "settings" -> Route.Settings
                    "sources" -> Route.MusicSources
                    "downloads" -> Route.Downloads
                    "backup" -> Route.Backup
                    "listening_review" -> Route.ListeningReview
                    else -> if (name.startsWith("playlist/")) Route.Playlist(name.substringAfter('/')) else break
                }
                add(route)
            }
            if (isEmpty()) add(Route.Local)
        }
    },
)

internal val Route.tab: Tab
    get() = when (this) {
        Route.Search -> Tab.Search
        Route.Library,
        Route.Recent,
        Route.Added,
        is Route.Playlist,
        Route.Favorites,
        Route.Settings,
        Route.MusicSources,
        Route.Downloads,
        Route.Backup,
        Route.ListeningReview,
        -> Tab.Profile
        else -> Tab.Local
    }

/** 同一页面快速连点只启动一次播放，换模式或更换筛选结果可以立即执行。 */
internal class QueueStartGate {
    private var previous: List<Track>? = null
    private var shuffled = false
    private var lastTap = 0L

    fun allow(tracks: List<Track>, shuffle: Boolean, nowMs: Long = android.os.SystemClock.elapsedRealtime()): Boolean {
        if (tracks.isEmpty()) return false
        val repeated = nowMs - lastTap < 350L && shuffled == shuffle && previous == tracks
        previous = tracks
        shuffled = shuffle
        lastTap = nowMs
        return !repeated
    }
}
