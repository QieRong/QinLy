package com.qinly.music.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.PlaylistResult
import com.qinly.music.data.Track
import com.qinly.music.data.UserPlaylists
import com.qinly.music.i18n.ExtraStrings
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.discover
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.i18n.sourceManage
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.MusicCollection
import com.qinly.music.playback.MusicSearchPage
import com.qinly.music.playback.OnlineMusicSources
import com.qinly.music.playback.loadRemoteArtwork
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.components.BatchDownloadBottomBar
import com.qinly.music.ui.components.BatchSelectionTopBar
import com.qinly.music.ui.components.CollectionGridSkeleton
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.TrackListSkeleton
import com.qinly.music.ui.components.TrackRow
import com.qinly.music.ui.components.rememberOwnedTrackIds
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val DEFAULT_VISIBLE_CHARTS = 6

@Composable
internal fun collectionBlocks(
    platform: String?,
    state: DiscoverSession,
    palette: Palette,
    foreground: Boolean,
    dismissInput: () -> Unit,
): LazyListScope.() -> Unit {
    val s = LocalStrings.current
    val labels = s.discover
    val sm = s.sourceManage
    val supportsDiscover = platform in setOf("kw", "wy", "tx", "kg")
    var retry by remember(platform) { mutableIntStateOf(0) }
    var chartsFailed by remember(platform) { mutableStateOf(false) }
    val chartsExpanded = state.isChartsExpanded(platform)
    var groupsFailed by remember(platform) { mutableStateOf(false) }
    val group = platform?.let { state.selectedGroupByPlatform[it] }
    val tag = platform?.let { state.selectedTagByPlatform[it] }
    var listFailed by remember(platform, tag) { mutableStateOf(false) }

    LaunchedEffect(platform, supportsDiscover, foreground, retry) {
        if (!supportsDiscover || platform == null || !foreground || state.chartsByPlatform.containsKey(platform)) {
            return@LaunchedEffect
        }
        chartsFailed = false
        val fetched = OnlineMusicSources.discoverCharts(platform)
        if (fetched != null) state.chartsByPlatform[platform] = fetched
        else chartsFailed = true
    }
    LaunchedEffect(platform, supportsDiscover, foreground, retry) {
        if (!supportsDiscover || platform == null || !foreground || state.groupsByPlatform.containsKey(platform)) {
            return@LaunchedEffect
        }
        groupsFailed = false
        val fetched = OnlineMusicSources.discoverGroups(platform)
        if (fetched != null) state.groupsByPlatform[platform] = fetched
        else groupsFailed = true
    }
    LaunchedEffect(platform, supportsDiscover, foreground, retry, tag) {
        if (!supportsDiscover || platform == null || !foreground) return@LaunchedEffect
        val key = state.playlistKey(platform, tag)
        if (state.playlistsByPlatformTag.containsKey(key)) return@LaunchedEffect
        listFailed = false
        // 快速换标签取消旧请求，迟到的结果不能覆盖新分类。
        delay(180)
        val result = OnlineMusicSources.discoverPlaylists(platform, tag?.id)
        if (tag == state.selectedTagByPlatform[platform]) {
            if (result != null) state.playlistsByPlatformTag[key] = result
            else listFailed = true
        }
    }

    fun open(item: MusicCollection) {
        dismissInput()
        if (state.opened == null) state.opened = item
    }

    val charts = platform?.let { state.chartsByPlatform[it] }
    val groups = platform?.let { state.groupsByPlatform[it] }.orEmpty()
    val cards = platform?.let { state.playlistsByPlatformTag[state.playlistKey(it, tag)] }
    return {
        if (!supportsDiscover || platform == null) {
            item {
                Spacer(Modifier.height(12.dp))
                EmptyDiscoverCard(sm.noDiscoverContent, palette)
            }
        } else {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = labels.charts,
                        modifier = Modifier.weight(1f),
                        style = AppTypography.titleLarge,
                        color = palette.onBackground,
                    )
                    if (charts != null && charts.size > DEFAULT_VISIBLE_CHARTS) {
                        TextButton(
                            onClick = { state.setChartsExpanded(platform, !chartsExpanded) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = if (chartsExpanded) sm.collapseAll else sm.expandAll,
                                color = palette.accent,
                            )
                        }
                    }
                }
            }
            if (charts == null) {
                item {
                    if (chartsFailed) LoadStatus(true, palette) { retry++ }
                    else CollectionGridSkeleton(palette, itemCount = DEFAULT_VISIBLE_CHARTS)
                }
            } else if (charts.isEmpty()) {
                item { EmptyDiscoverCard(sm.noDiscoverContent, palette) }
            } else {
                val visibleCharts = if (chartsExpanded) charts else charts.take(DEFAULT_VISIBLE_CHARTS)
                item {
                    CollectionGrid(visibleCharts, palette, onOpen = ::open)
                }
            }

            item {
                SectionTitle(s.recommended, palette)
                if (groupsFailed && groups.isEmpty()) LoadStatus(true, palette) { retry++ }
                if (groups.isNotEmpty()) {
                    CategoryStrip(
                        names = listOf(s.hottest) + groups.map { it.name },
                        selected = (group?.let { groups.indexOf(it) } ?: -1) + 1,
                        scrollKey = "$platform:group",
                        session = state,
                        palette = palette,
                    ) { i ->
                        val next = groups.getOrNull(i - 1)
                        state.select(platform, next, next?.tags?.firstOrNull())
                    }
                    if (group != null) key(platform, group) {
                        CategoryStrip(
                            names = group.tags.map { it.name },
                            selected = tag?.let { group.tags.indexOf(it) } ?: -1,
                            scrollKey = "$platform:tag:${group.name}",
                            session = state,
                            palette = palette,
                        ) { i ->
                            state.select(platform, group, group.tags[i])
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (cards == null) {
                item {
                    // 切分类加载态渲染等高 3 行卡片骨架，彻底防止列表高度塌缩跳回上方。
                    if (listFailed) LoadStatus(true, palette) { retry++ }
                    else CollectionGridSkeleton(palette, itemCount = 9)
                }
            }
            else if (cards.isEmpty()) item { EmptyDiscoverCard(sm.noPlaylists, palette) }
            else item { CollectionGrid(cards, palette, onOpen = ::open) }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** 完整自适应卡片网格：避免横向滑条在屏幕边缘把卡片腰斩遮挡，手机竖屏整齐三列。 */
@Composable
private fun CollectionGrid(
    items: List<MusicCollection>,
    palette: Palette,
    onOpen: (MusicCollection) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val columns = ((maxWidth.value + 12) / 116).toInt().coerceIn(3, 6)
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { card ->
                        CollectionCard(card, palette, Modifier.weight(1f)) { onOpen(card) }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun EmptyDiscoverCard(message: String, palette: Palette) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.divider),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Lucide.ListMusic,
                contentDescription = null,
                tint = palette.onBackgroundMuted,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = message,
                style = AppTypography.bodyMedium,
                color = palette.onBackgroundMuted,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CategoryStrip(
    names: List<String>,
    selected: Int,
    scrollKey: String,
    session: DiscoverSession,
    palette: Palette,
    select: (Int) -> Unit,
) {
    val saved = remember(scrollKey) { session.categoryScroll(scrollKey) }
    val rowState = rememberLazyListState(saved.first, saved.second)
    DisposableEffect(scrollKey, rowState) {
        onDispose {
            session.saveCategoryScroll(scrollKey, rowState.firstVisibleItemIndex, rowState.firstVisibleItemScrollOffset)
        }
    }
    LaunchedEffect(selected, names.size) {
        if (selected !in names.indices) return@LaunchedEffect
        val visible = rowState.layoutInfo.visibleItemsInfo.any { it.index == selected }
        if (!visible) {
            rowState.animateScrollToItem((selected - 1).coerceAtLeast(0))
        }
    }
    LazyRow(
        state = rowState,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(names.size) { index ->
            FilterChip(
                selected = index == selected,
                onClick = { if (index != selected) select(index) },
                label = { Text(names[index]) },
                leadingIcon = if (selected == index) ({
                    Icon(Lucide.Check, null, tint = palette.accent, modifier = Modifier.size(18.dp))
                }) else null,
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String, palette: Palette) {
    Text(
        text = title,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 10.dp),
        style = AppTypography.titleLarge,
        color = palette.onBackground,
    )
}

@Composable
private fun CollectionCard(item: MusicCollection, palette: Palette, modifier: Modifier, open: () -> Unit) {
    val context = LocalContext.current
    val art by produceState<android.graphics.Bitmap?>(null, item.cover) {
        value = null
        item.cover?.let { value = loadRemoteArtwork(it, 400, context) }
    }
    // 仅裁切封面圆角，不裁切外层文字与日期底边，彻底杜绝左下角字形被削角。
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = open)
            .padding(bottom = 4.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = art
            if (bitmap == null) Icon(Lucide.ListMusic, null, Modifier.size(30.dp), tint = palette.accent)
            else Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Text(
            text = item.title,
            modifier = Modifier.padding(top = 7.dp),
            color = palette.onBackground,
            style = AppTypography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.date.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = item.date,
                color = palette.onBackgroundMuted,
                style = AppTypography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LoadStatus(failed: Boolean, palette: Palette, retry: () -> Unit) {
    val s = LocalStrings.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (failed) s.discover.loadFailed else ExtraStrings.current.loading,
            Modifier.weight(1f),
            color = palette.onBackgroundMuted,
        )
        if (failed) TextButton(onClick = retry) { Text(s.retry, color = palette.accent) }
    }
}

@Composable
internal fun CollectionDetail(
    item: MusicCollection,
    palette: Palette,
    currentId: String?,
    isPlaying: Boolean,
    favorites: Set<String>,
    downloads: Map<String, Downloader.State>,
    pageActive: Boolean,
    foreground: Boolean,
    unlockedByLx: Boolean,
    onBack: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onRequestDownload: (List<Track>, Boolean, () -> Unit) -> Unit,
    onCancelDownload: (Track) -> Unit,
    onRetryDownload: (Track) -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onShuffle: (List<Track>) -> Unit,
) {
    val s = LocalStrings.current
    val sm = s.sourceManage
    val dc = s.downloadCenter
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember(item) { mutableStateOf<MusicSearchPage?>(null) }
    var page by remember(item) { mutableIntStateOf(0) }
    var failed by remember(item) { mutableStateOf(false) }
    var retry by remember(item) { mutableIntStateOf(0) }
    var loading by remember(item) { mutableStateOf(true) }
    var savingPlaylist by remember(item) { mutableStateOf(false) }
    var favoritingAll by remember(item) { mutableStateOf(false) }
    var selecting by remember(item) { mutableStateOf(false) }
    var selectedIds by remember(item) { mutableStateOf(emptySet<String>()) }
    val exitSelection = {
        selectedIds = emptySet()
        selecting = false
    }
    BackHandler(enabled = pageActive) {
        if (selecting) exitSelection() else onBack()
    }
    LaunchedEffect(foreground, item, page, retry, unlockedByLx) {
        if (!foreground || !loading) return@LaunchedEffect
        val response = OnlineMusicSources.discoverTracks(item, page, unlockedByLx)
        if (response != null) {
            val previous = result?.tracks.orEmpty()
            val tracks = (previous + response.tracks).distinctBy { it.id }
            result = MusicSearchPage(tracks, response.nextPage.takeIf { tracks.size > previous.size })
        }
        failed = response == null
        loading = false
    }
    val tracks = result?.tracks.orEmpty()
    val ownedIds = rememberOwnedTrackIds(tracks, downloads, active = foreground)
    val downloadableCandidates = remember(tracks, downloads, ownedIds) {
        tracks.filter { song ->
            val phase = downloads[song.id]?.phase
            song.id !in ownedIds && (phase == null || phase == Downloader.Phase.Failed || phase == Downloader.Phase.Paused)
        }
    }
    val selectableIds = remember(downloadableCandidates) { downloadableCandidates.mapTo(mutableSetOf()) { it.id } }
    val selectedTracks = remember(downloadableCandidates, selectedIds) { downloadableCandidates.filter { it.id in selectedIds } }
    val allSelected = selectableIds.isNotEmpty() && selectedTracks.size == selectableIds.size
    val allFavorited = tracks.isNotEmpty() && tracks.all { it.id in favorites }
    val headerCount = if (!selecting) 1 else 0
    val currentTrackPos = remember(tracks, currentId) { tracks.indexOfFirst { it.id == currentId } }
    val currentItemIndex = if (currentTrackPos < 0) -1 else headerCount + currentTrackPos
    var landing by remember(item) { mutableIntStateOf(-1) }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            BatchSelectionTopBar(
                selectedCount = selectedTracks.size,
                allSelected = allSelected,
                hasSelectable = selectableIds.isNotEmpty(),
                palette = palette,
                onCancel = exitSelection,
                onToggleSelectAll = { selectedIds = if (allSelected) emptySet() else selectableIds.toSet() },
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            PlaylistList(
                palette = palette,
                locateTargetIndex = currentItemIndex,
                locateLastIndex = (headerCount + tracks.size).coerceAtLeast(0),
                locateEnabled = pageActive && !selecting,
                onLandingChange = { landing = it },
            ) { layout ->
                if (!selecting) {
                    item {
                        PlaylistHeader(
                            palette = palette,
                            title = item.title,
                            tracks = tracks,
                            layout = layout,
                            onBack = onBack,
                            onPlayAll = onPlayAll,
                            onShuffle = onShuffle,
                            allFavorited = allFavorited,
                            onBatchDownload = if (selectableIds.isNotEmpty()) ({
                                // 点歌单头部批量下载默认全选未下载曲目，1 步直达整单下或勾选剔除几首。
                                selecting = true
                                selectedIds = selectableIds.toSet()
                            }) else null,
                            onSaveAsPlaylist = {
                                // 快速连点只提交一次整单落盘，防止重复建同名歌单。
                                if (!savingPlaylist && tracks.isNotEmpty()) {
                                    savingPlaylist = true
                                    scope.launch {
                                        val (res, _) = UserPlaylists.saveCollection(context, item.title, tracks)
                                        savingPlaylist = false
                                        if (res == PlaylistResult.Saved) Hints.show("${sm.savedAsPlaylist} · ${item.title}")
                                        else Hints.show(s.favoriteFailed, tone = HintTone.Error)
                                    }
                                }
                            },
                            onFavoriteAll = {
                                if (!favoritingAll && tracks.isNotEmpty()) {
                                    if (allFavorited) {
                                        Hints.show(sm.alreadyAllFavorited)
                                    } else {
                                        favoritingAll = true
                                        scope.launch {
                                            val added = AppPrefs.addFavorites(context, tracks)
                                            favoritingAll = false
                                            when {
                                                added > 0 -> Hints.show(sm.favoritedAllCount(added))
                                                added == 0 -> Hints.show(sm.alreadyAllFavorited)
                                                else -> Hints.show(s.favoriteFailed, tone = HintTone.Error)
                                            }
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
                itemsIndexed(tracks, key = { _, song -> song.id }, contentType = { _, _ -> "track" }) { idx, song ->
                    val dlState = downloads[song.id]
                    val isDownloaded = song.id in ownedIds || dlState?.phase == Downloader.Phase.Done
                    val canSelect = song.id in selectableIds
                    val landingAlpha by animateFloatAsState(
                        targetValue = if (landing == headerCount + idx) 0.14f else 0f,
                        animationSpec = tween(500),
                        label = "collectionLandingAlpha",
                    )
                    TrackRow(
                        index = null,
                        track = song,
                        palette = palette,
                        isCurrent = currentId == song.id,
                        highlight = landingAlpha,
                        isPlaying = isPlaying && currentId == song.id,
                        playlistLayout = layout,
                        selected = if (selecting && canSelect) song.id in selectedIds else null,
                        enabled = !selecting || canSelect,
                        subtitleBadge = if (isDownloaded) Lucide.CircleCheck else null,
                        subtitleBadgeDescription = if (isDownloaded) s.downloaded else null,
                        onLongClick = if (!selecting && canSelect) ({
                            selecting = true
                            selectedIds = setOf(song.id)
                        }) else null,
                        onLongClickLabel = dc.batchDownload,
                        onClick = {
                            if (selecting) {
                                selectedIds = if (song.id in selectedIds) selectedIds - song.id else selectedIds + song.id
                            } else {
                                onPlay(song, tracks)
                            }
                        },
                        trailing = {
                            if (selecting) {
                                SearchDownloadStatus(
                                    state = dlState,
                                    downloaded = isDownloaded,
                                    palette = palette,
                                    onCancel = { onCancelDownload(song) },
                                    onRetry = { onRetryDownload(song) },
                                )
                            } else {
                                SearchTrackMenu(
                                    title = song.title,
                                    state = dlState,
                                    downloaded = isDownloaded,
                                    downloadedLabel = s.downloaded,
                                    canDownload = canSelect,
                                    isCurrent = song.id == currentId,
                                    isFavorite = song.id in favorites,
                                    palette = palette,
                                    onOpen = {},
                                    onDownload = { onRequestDownload(listOf(song), false) {} },
                                    onCancelDownload = { onCancelDownload(song) },
                                    onRetryDownload = { onRetryDownload(song) },
                                    onPlayNext = { onPlayNext(song) },
                                    onToggleFavorite = { onToggleFavorite(song) },
                                    onAddToPlaylist = { onAddToPlaylist(song) },
                                )
                            }
                        },
                    )
                    Hairline(palette)
                }
                item {
                    when {
                        loading && tracks.isEmpty() -> TrackListSkeleton(palette = palette, count = 8)
                        loading || failed -> LoadStatus(!loading && failed, palette) {
                            if (!loading) {
                                loading = true
                                retry++
                            }
                        }
                        tracks.isEmpty() -> Text(s.emptyPlaylist, Modifier.padding(16.dp), color = palette.onBackgroundMuted)
                        result?.nextPage != null -> TextButton(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            onClick = {
                                if (!loading) result?.nextPage?.let { next ->
                                    page = next
                                    loading = true
                                }
                            },
                        ) { Text(s.discover.loadMore, color = palette.accent) }
                    }
                }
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
