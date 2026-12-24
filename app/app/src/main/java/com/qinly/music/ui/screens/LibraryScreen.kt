package com.qinly.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.data.UserPlaylist
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.i18n.listeningStats
import com.qinly.music.playback.Downloader
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.LineIcon
import com.qinly.music.ui.components.ScrollableList
import com.qinly.music.ui.components.TrackArtwork
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

@Composable
internal fun LibraryScreen(
    palette: Palette,
    playlists: List<UserPlaylist>,
    onOpenPlaylist: (String) -> Unit,
    onOpenFavorites: () -> Unit,
    onRecent: () -> Unit,
    onAdded: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onOpenListeningReview: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onCreate: (String) -> Unit,
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    val ls = s.listeningStats
    val extra = com.qinly.music.i18n.ExtraStrings.current
    val tasks by Downloader.tasks.collectAsState()
    val activeCount = tasks.count { it.isActive }
    var creating by rememberSaveable { mutableStateOf(false) }

    @Composable
    fun Profile() {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                s.tabProfile, Modifier.weight(1f).semantics { heading() },
                style = AppTypography.displayLarge, color = palette.onBackground,
            )
            IconAction(Lucide.Settings, palette, s.settingsTitle, onClick = onOpenSettings)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            val stacked = maxWidth < 340.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            @Composable
            fun Shortcut(title: String, icon: ImageVector, action: () -> Unit, modifier: Modifier, badgeText: String? = null) {
                val target = modifier.clip(MaterialTheme.shapes.medium)
                    .clickable(role = Role.Button, onClick = action)
                if (stacked) {
                    Row(
                        target.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(icon, palette, tint = palette.accent)
                        Text(title, Modifier.weight(1f).padding(start = 16.dp),
                            style = AppTypography.bodyLarge, color = palette.onBackground)
                        if (badgeText != null) {
                            Text(badgeText, style = AppTypography.bodySmall, color = palette.accent, modifier = Modifier.padding(end = 8.dp))
                        }
                        LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                    }
                } else {
                    Column(
                        target.padding(horizontal = 4.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            LineIcon(icon, palette, tint = palette.accent)
                        }
                        Text(
                            text = if (badgeText != null) "$title ($badgeText)" else title,
                            style = AppTypography.bodyMedium,
                            color = palette.onBackground,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            @Composable
            fun Shortcuts(modifier: Modifier) {
                Shortcut(s.favorites, Lucide.Heart, onOpenFavorites, modifier)
                Shortcut(extra.recentPlays, Lucide.History, onRecent, modifier)
                Shortcut(extra.recentAdded, Lucide.ListOrdered, onAdded, modifier)
                Shortcut(
                    title = dc.downloadManager,
                    icon = Lucide.Download,
                    action = onOpenDownloads,
                    modifier = modifier,
                    badgeText = if (activeCount > 0) activeCount.toString() else null,
                )
            }
            if (stacked) Column { Shortcuts(Modifier.fillMaxWidth()) }
            else Row(Modifier.fillMaxWidth()) { Shortcuts(Modifier.weight(1f)) }
        }
        Hairline(palette, Modifier.padding(horizontal = 16.dp).padding(top = 12.dp))
        Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Text(
                text = ls.toolsSection,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .semantics { heading() },
                style = AppTypography.labelLarge,
                color = palette.onBackgroundMuted,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(role = Role.Button, onClick = onOpenListeningReview)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Lucide.ChartNoAxesColumn, palette, Modifier.size(20.dp), tint = palette.accent)
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = ls.reviewTitle,
                        style = AppTypography.titleMedium,
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = ls.reviewSubtitle,
                        style = AppTypography.bodySmall,
                        color = palette.onBackgroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
            }
        }
    }

    @Composable
    fun PlaylistsList(modifier: Modifier = Modifier, showProfile: Boolean = false) {
        ScrollableList(palette, modifier = modifier) {
            if (showProfile) item {
                Profile()
                Hairline(palette, Modifier.padding(horizontal = 16.dp).padding(top = 12.dp))
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        s.playlists, Modifier.weight(1f).semantics { heading() },
                        style = AppTypography.displaySmall, color = palette.onBackground,
                    )
                    if (playlists.isNotEmpty()) {
                        TextButton(onClick = { creating = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                            LineIcon(Lucide.ListPlus, palette, tint = palette.accent)
                            Text(s.newPlaylist, Modifier.padding(start = 6.dp), color = palette.accent)
                        }
                    }
                }
            }
            if (playlists.isEmpty()) {
                item {
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { creating = true }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlaylistPlaceholder(palette, Lucide.ListPlus)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(s.newPlaylist, style = AppTypography.titleMedium, color = palette.accent)
                            Text(s.noPlaylists, style = AppTypography.bodyMedium, color = palette.onBackgroundMuted)
                        }
                        LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                    }
                }
            }
            items(playlists, key = UserPlaylist::id) { playlist ->
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpenPlaylist(playlist.id) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val cover = playlist.tracks.firstOrNull()
                    if (cover == null) PlaylistPlaceholder(palette, Lucide.ListMusic)
                    else TrackArtwork(cover, size = 52)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            playlist.title, style = AppTypography.titleMedium, color = palette.onBackground,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(s.songCount(playlist.tracks.size), color = palette.onBackgroundMuted, style = AppTypography.bodyMedium)
                    }
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val totalWidth = maxWidth
        val twoPane = rememberWindowMetrics(maxWidth, maxHeight).useTwoPaneDetail
        if (twoPane) {
            // 平板 S5：左列保留快捷入口，右列独立滚动歌单与新建入口。
            Row(Modifier.fillMaxSize()) {
                ScrollableList(palette, modifier = Modifier.width((totalWidth * 0.4f).coerceIn(260.dp, 360.dp)).fillMaxHeight()) {
                    item { Profile() }
                }
                VerticalDivider(color = palette.divider)
                PlaylistsList(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            PlaylistsList(showProfile = true)
        }
    }
    if (creating) {
        PlaylistNameDialog(playlists, onDismiss = { creating = false }) { title ->
            creating = false
            onCreate(title)
        }
    }
}

@Composable
private fun PlaylistPlaceholder(palette: Palette, icon: ImageVector) {
    Box(
        Modifier.size(52.dp).clip(MaterialTheme.shapes.small).background(palette.surface),
        contentAlignment = Alignment.Center,
    ) {
        LineIcon(icon, palette, tint = palette.accent)
    }
}
