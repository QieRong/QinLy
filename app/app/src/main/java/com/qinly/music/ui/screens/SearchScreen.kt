package com.qinly.music.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.MusicSourcePrefs
import com.qinly.music.data.Track
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.catalogSourceLabel
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.i18n.sourceManage
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.LocalTrackMatcher
import com.qinly.music.playback.MusicSearchPage
import com.qinly.music.playback.OnlineMusicSources
import com.qinly.music.playback.SearchRanking
import com.qinly.music.ui.LocalAudioCatalog
import com.qinly.music.ui.components.BatchDownloadBottomBar
import com.qinly.music.ui.components.BatchSelectionTopBar
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.ScrollableList
import com.qinly.music.ui.components.SearchSourceTabs
import com.qinly.music.ui.components.TrackRow
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 在线搜索。点歌直接把当前音源的结果列表作为播放队列；
 * 每行在线曲目行尾直达单曲下载，顶栏「批量下载」或长按曲目进入多选（支持一键全选/取消全选 + 拇指区底栏一键下载）。
 *
 * 输入停 400ms 才发请求：逐字输入只打最后一次接口；请求回来时若词已改就丢弃结果。
 */
@Composable
fun SearchScreen(
    palette: Palette,
    currentId: String?,
    favorites: Set<String>,
    onPlay: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onShuffle: (List<Track>) -> Unit,
    onOpenSources: () -> Unit = {},
    onRequestDownload: (List<Track>, Boolean, () -> Unit) -> Unit = { _, _, _ -> },
    onCancelDownload: (Track) -> Unit = {},
    onRetryDownload: (Track) -> Unit = {},
    pageActive: Boolean = true,
    isPlaying: Boolean = false,
) {
    val s = LocalStrings.current
    val sm = s.sourceManage
    val dc = s.downloadCenter
    val wb = s.wbUi
    val context = LocalContext.current
    val offlineOnly by remember(context) { AppPrefs.offlineOnlyFlow(context) }.collectAsState()
    val owner = LocalLifecycleOwner.current
    val lifecycleState by owner.lifecycle.currentStateFlow.collectAsState()
    val foreground = pageActive && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val session = remember(owner) {
        ViewModelProvider(owner as ViewModelStoreOwner)[SearchSession::class.java]
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val sources by remember(context) { MusicSourcePrefs.observe(context) }.collectAsState()
    val activeSource = sources.selected
    val discovery = session.discover
    val browsePosition = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    val resultQuery = query.trim()
    val response = session.results.page(activeSource, resultQuery)
    val results = response?.tracks.orEmpty()
    val resultsReady = response != null
    var failed by remember(activeSource, resultQuery) { mutableStateOf(false) }
    val resultListState = key(activeSource, resultQuery) {
        val position = session.results.position(activeSource, resultQuery)
        rememberLazyListState(position?.first ?: 0, position?.second ?: 0)
    }
    DisposableEffect(resultListState) {
        onDispose {
            session.results.savePosition(
                activeSource, resultQuery, resultListState.firstVisibleItemIndex, resultListState.firstVisibleItemScrollOffset,
            )
        }
    }
    var retry by remember { mutableIntStateOf(0) }
    val nextPage = response?.nextPage
    var appending by remember(resultQuery, activeSource, foreground) { mutableStateOf(false) }
    var appendFailed by remember(resultQuery, activeSource) { mutableStateOf(false) }
    var selecting by remember(query, activeSource) { mutableStateOf(false) }
    var selectedIds by remember(query, activeSource) { mutableStateOf(emptySet<String>()) }
    val downloads by Downloader.states.collectAsStateWithLifecycle()

    val catalog = LocalAudioCatalog.current
    val finishedIds = remember(downloads) { downloads.filterValues { it.phase == Downloader.Phase.Done }.keys }
    var index by remember(catalog.tracks) { mutableStateOf<LocalTrackMatcher.Index?>(null) }
    LaunchedEffect(catalog.tracks, foreground) {
        if (foreground && index == null) {
            index = withContext(Dispatchers.Default) { LocalTrackMatcher.Index(catalog.tracks.orEmpty()) }
        }
    }
    var availableDownloads by remember(activeSource, resultQuery, index) { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var localMatchedIds by remember(activeSource, resultQuery, index) { mutableStateOf(emptySet<String>()) }
    var checkedFinished by remember(activeSource, resultQuery, index) { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(context, foreground, results, index, finishedIds) {
        if (!foreground || results.isEmpty()) return@LaunchedEffect
        val currentIndex = index ?: return@LaunchedEffect
        // 翻页只验证新增行；刚结束的任务单独复核，不因进度更新反复扫描整库。
        val unchecked = results.filter { it.id !in availableDownloads || (it.id in finishedIds && it.id !in checkedFinished) }
        if (unchecked.isNotEmpty()) {
            val downloaded = Downloader.availableDownloads(context, unchecked)
            val localIds = withContext(Dispatchers.Default) { currentIndex.matchOnlineIds(unchecked) }
            localMatchedIds = localMatchedIds + localIds
            availableDownloads = availableDownloads + unchecked.associate { it.id to (it.id in downloaded) }
        }
        checkedFinished = finishedIds
    }
    val downloadCandidates = remember(resultsReady, results, downloads, availableDownloads, localMatchedIds, checkedFinished) {
        if (!resultsReady) emptyList() else results.filter { track ->
            availableDownloads[track.id] != true && track.id !in localMatchedIds && when (downloads[track.id]?.phase) {
                null, Downloader.Phase.Failed -> true
                Downloader.Phase.Done -> track.id in checkedFinished && availableDownloads[track.id] != true
                else -> false
            }
        }
    }
    val selectableIds = remember(downloadCandidates) { downloadCandidates.mapTo(mutableSetOf()) { it.id } }
    val selectedTracks = remember(downloadCandidates, selectedIds) { downloadCandidates.filter { it.id in selectedIds } }
    val allSelected = selectableIds.isNotEmpty() && selectedTracks.size == selectableIds.size
    val exitSelection = {
        selectedIds = emptySet()
        selecting = false
    }
    fun dismissSearchInput() {
        keyboard?.hide()
        focusManager.clearFocus()
    }
    fun startBatchSelect(initialTrack: Track? = null) {
        dismissSearchInput()
        if (selectableIds.isEmpty()) return
        selecting = true
        selectedIds = if (initialTrack != null && initialTrack.id in selectableIds) setOf(initialTrack.id) else emptySet()
    }
    BackHandler(enabled = pageActive && selecting, onBack = exitSelection)

    LaunchedEffect(foreground, resultListState) {
        if (foreground) snapshotFlow { resultListState.isScrollInProgress }.collect {
            if (it) dismissSearchInput()
        }
    }
    LaunchedEffect(resultQuery, retry, activeSource, sources.configs, sources.activeLxSourceId, foreground, offlineOnly) {
        if (!foreground) return@LaunchedEffect
        session.results.prepare(resultQuery, sources.activeSearchSources, sources.activeLxSourceId)
        if (offlineOnly) return@LaunchedEffect
        if (resultQuery.isEmpty() || activeSource == null) {
            session.loadHistory(context)
            return@LaunchedEffect
        }
        if (resultsReady) return@LaunchedEffect
        failed = false
        delay(400)
        val page = OnlineMusicSources.search(activeSource, resultQuery, activeLx = sources.activeLxSource)
        if (query.trim() != resultQuery || sources.selected != activeSource) return@LaunchedEffect
        failed = page == null
        if (page != null) {
            session.results.store(activeSource, resultQuery, page)
            if (page.tracks.isNotEmpty()) session.record(context, resultQuery)
        }
    }

    LaunchedEffect(foreground, resultQuery, nextPage, appendFailed, activeSource, sources.activeLxSourceId, offlineOnly) {
        val cursor = nextPage ?: return@LaunchedEffect
        if (!foreground || offlineOnly || appendFailed || results.isEmpty() || activeSource == null) return@LaunchedEffect
        val requestQuery = resultQuery
        snapshotFlow {
            (resultListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= (results.lastIndex - 4).coerceAtLeast(0)
        }.first { it }
        // 快速甩动只等一个在途页，换词会取消这一轮追加。
        appending = true
        val page = OnlineMusicSources.search(activeSource, requestQuery, cursor, activeLx = sources.activeLxSource)
        if (query.trim() != requestQuery || sources.selected != activeSource) return@LaunchedEffect
        appending = false
        if (page == null) {
            appendFailed = true
        } else {
            val merged = withContext(Dispatchers.Default) { SearchRanking.append(results, page.tracks) }
            val next = page.nextPage.takeIf { merged.size > results.size }
            session.results.store(activeSource, requestQuery, MusicSearchPage(merged, next))
        }
    }

    val discoverPlatform = activeSource?.platformCode
    val collection = discovery.opened
    val showingCollection = collection != null && discoverPlatform == collection.platform && resultQuery.isEmpty()
    if (showingCollection) {
        val lxUnlocked = sources.activeLxSource?.supportsPlatform(collection.platform) == true
        CollectionDetail(
            item = collection,
            palette = palette,
            currentId = currentId,
            isPlaying = isPlaying,
            favorites = favorites,
            downloads = downloads,
            pageActive = pageActive,
            foreground = foreground,
            unlockedByLx = lxUnlocked,
            onBack = { discovery.opened = null },
            onPlay = onPlay,
            onPlayNext = onPlayNext,
            onToggleFavorite = onToggleFavorite,
            onAddToPlaylist = onAddToPlaylist,
            onRequestDownload = onRequestDownload,
            onCancelDownload = onCancelDownload,
            onRetryDownload = onRetryDownload,
            onPlayAll = onPlayAll,
            onShuffle = onShuffle,
        )
    } else {
        Column(Modifier.fillMaxSize().imePadding()) {
            if (selecting) {
                BatchSelectionTopBar(
                    selectedCount = selectedTracks.size,
                    allSelected = allSelected,
                    hasSelectable = selectableIds.isNotEmpty(),
                    palette = palette,
                    onCancel = exitSelection,
                    onToggleSelectAll = {
                        selectedIds = if (allSelected) emptySet() else selectableIds.toSet()
                    },
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = s.tabSearch,
                        modifier = Modifier.weight(1f),
                        style = AppTypography.displayLarge,
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (resultsReady && results.isNotEmpty()) {
                        val canBatch = selectableIds.isNotEmpty()
                        TextButton(
                            onClick = { startBatchSelect() },
                            enabled = canBatch,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(
                                imageVector = Lucide.ListTodo,
                                contentDescription = null,
                                tint = if (canBatch) palette.accent else palette.onBackgroundMuted,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = dc.batchDownload,
                                color = if (canBatch) palette.accent else palette.onBackgroundMuted,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            if (!selecting) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    placeholder = { Text(s.searchHint, color = palette.onBackgroundMuted) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge,
                    leadingIcon = {
                        Icon(Lucide.Search, contentDescription = null, tint = palette.onBackgroundMuted, modifier = Modifier.size(24.dp))
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconAction(Lucide.X, palette, s.clearSearch, onClick = { query = "" })
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { dismissSearchInput() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.onBackground, unfocusedTextColor = palette.onBackground,
                        focusedBorderColor = palette.accent, unfocusedBorderColor = palette.divider,
                        cursorColor = palette.accent,
                    ),
                )

                SearchSourceTabs(sources, palette, enabled = pageActive) { id ->
                    dismissSearchInput()
                    MusicSourcePrefs.select(context, id)
                }
            }

            when {
                offlineOnly -> CenteredAction(
                    message = wb.offlineModeBanner,
                    action = wb.offlineModeTurnOff,
                    palette = palette,
                    modifier = Modifier.weight(1f),
                    onClick = { AppPrefs.setOfflineOnly(context, false) },
                )
                !sources.hasAnyOnlineSource -> CenteredAction(
                    message = "${sm.noOnlineSourceTitle}\n${sm.noOnlineSourceHint}",
                    action = sm.openSourceManager,
                    palette = palette,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenSources,
                )
                query.isBlank() -> if (pageActive) RecentSearches(
                    history = session.recent,
                    palette = palette,
                    discoverPlatform = discoverPlatform,
                    discover = discovery,
                    foreground = foreground,
                    position = browsePosition,
                    modifier = Modifier.weight(1f),
                    onScroll = ::dismissSearchInput,
                    onChoose = { dismissSearchInput(); query = it },
                    onClear = { session.clearHistory(context) },
                )
                failed -> CenteredAction(s.searchFailed, s.retry, palette, Modifier.weight(1f)) { retry++ }
                !resultsReady -> SearchLoading(palette, Modifier.weight(1f))
                results.isEmpty() -> CenteredAction(s.noSearchResults, s.clearSearch, palette, Modifier.weight(1f)) { query = "" }
                else -> ScrollableList(
                    palette = palette,
                    modifier = Modifier.weight(1f).padding(top = if (sources.available.isEmpty()) 16.dp else 4.dp).drawWithCache {
                        val fadeHeight = 12.dp.toPx()
                        val gradient = Brush.verticalGradient(
                            listOf(palette.background, palette.background.copy(alpha = 0f)), endY = fadeHeight,
                        )
                        onDrawWithContent {
                            drawContent()
                            // 甩动和回到顶部都直接跟随列表位置，不排队播放动画。
                            val strength = if (resultListState.firstVisibleItemIndex > 0) 1f else
                                (resultListState.firstVisibleItemScrollOffset / fadeHeight).coerceAtMost(1f)
                            if (strength > 0f) {
                                drawRect(gradient, alpha = strength, size = Size(size.width, fadeHeight.coerceAtMost(size.height)))
                            }
                        }
                    },
                    state = resultListState,
                ) {
                    itemsIndexed(results, key = { _, t -> t.id }) { idx, track ->
                        val canSelect = track.id in selectableIds
                        val downloadedById = availableDownloads[track.id] == true
                        val localMatched = track.id in localMatchedIds
                        val ownedInLocal = downloadedById || localMatched
                        val ownedLabel = if (downloadedById) s.downloaded else s.localOwned
                        TrackRow(
                            index = idx + 1,
                            track = track,
                            palette = palette,
                            isCurrent = track.id == currentId,
                            isPlaying = isPlaying && track.id == currentId,
                            onClick = {
                                if (selecting) {
                                    // 快速连点只切换本曲的勾选，每首歌在提交集合中只出现一次。
                                    selectedIds = if (track.id in selectedIds) selectedIds - track.id else selectedIds + track.id
                                } else {
                                    dismissSearchInput()
                                    onPlay(track, results)
                                }
                            },
                            selected = if (selecting && canSelect) track.id in selectedIds else null,
                            enabled = !selecting || canSelect,
                            durationSpacing = 12.dp,
                            onLongClick = if (!selecting && canSelect) ({ startBatchSelect(track) }) else null,
                            onLongClickLabel = dc.batchDownload,
                            subtitleBadge = if (ownedInLocal) Lucide.CircleCheck else null,
                            subtitleBadgeDescription = if (ownedInLocal) ownedLabel else null,
                            trailing = {
                                val state = downloads[track.id]
                                if (selecting) {
                                    SearchDownloadStatus(
                                        state = state,
                                        downloaded = ownedInLocal,
                                        palette = palette,
                                        onCancel = { onCancelDownload(track) },
                                        onRetry = { onRetryDownload(track) },
                                    )
                                } else {
                                    SearchTrackMenu(
                                        title = track.title,
                                        state = state,
                                        downloaded = ownedInLocal,
                                        downloadedLabel = ownedLabel,
                                        canDownload = canSelect,
                                        isCurrent = track.id == currentId,
                                        isFavorite = track.id in favorites,
                                        palette = palette,
                                        onOpen = ::dismissSearchInput,
                                        onDownload = {
                                            dismissSearchInput()
                                            onRequestDownload(listOf(track), false) {}
                                        },
                                        onCancelDownload = { onCancelDownload(track) },
                                        onRetryDownload = { onRetryDownload(track) },
                                        onPlayNext = { onPlayNext(track) },
                                        onToggleFavorite = { onToggleFavorite(track) },
                                        onAddToPlaylist = { onAddToPlaylist(track) },
                                    )
                                }
                            },
                        )
                        if (idx < results.lastIndex) {
                            Hairline(palette, Modifier.padding(start = 72.dp, end = 16.dp))
                        }
                    }
                    if (appending || appendFailed) {
                        item {
                            Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                                if (appending) Text(s.searching, color = palette.onBackgroundMuted)
                                else TextButton(onClick = { appendFailed = false }) { Text(s.retry, color = palette.accent) }
                            }
                        }
                    }
                    if (sources.activeSearchSources.size <= 1) item {
                        Text(
                            text = s.catalogSourceLabel(activeSource),
                            modifier = Modifier.padding(16.dp),
                            style = AppTypography.bodySmall,
                            color = palette.onBackgroundMuted,
                        )
                    }
                    item { Spacer(Modifier.height(12.dp)) }
                }
            }

            if (selecting) {
                BatchDownloadBottomBar(
                    selectedCount = selectedTracks.size,
                    palette = palette,
                    onDownload = {
                        if (selectedTracks.isNotEmpty()) {
                            onRequestDownload(selectedTracks, true, exitSelection)
                        }
                    },
                )
            }
        }
    }
}
