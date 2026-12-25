package com.qinly.music.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.LocalTrackMatcher
import com.qinly.music.ui.LocalAudioCatalog
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 统一解析列表里哪些在线曲目已经下载或本机曲库已有同录音：
 * 榜单/歌单/收藏/播放页共用，确保重启后「已下载」绿勾不丢、批量下载自动跳过已有曲目。
 */
@Composable
internal fun rememberOwnedTrackIds(
    tracks: List<Track>,
    downloads: Map<String, Downloader.State>,
    active: Boolean = true,
): Set<String> {
    val context = LocalContext.current
    val catalog = LocalAudioCatalog.current
    val onlineTracks = remember(tracks) { tracks.filter { it.source != TrackSource.Local } }
    val finishedIds = remember(downloads) {
        downloads.filterValues { it.phase == Downloader.Phase.Done }.keys
    }
    var owned by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(context, active, onlineTracks, catalog.tracks, finishedIds) {
        if (!active || onlineTracks.isEmpty()) {
            if (onlineTracks.isEmpty()) owned = emptySet()
            return@LaunchedEffect
        }
        val localTracks = catalog.tracks.orEmpty()
        val downloaded = Downloader.availableDownloads(context, onlineTracks)
        val matched = withContext(Dispatchers.Default) {
            if (localTracks.isEmpty()) emptySet()
            else LocalTrackMatcher.Index(localTracks).matchOnlineIds(onlineTracks)
        }
        owned = downloaded + matched
    }
    return owned
}

/**
 * 统一的在线曲目单曲下载图标按钮（用于播放页顶栏、收藏页、歌单页行尾）：
 * - 本地曲目不渲染；
 * - 下载中显示环形进度+取消 X；写标签/入库显示强调色下载图标；
 * - 失败显示重试图标；已入库（当 showDoneBadge=true 时）显示强调色绿勾；未下载显示下载图标。
 */
@Composable
internal fun OnlineTrackDownloadAction(
    track: Track,
    state: Downloader.State?,
    owned: Boolean,
    palette: Palette,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    showDoneBadge: Boolean = false,
) {
    if (track.source == TrackSource.Local) return
    val s = LocalStrings.current
    val phase = state?.phase
    when {
        phase == Downloader.Phase.Queued || phase == Downloader.Phase.Downloading -> {
            val percent = (state.progress * 100).toInt().coerceIn(0, 99)
            val desc = if (percent > 0) "${s.cancelDownload}, $percent%" else s.cancelDownload
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (percent > 0) {
                    CircularProgressIndicator(
                        progress = { state.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.size(30.dp),
                        color = palette.accent,
                        strokeWidth = 2.dp,
                    )
                }
                IconAction(Lucide.X, palette, desc, onClick = onCancel)
            }
        }
        phase == Downloader.Phase.Tagging || phase == Downloader.Phase.Importing -> {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = palette.accent,
                    strokeWidth = 2.dp,
                )
            }
        }
        phase == Downloader.Phase.Paused && !owned -> {
            IconAction(Lucide.Play, palette, s.downloadCenter.resumeDownload, tint = palette.accent, onClick = onRetry)
        }
        phase == Downloader.Phase.Failed && !owned -> {
            IconAction(Lucide.RotateCw, palette, s.retry, tint = palette.accent, onClick = onRetry)
        }
        owned || phase == Downloader.Phase.Done -> {
            if (showDoneBadge) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(Lucide.CircleCheck, s.downloaded, tint = palette.accent, modifier = Modifier.size(21.dp))
                }
            }
        }
        else -> {
            IconAction(
                icon = Lucide.Download,
                palette = palette,
                contentDescription = "${s.download} · ${track.title}",
                tint = palette.onBackgroundMuted,
                onClick = onDownload,
            )
        }
    }
}

/** 多选批量下载模式统一顶栏：左「取消 + 已选 N 首」，右「全选 / 取消全选」。 */
@Composable
internal fun BatchSelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    hasSelectable: Boolean,
    palette: Palette,
    onCancel: () -> Unit,
    onToggleSelectAll: () -> Unit,
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    Column(Modifier.fillMaxWidth().background(palette.background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(Lucide.X, palette, s.cancel, onClick = onCancel)
            Text(
                text = dc.selectedCount(selectedCount),
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                style = AppTypography.titleLarge,
                color = palette.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hasSelectable) {
                TextButton(
                    onClick = onToggleSelectAll,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        text = if (allSelected) dc.deselectAll else dc.selectAll,
                        color = palette.accent,
                    )
                }
            }
        }
        Hairline(palette)
    }
}

/** 多选批量下载模式底部拇指操作栏：单手可轻松点按「下载 (N)」。 */
@Composable
internal fun BatchDownloadBottomBar(
    selectedCount: Int,
    palette: Palette,
    onDownload: () -> Unit,
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    val reducedMotion = rememberReducedMotion()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 快速连点由外层弹窗状态防重入，按压仅给主操作轻量缩放反馈。
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.96f else 1f,
        animationSpec = tween(120),
        label = "batchDownloadBarScale",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Hairline(palette)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = dc.selectedCount(selectedCount),
                modifier = Modifier.weight(1f),
                style = AppTypography.bodyLarge,
                color = if (selectedCount > 0) palette.onBackground else palette.onBackgroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Button(
                onClick = onDownload,
                enabled = selectedCount > 0,
                interactionSource = interaction,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .graphicsLayer { scaleX = scale; scaleY = scale },
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.onAccent,
                    disabledContainerColor = palette.divider,
                    disabledContentColor = palette.onBackgroundMuted,
                ),
            ) {
                Icon(Lucide.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (selectedCount > 0) dc.downloadCount(selectedCount) else s.download,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
