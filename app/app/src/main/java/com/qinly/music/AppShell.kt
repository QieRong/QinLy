package com.qinly.music

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.MusicSourcePrefs
import com.qinly.music.data.PlaylistResult
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.data.UserPlaylists
import com.qinly.music.i18n.ActionText
import com.qinly.music.i18n.ExtraStrings
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.components.DownloadQualityDialog
import com.qinly.music.ui.components.displayQueue
import com.qinly.music.ui.components.displayIndex
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.PlaybackState
import com.qinly.music.playback.PlaybackController
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.components.BottomBar
import com.qinly.music.ui.components.HintHost
import com.qinly.music.ui.components.MiniPlayer
import com.qinly.music.ui.components.Tab
import com.qinly.music.ui.components.TabletNavigation
import com.qinly.music.ui.components.TabletNowPlaying
import com.qinly.music.ui.screens.BackupRestoreScreen
import com.qinly.music.ui.screens.DownloadsScreen
import com.qinly.music.ui.screens.FavoritesScreen
import com.qinly.music.ui.screens.LibraryScreen
import com.qinly.music.ui.screens.LocalScreen
import com.qinly.music.ui.screens.MusicSourcesScreen
import com.qinly.music.ui.screens.PlayerScreen
import com.qinly.music.ui.screens.PlaylistScreen
import com.qinly.music.ui.screens.SearchScreen
import com.qinly.music.ui.screens.SearchSession
import com.qinly.music.ui.screens.SettingsScreen
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.ThemeMode
import kotlinx.coroutines.launch

/** 这次切页是怎么发生的：决定转场方向，避免前进和后退看起来一样。 */
enum class NavMotion { Tab, Push, Pop }

/** 页面路由。真实项目换成 Navigation-Compose，这里为了少依赖用状态机。 */
sealed interface Route {
    data class Playlist(val id: String) : Route
    data object Player : Route
    data object Search : Route
    data object Library : Route
    data object Settings : Route
    data object MusicSources : Route
    data object Downloads : Route
    data object Backup : Route
    data object Local : Route
    data object Recent : Route
    data object Added : Route
    data object Favorites : Route
}

/** 只保存路由和歌单 ID，队列、搜索结果和曲库由原来的持有者负责。 */
internal val routeStackSaver = androidx.compose.runtime.saveable.listSaver<
    androidx.compose.runtime.snapshots.SnapshotStateList<Route>, String
>(
    save = { stack -> stack.map { route ->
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
            is Route.Playlist -> "playlist/" + route.id
        }
    } },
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
                    else -> if (name.startsWith("playlist/")) Route.Playlist(name.substringAfter('/')) else break
                }
                add(route)
            }
            if (isEmpty()) add(Route.Local)
        }
    },
)

private val Route.tab: Tab
    get() = when (this) {
        Route.Search -> Tab.Search
        Route.Library, Route.Recent, Route.Added, is Route.Playlist, Route.Favorites, Route.Settings, Route.MusicSources, Route.Downloads, Route.Backup -> Tab.Profile
        else -> Tab.Local
    }

@Composable
internal fun AppShell(
    underPlayer: Route,
    palette: Palette,
    route: Route,
    rootRoute: Route,
    lang: String,
    onNavigate: (Route) -> Unit,
    onBack: () -> Unit,
    navMotion: NavMotion,
    onSelectLang: (String) -> Unit,
    themeMode: ThemeMode,
    onSelectTheme: (ThemeMode) -> Unit,
    settingsScroll: ScrollState,
    playback: PlaybackState,
    favorites: Set<String>,
    onToggleFavorite: (Track) -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onShuffle: (List<Track>) -> Unit,
    onTogglePlay: () -> Unit,
    onCycleMode: () -> Unit,
    onPlayLyric: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onSelectTrack: (String) -> Unit,
    onSetSpeed: (Float) -> Unit,
    onMoveInQueue: (String, Int) -> Boolean,
    onRemoveFromQueue: (String) -> Unit,
    showPlayer: Boolean = true,
) {
    // 播放在这里被记住：进播放页时底下的页面保持原样，不参与任何转场
    val pageState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val lastPage = if (route == Route.Player) underPlayer else route
    val hostContext = LocalContext.current
    val hostStrings = LocalStrings.current
    val hostExtra = ExtraStrings.current
    val hostActions = ActionText.current
    val sources by remember(hostContext) { MusicSourcePrefs.observe(hostContext) }.collectAsState()
    var pendingDownloadDialog by remember { mutableStateOf<GlobalDownloadSheet?>(null) }
    var awaitingWriteRequest by remember { mutableStateOf<SearchSession.DownloadRequest?>(null) }
    val requestDownloadNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val requestWritePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val req = awaitingWriteRequest
        awaitingWriteRequest = null
        if (granted && Downloader.canWriteDownloads(hostContext)) {
            req?.enqueue(hostContext) { onNavigate(Route.Downloads) }
        } else {
            Hints.show(hostExtra.writePermission, tone = HintTone.Error)
        }
    }
    fun enqueueDownload(request: SearchSession.DownloadRequest) {
        if (awaitingWriteRequest != null) return
        if (request.tracks.isEmpty()) {
            Hints.show(hostActions.downloadNotQueued, tone = HintTone.Error)
            return
        }
        if (!Downloader.canWriteDownloads(hostContext)) {
            awaitingWriteRequest = request
            requestWritePerm.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        val prefs = AppPrefs.prefs(hostContext)
        if (Build.VERSION.SDK_INT >= 33 &&
            hostContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("asked_download_notifications", false)
        ) {
            prefs.edit().putBoolean("asked_download_notifications", true).apply()
            requestDownloadNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        request.enqueue(hostContext) { onNavigate(Route.Downloads) }
    }
    val openDownloadDialog: (List<Track>, Boolean, () -> Unit) -> Unit = { tracks, batch, onCommitted ->
        val online = tracks.filter { it.source != TrackSource.Local }.distinctBy(Track::id)
        if (online.isNotEmpty() && pendingDownloadDialog == null) {
            pendingDownloadDialog = GlobalDownloadSheet(online, batch, onCommitted)
        }
    }
    val cancelDownload: (Track) -> Unit = { track ->
        if (Downloader.cancel(track.id)) {
            Hints.show("${hostActions.downloadCancelled} · ${track.title}")
        } else {
            when (Downloader.stateOf(track.id)?.phase) {
                Downloader.Phase.Tagging, Downloader.Phase.Importing -> Hints.show("${hostStrings.downloading} · ${track.title}")
                else -> Unit
            }
        }
    }
    val retryDownload: (Track) -> Unit = { track ->
        enqueueDownload(SearchSession.DownloadRequest(listOf(track), retry = true, allowCrossFallback = true))
    }

    val selectTab: (Tab) -> Unit = { tab ->
        onNavigate(when (tab) {
            Tab.Local -> Route.Local
            Tab.Search -> Route.Search
            Tab.Profile -> Route.Library
        })
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val metrics = rememberWindowMetrics(maxWidth, maxHeight)
    val chrome = lastPage != Route.Settings && lastPage != Route.MusicSources && lastPage != Route.Backup && showPlayer
    // 平板宽屏在设置与音源页同样保留左侧 NavigationRail（S5），保持空间连续性。
    val rail = showPlayer && metrics.showRail
    val sidePlayer = chrome && metrics.showSidePlayer
    val panelWidth = (maxWidth * 0.31f).coerceIn(296.dp, 376.dp)
    val contentInsets = when {
        rail && sidePlayer -> Modifier.statusBarsPadding()
        rail -> Modifier.statusBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
        else -> Modifier.statusBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    }
    Row(Modifier.fillMaxSize().then(if (route == Route.Player) Modifier.clearAndSetSemantics { } else Modifier)) {
        if (rail) {
            TabletNavigation(rootRoute.tab, palette, selectTab, railWidth = metrics.railWidth)
        }
        Column(Modifier.weight(1f).fillMaxHeight().then(contentInsets)) {
        Box(
            Modifier
                .weight(1f)
                .clipToBounds()
                .then(if (!chrome || (rail && !playback.hasQueue)) Modifier.navigationBarsPadding() else Modifier),
        ) {
            // 动画中每页都有自己的实色底，从边缘露出相邻页面。
            AnimatedContent(
                targetState = lastPage,
                transitionSpec = {
                    when (navMotion) {
                        NavMotion.Tab -> {
                            val direction = targetState.tab.ordinal.compareTo(initialState.tab.ordinal)
                            (slideInHorizontally(tween(200)) { direction * it / 28 } togetherWith ExitTransition.None)
                                .apply { targetContentZIndex = 1f }
                        }
                        NavMotion.Push ->
                            (slideInHorizontally(tween(260)) { it } togetherWith
                                slideOutHorizontally(tween(260)) { -it / 4 })
                                .apply { targetContentZIndex = 1f }
                        NavMotion.Pop ->
                            (slideInHorizontally(tween(240)) { -it * 15 / 100 } togetherWith
                                slideOutHorizontally(tween(240)) { it })
                                .apply { targetContentZIndex = -1f }
                    }
                },
                label = "route",
            ) { current ->
                Box(Modifier.fillMaxSize().background(palette.background), contentAlignment = Alignment.Center) {
                    val body: @Composable () -> Unit = {
                        PageContent(
                            pageActive = current == route,
                            route = current, palette = palette, lang = lang, onNavigate = onNavigate,
                            onBack = onBack, onSelectLang = onSelectLang, themeMode = themeMode,
                            onSelectTheme = onSelectTheme, settingsScroll = settingsScroll,
                            playback = playback, favorites = favorites, onToggleFavorite = onToggleFavorite,
                            onPlay = onPlay, onShuffle = onShuffle, onTogglePlay = onTogglePlay,
                            onNext = onNext, onPrevious = onPrevious, onSeek = onSeek,
                            onSelectTrack = onSelectTrack, onSetSpeed = onSetSpeed,
                            onMoveInQueue = onMoveInQueue, onRemoveFromQueue = onRemoveFromQueue,
                            onCycleMode = onCycleMode, onPlayLyric = onPlayLyric,
                            onRequestDownload = openDownloadDialog,
                            onCancelDownload = cancelDownload,
                            onRetryDownload = retryDownload,
                        )
                    }
                    // 只保存三个主标签的轻量输入和列表位置，详情页不积累历史弹窗。
                    when (current) {
                        Route.Local, Route.Search, Route.Library -> pageState.SaveableStateProvider(current.toString(), body)
                        else -> body()
                    }
                }
            }
        }

        // 常驻层：迷你条与底栏在任何转场之外，全程不动。
        // 播放页时不再移除它们（移除会让页面区突然变高，闪出一帧首页），
        // 而是让它被上面的播放层盖住。
        if (chrome && !sidePlayer && playback.hasQueue) {
            MiniPlayer(
                track = playback.current!!,
                palette = palette,
                fallbackDurationMs = playback.durationMs,
                isPlaying = playback.isPlaying,
                compact = metrics.isPhoneLandscape,
                canSkip = playback.queue.size > 1,
                modifier = if (rail) Modifier.navigationBarsPadding() else Modifier,
                onClick = { onNavigate(Route.Player) },
                onTogglePlay = onTogglePlay, onNext = onNext, onPrevious = onPrevious,
            )
        }
        if (chrome && !rail) BottomBar(rootRoute.tab, palette, selectTab)
        }
        if (sidePlayer) {
            TabletNowPlaying(
                palette, playback,
                Modifier
                    .width(panelWidth)
                    .fillMaxHeight()
                    .background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End)),
                onExpand = { onNavigate(Route.Player) },
                onBrowse = { onNavigate(if (rootRoute == Route.Local) Route.Search else Route.Local) },
                browseLocal = rootRoute != Route.Local,
                onSeek = onSeek, onTogglePlay = onTogglePlay, onNext = onNext, onPrevious = onPrevious,
                onCycleMode = onCycleMode, onSelect = onSelectTrack, onMove = onMoveInQueue, onRemove = onRemoveFromQueue,
            )
        }
    }

    // 播放页：从下往上盖住整屏，底下的页面与播放条原地不动
    AnimatedVisibility(
        visible = route is Route.Player,
        // 只滑动、不淡入：淡入会让底页透出来（封面和首页文字叠在一起）
        enter = slideInVertically(tween(280)) { it },
        exit = slideOutVertically(tween(240)) { it },
    ) {
        Box(Modifier.fillMaxSize().background(palette.background)) {
            PageContent(
                route = Route.Player, palette = palette, lang = lang, onNavigate = onNavigate,
                onBack = onBack, onSelectLang = onSelectLang, themeMode = themeMode,
                onSelectTheme = onSelectTheme, settingsScroll = settingsScroll,
                playback = playback, favorites = favorites, onToggleFavorite = onToggleFavorite,
                onPlay = onPlay, onShuffle = onShuffle, onTogglePlay = onTogglePlay,
                onNext = onNext, onPrevious = onPrevious, onSeek = onSeek,
                onSelectTrack = onSelectTrack, onSetSpeed = onSetSpeed,
                onMoveInQueue = onMoveInQueue, onRemoveFromQueue = onRemoveFromQueue,
                onCycleMode = onCycleMode, onPlayLyric = onPlayLyric,
                onRequestDownload = openDownloadDialog,
                onCancelDownload = cancelDownload,
                onRetryDownload = retryDownload,
            )
        }
    }

    // 轻提示压在最上层：收藏后的胶囊不能被播放页或底栏盖住
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val imeVisible by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    val hintGap = when {
        imeVisible -> 8.dp
        route == Route.Player -> if (metrics.isPhoneLandscape) 72.dp else 148.dp
        sidePlayer || !chrome -> 16.dp
        rail -> 72.dp
        else -> 148.dp
    }
    HintHost(
        palette = palette,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            // 键盘已盖住底栏时只避开键盘，横屏不再额外扣掉竖屏底栏高度。
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(start = 12.dp, end = 12.dp, bottom = hintGap),
    )
    pendingDownloadDialog?.let { sheet ->
        DownloadQualityDialog(
            tracks = sheet.tracks,
            batchMode = sheet.batchMode,
            sources = sources,
            palette = palette,
            onDismiss = { pendingDownloadDialog = null },
            onConfirm = { chosen, quality, targetSourceId ->
                pendingDownloadDialog = null
                sheet.onCommitted()
                val singleTrack = sheet.tracks.singleOrNull()
                // 单曲默认停在当前源（未手动指定其他渠道）或批量自动补源时，首下即允许同录音跨源补齐，与重试行为一致。
                val allowCross = if (sheet.batchMode) {
                    targetSourceId == null
                } else {
                    chosen == null || singleTrack == null || chosen.id == singleTrack.id
                }
                enqueueDownload(
                    SearchSession.DownloadRequest(
                        tracks = sheet.tracks,
                        chosen = chosen,
                        quality = quality,
                        requestedCount = sheet.tracks.size,
                        allowCrossFallback = allowCross,
                        targetSourceId = targetSourceId,
                    ),
                )
            },
        )
    }
    }
}

private data class GlobalDownloadSheet(
    val tracks: List<Track>,
    val batchMode: Boolean,
    val onCommitted: () -> Unit,
)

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

/** 一个 route 对应一个页面。抽出来是为了手势时能同时画两层。 */
@Composable
private fun PageContent(
    pageActive: Boolean = true,
    route: Route,
    palette: Palette,
    lang: String,
    onNavigate: (Route) -> Unit,
    onBack: () -> Unit,
    onSelectLang: (String) -> Unit,
    themeMode: ThemeMode,
    onSelectTheme: (ThemeMode) -> Unit,
    settingsScroll: ScrollState,
    playback: PlaybackState,
    favorites: Set<String>,
    onToggleFavorite: (Track) -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onShuffle: (List<Track>) -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onSelectTrack: (String) -> Unit,
    onSetSpeed: (Float) -> Unit,
    onMoveInQueue: (String, Int) -> Boolean,
    onRemoveFromQueue: (String) -> Unit,
    onCycleMode: () -> Unit,
    onPlayLyric: (Long) -> Unit,
    onRequestDownload: (List<Track>, Boolean, () -> Unit) -> Unit,
    onCancelDownload: (Track) -> Unit,
    onRetryDownload: (Track) -> Unit,
) {
    val s = LocalStrings.current
    val actions = ActionText.current
    val playlistContext = LocalContext.current.applicationContext
    val playlistStore = remember(playlistContext) { UserPlaylists.observe(playlistContext) }
    val playlists by playlistStore.collectAsState()
    val scope = rememberCoroutineScope()
    val pending = remember(route) { mutableSetOf<Pair<String, String?>>() }
    fun trackTitle(track: Track) = SongEdits.get(playlistContext, track)?.title ?: track.title
    fun updatePlaylist(
        key: String,
        title: String,
        success: String,
        track: Track? = null,
        update: suspend () -> PlaylistResult,
    ) {
        // 快速连点只接收一次同歌单同曲目操作，其他曲目可以独立提交。
        val target = key to track?.id
        if (!pageActive || !pending.add(target)) return
        val detail = listOfNotNull(title.trim(), track?.let(::trackTitle)).filter(String::isNotBlank).joinToString(" · ")
        scope.launch {
            try {
                val result = update()
                val label = when (result) {
                    PlaylistResult.Saved -> success
                    PlaylistResult.AlreadyAdded -> actions.alreadyAdded
                    PlaylistResult.Failed -> actions.playlistFailed
                }
                Hints.show(
                    listOf(label, detail).filter(String::isNotBlank).joinToString(" · "),
                    tone = if (result == PlaylistResult.Failed) HintTone.Error else HintTone.Info,
                )
            } finally {
                pending.remove(target)
            }
        }
    }
    var addTrack by remember(route) { mutableStateOf<Track?>(null) }
    val addToPlaylist: (Track) -> Unit = { addTrack = it }
    val playNext: (Track) -> Unit = { track ->
        val hasQueue = PlaybackController.state.value.hasQueue
        val title = trackTitle(track)
        if (PlaybackController.playNext(track)) {
            val message = if (hasQueue) s.playNextSet else actions.addedQueue
            Hints.show("$message · $title")
        } else Hints.show("${s.playNextFailed} · $title", tone = HintTone.Error)
    }
    val starts = remember(route) { QueueStartGate() }
    val shuffle: (List<Track>) -> Unit = { tracks ->
        if (pageActive && starts.allow(tracks, shuffle = true)) onShuffle(tracks)
    }
    val playAll: (List<Track>) -> Unit = { tracks ->
        if (pageActive && starts.allow(tracks, shuffle = false)) {
            PlaybackController.playSequential(tracks)
            Hints.show("${s.playAll} · ${s.songCount(tracks.size)}")
        }
    }
    when (route) {
        Route.Recent, Route.Added -> {
            val extra = com.qinly.music.i18n.ExtraStrings.current
            val library = com.qinly.music.ui.LocalAudioCatalog.current
            val recent = route == Route.Recent
            // 浏览期间保留进入时的顺序，点歌不会把正在看的行挪走。
            val source = if (recent) null else library.tracks
            val items by androidx.compose.runtime.produceState<List<Track>?>(null, route, source) {
                value = if (recent) com.qinly.music.data.RecentTracks.snapshot(playlistContext)
                else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    source.orEmpty().sortedByDescending(Track::dateAdded).take(50)
                }
            }
            PlaylistScreen(
                palette, com.qinly.music.data.UserPlaylist(
                    route.toString(), if (recent) extra.recentPlays else extra.recentAdded, items.orEmpty(),
                ),
                playback.current?.id, onBack, { onNavigate(Route.Local) }, onPlay,
                playAll, shuffle, onRemove = {}, onDelete = {},
                isPlaying = playback.isPlaying, readOnly = true,
                emptyMessage = when {
                    items == null -> extra.loading
                    recent -> extra.emptyHistory
                    !library.canRead -> extra.accessMissing
                    library.tracks == null -> extra.loading
                    else -> s.noAudio
                },
                onRequestDownload = onRequestDownload,
                onCancelDownload = onCancelDownload,
                onRetryDownload = onRetryDownload,
            )
        }
        is Route.Playlist -> playlists.firstOrNull { it.id == route.id }?.let { playlist ->
            PlaylistScreen(
                palette = palette,
                playlist = playlist,
                isPlaying = playback.isPlaying,
                currentId = playback.current?.id,
                onBack = onBack,
                onOpenLocal = { onNavigate(Route.Local) },
                onPlay = onPlay,
                onPlayAll = playAll,
                onShuffle = shuffle,
                onRemove = { id ->
                    val track = playlist.tracks.firstOrNull { it.id == id }
                    updatePlaylist(playlist.id, playlist.title, actions.playlistRemoved, track) {
                        UserPlaylists.remove(playlistContext, playlist.id, id)
                    }
                },
                onDelete = {
                    updatePlaylist(playlist.id, playlist.title, actions.playlistDeleted) {
                        UserPlaylists.delete(playlistContext, playlist.id)
                    }
                },
                onRequestDownload = onRequestDownload,
                onCancelDownload = onCancelDownload,
                onRetryDownload = onRetryDownload,
            )
        } ?: LaunchedEffect(route, pageActive) {
            // 只在成功从数据源移除后退出，旋转或已切页时不再多退一层。
            if (pageActive) onBack()
        }
        is Route.Search -> SearchScreen(
            isPlaying = playback.isPlaying, pageActive = pageActive,
            onPlayAll = playAll, onShuffle = shuffle,
            onOpenSources = { onNavigate(Route.MusicSources) },
            palette = palette,
            currentId = playback.current?.id,
            favorites = favorites,
            onPlay = onPlay,
            onPlayNext = playNext,
            onToggleFavorite = onToggleFavorite,
            onAddToPlaylist = addToPlaylist,
            onRequestDownload = onRequestDownload,
            onCancelDownload = onCancelDownload,
            onRetryDownload = onRetryDownload,
        )
        is Route.Library -> LibraryScreen(
            palette = palette,
            playlists = playlists,
            onOpenPlaylist = { onNavigate(Route.Playlist(it)) },
            onOpenFavorites = { onNavigate(Route.Favorites) },
            onRecent = { onNavigate(Route.Recent) }, onAdded = { onNavigate(Route.Added) },
            onOpenDownloads = { onNavigate(Route.Downloads) },
            onOpenSettings = { onNavigate(Route.Settings) },
            onCreate = { name ->
                updatePlaylist(name.trim(), name, actions.playlistCreated) {
                    UserPlaylists.create(playlistContext, name)
                }
            },
        )
        is Route.Favorites -> FavoritesScreen(
            isPlaying = playback.isPlaying,
            palette = palette,
            favorites = favorites,
            recentQueue = playback.queue,
            currentId = playback.current?.id,
            onBack = onBack,
            onOpenLocal = { onNavigate(Route.Local) },
            onPlay = onPlay,
            onPlayAll = playAll,
            onShuffle = shuffle,
            onToggleFavorite = onToggleFavorite,
            onRequestDownload = onRequestDownload,
            onCancelDownload = onCancelDownload,
            onRetryDownload = onRetryDownload,
        )
        is Route.Local -> LocalScreen(
            isPlaying = playback.isPlaying, pageActive = pageActive,
            onOpenSearch = { onNavigate(Route.Search) },
            palette = palette,
            currentId = playback.current?.id,
            favorites = favorites,
            onPlay = onPlay,
            onPlayNext = playNext,
            onToggleFavorite = onToggleFavorite,
            onAddToPlaylist = addToPlaylist,
            onShuffle = shuffle,
            onFilesDeleted = PlaybackController::removeFiles,
        )
        is Route.Settings -> SettingsScreen(
            palette = palette,
            lang = lang,
            themeMode = themeMode,
            scroll = settingsScroll,
            onBack = onBack,
            onSelectLang = onSelectLang,
            onSelectTheme = onSelectTheme,
            onOpenSources = { onNavigate(Route.MusicSources) },
            onOpenDownloads = { onNavigate(Route.Downloads) },
            onOpenBackup = { onNavigate(Route.Backup) },
        )
        Route.MusicSources -> MusicSourcesScreen(palette, onBack)
        Route.Downloads -> DownloadsScreen(
            palette = palette,
            onBack = onBack,
            onPlayTrack = onPlay,
        )
        Route.Backup -> BackupRestoreScreen(
            palette = palette,
            onBack = onBack,
            onApplyTheme = onSelectTheme,
            onApplyLang = onSelectLang,
        )
        is Route.Player -> {
            val queue = playback.displayQueue()
            val currentIndex = playback.displayIndex(queue)
            PlayerScreen(
                palette = palette,
                track = playback.current,
                queue = queue,
                currentIndex = currentIndex,
                nextShuffleTitle = if (currentIndex == queue.lastIndex) {
                    queue.firstOrNull { it.id == playback.nextShuffleId }?.title
                } else null,
                isPlaying = playback.isPlaying,
                durationMs = playback.durationMs,
                canSeek = playback.canSeek,
                playbackFailed = playback.error != null,
                speed = playback.speed,
                mode = playback.mode,
                embeddedLyrics = playback.embeddedLyrics,
                lyricsMetadataReady = playback.lyricsMetadataReady,
                audioSpec = playback.audioSpec,
                replayGain = playback.replayGain,
                isFavorite = playback.current?.let { it.id in favorites } == true,
                onBack = onBack,
                onTogglePlay = onTogglePlay,
                onNext = onNext,
                onPrevious = onPrevious,
                onSeek = onSeek,
                onCycleMode = onCycleMode,
                onPlayLyric = onPlayLyric,
                onSelectTrack = onSelectTrack,
                onToggleFavorite = { playback.current?.let(onToggleFavorite) },
                onSetSpeed = onSetSpeed,
                onMoveInQueue = onMoveInQueue,
                onRemoveFromQueue = onRemoveFromQueue,
                onRequestDownload = { t -> onRequestDownload(listOf(t), false) {} },
                onCancelDownload = onCancelDownload,
                onRetryDownload = onRetryDownload,
            )
        }
    }
    addTrack?.let { track ->
        com.qinly.music.ui.screens.AddToPlaylistDialog(
            track = track,
            playlists = playlists,
            onDismiss = { addTrack = null },
            onChoose = { id ->
                addTrack = null
                val title = playlists.firstOrNull { it.id == id }?.title.orEmpty()
                updatePlaylist(id, title, s.addedToPlaylist, track) {
                    UserPlaylists.add(playlistContext, id, track)
                }
            },
            onCreate = { name ->
                addTrack = null
                updatePlaylist(name.trim(), name, s.addedToPlaylist, track) {
                    UserPlaylists.create(playlistContext, name, track)
                }
            },
        )
    }
}
