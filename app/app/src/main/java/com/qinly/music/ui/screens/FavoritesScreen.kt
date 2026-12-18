package com.qinly.music.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.playback.Downloader
import com.qinly.music.ui.LocalAudioCatalog
import com.qinly.music.ui.components.BatchDownloadBottomBar
import com.qinly.music.ui.components.BatchSelectionTopBar
import com.qinly.music.ui.components.FavoriteButton
import com.qinly.music.ui.components.OnlineTrackDownloadAction
import com.qinly.music.ui.components.TrackRow
import com.qinly.music.ui.components.rememberOwnedTrackIds
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

/** 收藏列表合并当前曲库和已保存的在线曲目；在线曲目支持单曲直下与头部一键/长按多选批量下载。 */
@Composable
fun FavoritesScreen(
    isPlaying: Boolean,
    palette: Palette,
    favorites: Set<String>,
    recentQueue: List<Track>,
    currentId: String?,
    onBack: () -> Unit,
    onOpenLocal: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onShuffle: (List<Track>) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onRequestDownload: (List<Track>, Boolean, () -> Unit) -> Unit = { _, _, _ -> },
    onCancelDownload: (Track) -> Unit = {},
    onRetryDownload: (Track) -> Unit = {},
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    val context = LocalContext.current
    val catalog = LocalAudioCatalog.current
    val granted = catalog.canRead
    val scanned = catalog.tracks != null
    val library = catalog.tracks.orEmpty()
    val downloads by Downloader.states.collectAsState()

    val online = remember(context, favorites, recentQueue) {
        (AppPrefs.onlineFavorites(context) + recentQueue).filter { it.source != TrackSource.Local && it.id in favorites }
            .distinctBy { it.id }
    }
    val tracks = remember(library, favorites, online) { library.filter { it.id in favorites } + online }
    val ownedIds = rememberOwnedTrackIds(tracks, downloads)
    val selectableTracks = remember(tracks, downloads, ownedIds) {
        tracks.filter { t ->
            val phase = downloads[t.id]?.phase
            t.source != TrackSource.Local && t.id !in ownedIds && (phase == null || phase == Downloader.Phase.Failed)
        }
    }
    val selectableIds = remember(selectableTracks) { selectableTracks.mapTo(mutableSetOf()) { it.id } }
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    val selectedTracks = remember(selectableTracks, selectedIds) { selectableTracks.filter { it.id in selectedIds } }
    val allSelected = selectableIds.isNotEmpty() && selectedTracks.size == selectableIds.size
    val exitSelection = {
        selectedIds = emptySet()
        selecting = false
    }
    BackHandler(enabled = selecting, onBack = exitSelection)
    val extra = com.qinly.music.i18n.ExtraStrings.current
    val showPermissionHint = !granted && (tracks.isEmpty() || favorites.size > online.size)
    val headerCount = (if (!selecting) 1 else 0) + (if (showPermissionHint) 1 else 0)
    val currentTrackPos = remember(tracks, currentId) { tracks.indexOfFirst { it.id == currentId } }
    val currentItemIndex = if (currentTrackPos < 0) -1 else headerCount + currentTrackPos
    var landing by remember { mutableIntStateOf(-1) }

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
                            palette, s.favorites, tracks, layout, onBack, onPlayAll, onShuffle,
                            onBatchDownload = if (selectableIds.isNotEmpty()) ({
                                selecting = true
                                selectedIds = selectableIds.toSet()
                            }) else null,
                        )
                    }
                }
                if (showPermissionHint) {
                    item {
                        EmptyBlock(
                            title = s.permissionNeeded,
                            hint = s.permissionHint,
                            action = s.goLocal,
                            palette = palette,
                            onAction = onOpenLocal,
                        )
                    }
                }
                when {
                    granted && !scanned && tracks.isEmpty() -> item {
                        Text(extra.loading, Modifier.padding(24.dp), color = palette.onBackgroundMuted)
                    }
                    scanned && tracks.isEmpty() -> item {
                        EmptyBlock(
                            title = s.noFavorites,
                            hint = s.noFavoritesHint,
                            action = s.goLocal,
                            palette = palette,
                            onAction = onOpenLocal,
                        )
                    }
                    else -> itemsIndexed(tracks, key = { _, t -> t.id }, contentType = { _, _ -> "track" }) { idx, track ->
                        val dlState = downloads[track.id]
                        val isOnline = track.source != TrackSource.Local
                        val isOwned = isOnline && (track.id in ownedIds || dlState?.phase == Downloader.Phase.Done)
                        val canSelect = track.id in selectableIds
                        val landingAlpha by animateFloatAsState(
                            targetValue = if (landing == headerCount + idx) 0.14f else 0f,
                            animationSpec = tween(500),
                            label = "favoritesLandingAlpha",
                        )
                        TrackRow(
                            index = null,
                            playlistLayout = layout,
                            track = track,
                            palette = palette,
                            isCurrent = track.id == currentId, highlight = landingAlpha, isPlaying = isPlaying,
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
                            trailing = {
                                if (selecting) {
                                    if (isOnline) {
                                        SearchDownloadStatus(
                                            state = dlState,
                                            downloaded = isOwned,
                                            palette = palette,
                                            onCancel = { onCancelDownload(track) },
                                            onRetry = { onRetryDownload(track) },
                                        )
                                    }
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (isOnline) {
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
                                        FavoriteButton(
                                            palette = palette,
                                            favorite = true,
                                            descriptionOn = s.unfavorite,
                                            descriptionOff = s.favorite,
                                            onClick = { onToggleFavorite(track) },
                                        )
                                    }
                                }
                            },
                        )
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

/** 带动作的空态：一句说明 + 为什么空 + 一个能点的出口。 */
@Composable
private fun EmptyBlock(
    title: String,
    hint: String,
    action: String,
    palette: Palette,
    onAction: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = AppTypography.bodyLarge, color = palette.onBackground)
        Spacer(Modifier.height(8.dp))
        Text(hint, style = AppTypography.bodyMedium, color = palette.onBackgroundMuted)
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(action, style = AppTypography.bodyLarge, color = palette.accent)
        }
    }
}
