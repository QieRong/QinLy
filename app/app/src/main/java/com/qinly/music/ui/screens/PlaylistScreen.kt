package com.qinly.music.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalDensity
import com.qinly.music.ui.components.BatchDownloadBottomBar
import com.qinly.music.ui.components.BatchSelectionTopBar
import com.qinly.music.ui.components.OnlineTrackDownloadAction
import com.qinly.music.ui.components.PlaylistRowLayout
import com.qinly.music.ui.components.ScrollLocateCurrentFab
import com.qinly.music.ui.components.playlistRowLayout
import com.qinly.music.ui.components.rememberOwnedTrackIds
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.data.UserPlaylist
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.i18n.sourceManage
import com.qinly.music.playback.Downloader
import com.qinly.music.ui.LocalAudioCatalog
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.ScrollableListInternal
import com.qinly.music.ui.components.TrackListSkeleton
import com.qinly.music.ui.components.TrackRow
import com.qinly.music.ui.components.rememberScrollAssistState
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion

@Composable
internal fun PlaylistScreen(
    palette: Palette,
    playlist: UserPlaylist,
    currentId: String?,
    onBack: () -> Unit,
    onOpenLocal: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onShuffle: (List<Track>) -> Unit,
    onRemove: (String) -> Unit,
    onDelete: () -> Unit,
    isPlaying: Boolean,
    readOnly: Boolean = false,
    emptyMessage: String? = null,
    onRequestDownload: (List<Track>, Boolean, () -> Unit) -> Unit = { _, _, _ -> },
    onCancelDownload: (Track) -> Unit = {},
    onRetryDownload: (Track) -> Unit = {},
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    val catalog = LocalAudioCatalog.current
    val downloads by Downloader.states.collectAsState()
    var confirmDelete by rememberSaveable(playlist.id) { mutableStateOf(false) }
    val tracks = remember(playlist.tracks, catalog.tracks) {
        val local = catalog.tracks.orEmpty().associateBy(Track::id)
        playlist.tracks.mapNotNull { track -> if (track.source == TrackSource.Local) local[track.id] else track }
    }
    val ownedIds = rememberOwnedTrackIds(tracks, downloads)
    val selectableTracks = remember(tracks, downloads, ownedIds) {
        tracks.filter { t ->
            val phase = downloads[t.id]?.phase
            t.source != TrackSource.Local && t.id !in ownedIds &&
                (phase == null || phase == Downloader.Phase.Failed || phase == Downloader.Phase.Paused)
        }
    }
    val selectableIds = remember(selectableTracks) { selectableTracks.mapTo(mutableSetOf()) { it.id } }
    var selecting by remember(playlist.id) { mutableStateOf(false) }
    var selectedIds by remember(playlist.id) { mutableStateOf(emptySet<String>()) }
    val selectedTracks = remember(selectableTracks, selectedIds) { selectableTracks.filter { it.id in selectedIds } }
    val allSelected = selectableIds.isNotEmpty() && selectedTracks.size == selectableIds.size
    val exitSelection = {
        selectedIds = emptySet()
        selecting = false
    }
    BackHandler(enabled = selecting, onBack = exitSelection)
    val missing = remember(tracks, playlist.tracks) {
        val ids = tracks.mapTo(hashSetOf(), Track::id)
        playlist.tracks.filterNot { it.id in ids }
    }
    val extra = com.qinly.music.i18n.ExtraStrings.current
    val headerCount = if (!selecting) 1 else 0
    val currentTrackPos = remember(tracks, currentId) { tracks.indexOfFirst { it.id == currentId } }
    val currentItemIndex = if (currentTrackPos < 0) -1 else headerCount + currentTrackPos
    var landing by remember(playlist.id) { mutableIntStateOf(-1) }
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
                locateLastIndex = (headerCount + tracks.lastIndex).coerceAtLeast(0),
                locateEnabled = !selecting,
                onLandingChange = { landing = it },
            ) { layout ->
                if (!selecting) {
                    item {
                        PlaylistHeader(
                            palette, playlist.title, tracks, layout, onBack, onPlayAll, onShuffle,
                            onDelete = if (readOnly) null else ({ confirmDelete = true }),
                            onBatchDownload = if (selectableIds.isNotEmpty()) ({
                                selecting = true
                                selectedIds = selectableIds.toSet()
                            }) else null,
                        )
                    }
                }
                if (tracks.isNotEmpty()) {
                    itemsIndexed(tracks, key = { _, t -> t.id }, contentType = { _, _ -> "track" }) { idx, track ->
                        val dlState = downloads[track.id]
                        val isOnline = track.source != TrackSource.Local
                        val isOwned = isOnline && (track.id in ownedIds || dlState?.phase == Downloader.Phase.Done)
                        val canSelect = track.id in selectableIds
                        // 按实际可见尾控件判定：只读歌单下的本地曲目及已下载在线曲目传 null，保留右侧 20dp 安全留白避让细滚动条。
                        val showDownloadAction = isOnline && (!isOwned || (dlState?.phase != null && dlState.phase != Downloader.Phase.Done))
                        val hasTrailing = if (selecting) isOnline else (showDownloadAction || !readOnly)
                        val landingAlpha by animateFloatAsState(
                            targetValue = if (landing == headerCount + idx) 0.14f else 0f,
                            animationSpec = tween(500),
                            label = "playlistLandingAlpha",
                        )
                        TrackRow(
                            index = null, track = track, palette = palette, isCurrent = track.id == currentId,
                            highlight = landingAlpha,
                            isPlaying = isPlaying,
                            selected = if (selecting && canSelect) track.id in selectedIds else null,
                            enabled = !selecting || canSelect,
                            subtitleBadge = if (isOwned) Lucide.CircleCheck else null,
                            subtitleBadgeDescription = if (isOwned) s.downloaded else null,
                            onLongClick = if (!selecting && canSelect) ({
                                selecting = true
                                selectedIds = setOf(track.id)
                            }) else null,
                            onLongClickLabel = dc.batchDownload,
                            onClick = {
                                if (selecting) {
                                    selectedIds = if (track.id in selectedIds) selectedIds - track.id else selectedIds + track.id
                                } else {
                                    onPlay(track, tracks)
                                }
                            },
                            playlistLayout = layout,
                            trailing = if (!hasTrailing) null else ({
                                if (selecting) {
                                    SearchDownloadStatus(
                                        state = dlState,
                                        downloaded = isOwned,
                                        palette = palette,
                                        onCancel = { onCancelDownload(track) },
                                        onRetry = { onRetryDownload(track) },
                                    )
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (showDownloadAction) {
                                            OnlineTrackDownloadAction(
                                                track = track,
                                                state = dlState,
                                                owned = isOwned,
                                                palette = palette,
                                                onDownload = { onRequestDownload(listOf(track), false) {} },
                                                onCancel = { onCancelDownload(track) },
                                                onRetry = { onRetryDownload(track) },
                                            )
                                        }
                                        if (!readOnly) {
                                            IconAction(
                                                Lucide.X, palette, "${s.removeFromPlaylist} · ${track.title}",
                                                onClick = { onRemove(track.id) },
                                            )
                                        }
                                    }
                                }
                            }),
                        )
                    }
                }
                if (missing.isNotEmpty()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text(when {
                                !catalog.canRead -> extra.accessMissing
                                catalog.tracks == null -> extra.loading
                                else -> extra.unavailable
                            }, color = palette.onBackgroundMuted)
                            if (!catalog.canRead) TextButton(onClick = onOpenLocal) { Text(s.goLocal) }
                        }
                    }
                    if (catalog.canRead && catalog.tracks != null) {
                        items(missing, key = Track::id) { track ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(track.title, Modifier.weight(1f), color = palette.onBackgroundMuted,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (!readOnly) IconAction(Lucide.X, palette, s.removeFromPlaylist + " · " + track.title,
                                    onClick = { onRemove(track.id) })
                            }
                        }
                    }
                } else if (tracks.isEmpty()) {
                    item {
                        val waiting = emptyMessage == extra.loading
                        if (waiting) {
                            TrackListSkeleton(palette = palette, count = 6)
                        } else {
                            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(emptyMessage ?: s.emptyPlaylist, color = palette.onBackgroundMuted)
                                TextButton(onClick = onOpenLocal) { Text(s.goLocal, color = palette.accent) }
                            }
                        }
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
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(s.deletePlaylist) },
            text = { Text(playlist.title) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) { Text(s.deletePlaylist) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(s.cancel) } },
        )
    }
}

/** 按侧栏、迷你栏和系统安全区分配后实际剩下的宽度排版，并按需挂载滑动唤出式右下角悬浮定位准星。 */
@Composable
internal fun PlaylistList(
    palette: Palette,
    locateTargetIndex: Int = -1,
    locateLastIndex: Int = 0,
    locateEnabled: Boolean = false,
    onLandingChange: (Int) -> Unit = {},
    content: LazyListScope.(PlaylistRowLayout) -> Unit,
) {
    val listState = rememberLazyListState()
    val scrollAssist = rememberScrollAssistState(listState)
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val width = maxWidth.coerceAtMost(840.dp)
        val layout = playlistRowLayout(width.value, LocalDensity.current.fontScale)
        Box(Modifier.widthIn(max = width).fillMaxSize()) {
            ScrollableListInternal(palette, Modifier.fillMaxSize(), state = listState, scrollAssist = scrollAssist) { content(layout) }
            ScrollLocateCurrentFab(
                palette = palette,
                listState = listState,
                targetIndex = locateTargetIndex,
                lastIndex = locateLastIndex,
                enabled = locateEnabled,
                scrollAssist = scrollAssist,
                onLandingChange = onLandingChange,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 16.dp),
            )
        }
    }
}

@Composable
internal fun PlaylistHeader(
    palette: Palette,
    title: String,
    tracks: List<Track>,
    layout: PlaylistRowLayout,
    onBack: () -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onShuffle: (List<Track>) -> Unit,
    onDelete: (() -> Unit)? = null,
    onSaveAsPlaylist: (() -> Unit)? = null,
    onFavoriteAll: (() -> Unit)? = null,
    onBatchDownload: (() -> Unit)? = null,
    allFavorited: Boolean = false,
) {
    val s = LocalStrings.current
    val sm = s.sourceManage
    val dc = s.downloadCenter
    val minutes = remember(tracks) {
        if (tracks.any { it.durationMs <= 0 }) 0
        else ((tracks.sumOf { it.durationMs } + 30_000L) / 60_000L).toInt()
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = if (onDelete == null) 16.dp else 4.dp, top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction(Lucide.ChevronLeft, palette, s.back, onClick = onBack)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title, Modifier.semantics { heading() },
                style = AppTypography.displaySmall, color = palette.onBackground,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (tracks.isNotEmpty()) {
                val count = s.songCount(tracks.size)
                Text(
                    if (minutes > 0 && !layout.compact) "$count · ${s.minutesLabel(minutes)}" else count,
                    style = AppTypography.bodyMedium, color = palette.onBackgroundMuted,
                )
            }
        }
        if (onDelete != null) IconAction(Lucide.Trash2, palette, s.deletePlaylist, onClick = onDelete)
    }
    if (tracks.isEmpty()) return
    // 左侧保留单一「随机播放」强调色主按钮，右侧统一用 48dp Lucide 矢量图标承载次要动作。
    Row(
        Modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val reduced = rememberReducedMotion()
        // 快速连点由 AppShell 的 QueueStartGate 合并，按压只缩放按钮内容，松手回弹。
        val scale by animateFloatAsState(
            if (pressed && !reduced) 0.94f else 1f, tween(120), label = "playlistShufflePress",
        )
        Button(
            onClick = { onShuffle(tracks) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            interactionSource = interaction,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.accent,
                contentColor = palette.onAccent,
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        ) {
            // 方案 2A：纯图标强调色主胶囊（保留完整无障碍名称），任何屏宽、六语种与放大字体均永不截断。
            Box(
                Modifier.graphicsLayer { scaleX = scale; scaleY = scale },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Lucide.Shuffle, contentDescription = s.shuffle, modifier = Modifier.size(20.dp))
            }
        }
        if (onSaveAsPlaylist != null) {
            HeaderIconTile(
                icon = Lucide.ListPlus,
                description = sm.saveAsPlaylist,
                palette = palette,
                active = false,
                onClick = onSaveAsPlaylist,
            )
        }
        if (onFavoriteAll != null) {
            HeaderIconTile(
                icon = if (allFavorited) Lucide.HeartFilled else Lucide.Heart,
                description = sm.favoriteAll,
                palette = palette,
                active = allFavorited,
                onClick = onFavoriteAll,
            )
        }
        if (onBatchDownload != null) {
            HeaderIconTile(
                icon = Lucide.Download,
                description = dc.batchDownload,
                palette = palette,
                active = false,
                onClick = onBatchDownload,
            )
        }
        HeaderIconTile(
            icon = Lucide.Play,
            description = s.playAll,
            palette = palette,
            active = false,
            onClick = { onPlayAll(tracks) },
        )
    }
}

@Composable
private fun HeaderIconTile(
    icon: ImageVector,
    description: String,
    palette: Palette,
    active: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduced = rememberReducedMotion()
    val scale by animateFloatAsState(
        if (pressed && !reduced) 0.92f else 1f, tween(110), label = "headerTileScale",
    )
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (active) palette.accent.copy(alpha = 0.16f) else palette.surface,
        border = BorderStroke(1.dp, if (active) palette.accent else palette.divider),
        modifier = Modifier
            .size(48.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.foundation.LocalIndication.current,
                role = Role.Button,
                onClickLabel = description,
                onClick = onClick,
            ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = if (active) palette.accent else palette.onBackground,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
