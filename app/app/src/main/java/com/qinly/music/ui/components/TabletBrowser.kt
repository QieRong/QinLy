package com.qinly.music.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.playback.PlayMode
import com.qinly.music.playback.PlaybackState
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

@Composable
internal fun TabletNavigation(
    current: Tab,
    palette: Palette,
    onSelect: (Tab) -> Unit,
    railWidth: Dp = 84.dp,
) {
    // 导航底色向左穿透横屏摄像头挖孔与上下系统栏，内容区精确消费安全区，视觉无缝一体。
    val compact = railWidth < 80.dp
    Row(
        Modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)),
    ) {
        NavigationRail(
            modifier = Modifier
                .width(railWidth)
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding(),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            windowInsets = WindowInsets(0, 0, 0, 0),
        ) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = if (compact) Arrangement.Center else Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Tab.entries.forEach { tab ->
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, tween(120), label = "railPress")
                    NavigationRailItem(
                        selected = tab == current,
                        onClick = { onSelect(tab) },
                        interactionSource = interaction,
                        icon = {
                            Icon(
                                tab.icon,
                                null,
                                modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale },
                            )
                        },
                        label = { Text(tab.label(), style = AppTypography.bodySmall, maxLines = 1) },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = palette.accent,
                            selectedTextColor = palette.accent,
                            indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                            unselectedIconColor = palette.onBackgroundMuted,
                            unselectedTextColor = palette.onBackgroundMuted,
                        ),
                    )
                    if (compact) Spacer(Modifier.height(6.dp))
                }
            }
        }
        VerticalDivider(color = palette.divider)
    }
}

@Composable
internal fun PlaybackState.displayQueue(): List<Track> = remember(queue, shuffleOrder) {
    if (shuffleOrder.isEmpty()) queue else {
        val tracks = queue.associateBy(Track::id)
        shuffleOrder.mapNotNull(tracks::get)
    }
}

internal fun PlaybackState.displayIndex(ordered: List<Track>) =
    if (shuffleOrder.isEmpty()) index else ordered.indexOfFirst { it.id == current?.id }

@Composable
internal fun TabletNowPlaying(
    palette: Palette, playback: PlaybackState, modifier: Modifier,
    onExpand: () -> Unit, onBrowse: () -> Unit, browseLocal: Boolean,
    onSeek: (Long) -> Unit, onTogglePlay: () -> Unit, onNext: () -> Unit, onPrevious: () -> Unit,
    onCycleMode: () -> Unit, onSelect: (String) -> Unit,
    onMove: (String, Int) -> Boolean, onRemove: (String) -> Unit,
) {
    val s = LocalStrings.current
    val track = playback.current
    var showQueue by remember { mutableStateOf(false) }
    Row(modifier) {
        VerticalDivider(color = palette.divider)
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 18.dp, vertical = 8.dp),
        ) {
            Text(
                s.nowPlaying, Modifier.fillMaxWidth().padding(vertical = 12.dp),
                style = AppTypography.titleMedium, color = palette.onBackground,
            )
            if (track == null) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(s.noCurrentTrack, color = palette.onBackgroundMuted)
                    TextButton(onClick = onBrowse) { Text(if (browseLocal) s.goLocal else s.tabSearch) }
                }
            } else {
                val context = LocalContext.current
                val revision by SongEdits.revision.collectAsState()
                val song = remember(track, revision) { SongEdits.get(context, track)?.applyTo(track) ?: track }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TrackArtwork(track, Modifier.size(minOf(maxWidth, maxHeight)).clip(MaterialTheme.shapes.large)
                        .clickable(onClickLabel = s.openPlayer, onClick = onExpand))
                }
                Spacer(Modifier.height(12.dp))
                Text(song.title, style = AppTypography.displaySmall, color = palette.onBackground,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                MiniSubtitle(
                    listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "),
                    playback.isPlaying, palette, tablet = true,
                )
                TransportBlock(palette, track.id, playback.mode, playback.isPlaying, null,
                    playback.durationMs, playback.canSeek, playback.error != null, onSeek, onTogglePlay,
                    onNext, onPrevious, onCycleMode, onOpenQueue = { showQueue = true }, compact = true)
            }
        }
    }
    if (showQueue && track != null) {
        val queue = playback.displayQueue()
        val index = playback.displayIndex(queue)
        QueueSheet(palette, queue, index, playback.mode == PlayMode.Shuffle,
            playback.nextShuffleId?.takeIf { index == queue.lastIndex }?.let { id -> queue.firstOrNull { it.id == id }?.title },
            rememberLazyListState(), playback.isPlaying, onSelect, onMove, onRemove, onDismiss = { showQueue = false })
    }
}
