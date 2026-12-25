package com.qinly.music.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.playback.Downloader
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.TrackActionsMenu
import com.qinly.music.ui.components.TrackMenuAction
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

@Composable
internal fun SearchDownloadStatus(
    state: Downloader.State?,
    downloaded: Boolean,
    palette: Palette,
    onCancel: () -> Unit,
    onRetry: () -> Unit = {},
) {
    val s = LocalStrings.current
    if (state?.phase == Downloader.Phase.Queued || state?.phase == Downloader.Phase.Downloading) {
        val percent = (state.progress * 100).toInt()
        val description = if (percent > 0) "${s.cancelDownload}, $percent%" else s.cancelDownload
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (percent > 0) {
                CircularProgressIndicator(
                    progress = { state.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.size(34.dp),
                    color = palette.accent,
                    strokeWidth = 2.dp,
                )
            }
            IconAction(Lucide.X, palette, description, onClick = onCancel)
        }
        return
    }
    if (state?.phase == Downloader.Phase.Paused && !downloaded) {
        IconAction(Lucide.Play, palette, s.downloadCenter.resumeDownload, tint = palette.accent, onClick = onRetry)
        return
    }
    if (state?.phase == Downloader.Phase.Failed && !downloaded) {
        IconAction(Lucide.RotateCw, palette, s.retry, onClick = onRetry)
        return
    }
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        when (state?.phase) {
            Downloader.Phase.Failed, Downloader.Phase.Paused -> Unit
            Downloader.Phase.Queued, Downloader.Phase.Downloading, Downloader.Phase.Tagging, Downloader.Phase.Importing ->
                Icon(Lucide.Download, s.downloading, tint = palette.accent, modifier = Modifier.size(24.dp))
            null, Downloader.Phase.Done -> if (downloaded) {
                Icon(Lucide.CircleCheck, s.localOwned, tint = palette.accent, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun SearchTrackMenu(
    title: String,
    state: Downloader.State?,
    downloaded: Boolean,
    downloadedLabel: String = LocalStrings.current.downloaded,
    canDownload: Boolean,
    isCurrent: Boolean,
    isFavorite: Boolean,
    palette: Palette,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onRetryDownload: () -> Unit = onDownload,
    onPlayNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
) {
    val s = LocalStrings.current
    val phase = state?.phase
    val running = phase != null &&
        phase != Downloader.Phase.Done &&
        phase != Downloader.Phase.Failed &&
        phase != Downloader.Phase.Paused
    val cancellable = phase == Downloader.Phase.Queued || phase == Downloader.Phase.Downloading
    val paused = phase == Downloader.Phase.Paused && !downloaded
    val failed = phase == Downloader.Phase.Failed && !downloaded
    val percent = state?.progress?.let { (it * 100).toInt().coerceIn(0, 99) } ?: 0
    // 按同一状态决定图标、文案和回调，避免曲库刷新时把取消或暂停操作标成“已下载”。
    val downloadAction = when {
        cancellable -> TrackMenuAction(
            Lucide.X,
            if (percent > 0) "${s.cancelDownload} · $percent%" else s.cancelDownload,
            onClick = onCancelDownload,
        )
        running -> TrackMenuAction(Lucide.Download, s.downloading, enabled = false) {}
        downloaded -> TrackMenuAction(Lucide.CircleCheck, downloadedLabel, enabled = false, selected = true) {}
        paused -> TrackMenuAction(Lucide.Play, s.downloadCenter.resumeDownload, onClick = onRetryDownload)
        failed -> TrackMenuAction(Lucide.RotateCw, s.retry, onClick = onRetryDownload)
        else -> TrackMenuAction(Lucide.Download, s.download, enabled = canDownload, onClick = onDownload)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        // 显性直达下载入口：进行中显示环形进度+取消，暂停显示继续，失败显示重试，未下载显示下载按钮。
        if (running && !cancellable) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = palette.accent,
                    strokeWidth = 2.dp,
                )
            }
        } else if (running) {
            val desc = if (percent > 0) "${s.cancelDownload}, $percent%" else s.cancelDownload
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (percent > 0) {
                    CircularProgressIndicator(
                        progress = { (state?.progress ?: 0f).coerceIn(0f, 1f) },
                        modifier = Modifier.size(30.dp),
                        color = palette.accent,
                        strokeWidth = 2.dp,
                    )
                }
                IconAction(Lucide.X, palette, desc, onClick = onCancelDownload)
            }
        } else if (paused) {
            IconAction(Lucide.Play, palette, s.downloadCenter.resumeDownload, tint = palette.accent, onClick = onRetryDownload)
        } else if (failed) {
            IconAction(Lucide.RotateCw, palette, s.retry, tint = palette.accent, onClick = onRetryDownload)
        } else if (!downloaded && canDownload) {
            IconAction(
                icon = Lucide.Download,
                palette = palette,
                contentDescription = "${s.download} · $title",
                tint = palette.onBackgroundMuted,
                onClick = onDownload,
            )
        }
        TrackActionsMenu(
            title = title,
            palette = palette,
            isCurrent = isCurrent,
            isFavorite = isFavorite,
            onPlayNext = onPlayNext,
            onToggleFavorite = onToggleFavorite,
            onAddToPlaylist = onAddToPlaylist,
            extra = downloadAction,
            onOpen = onOpen,
        )
    }
}

@Composable
internal fun CenteredHint(text: String, palette: Palette, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, style = AppTypography.bodyLarge, color = palette.onBackgroundMuted, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun CenteredAction(
    message: String,
    action: String,
    palette: Palette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = AppTypography.bodyLarge, color = palette.onBackground, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onClick) { Text(action, color = palette.accent) }
    }
}
