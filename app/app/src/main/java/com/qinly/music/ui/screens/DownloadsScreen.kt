package com.qinly.music.ui.screens

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.i18n.ActionText
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.playback.DownloadTaskRecord
import com.qinly.music.playback.Downloader
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.LocalAudioCatalog
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.LocalDeleteDialog
import com.qinly.music.ui.components.ScrollableList
import com.qinly.music.ui.components.StringListSaver
import com.qinly.music.ui.components.TrackArtwork
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

/**
 * 下载管理页（由「我的」快捷栏、「设置」与系统下载进度通知三处直达）：
 * 按「进行中 / 待重试 / 已完成」分组展示持久下载记录，支持取消、单条重试、全部重试、移除与直达播放。
 */
@Composable
internal fun DownloadsScreen(
    palette: Palette,
    onBack: () -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onFilesDeleted: (Set<String>) -> Unit = {},
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    val actions = ActionText.current
    val context = LocalContext.current
    val catalog = LocalAudioCatalog.current
    val tasks by Downloader.tasks.collectAsState()

    val activeTasks = remember(tasks) { tasks.filter { it.isActive } }
    val pausedTasks = remember(tasks) { tasks.filter { it.phase == Downloader.Phase.Paused } }
    val failedTasks = remember(tasks) { tasks.filter { it.phase == Downloader.Phase.Failed } }
    val doneTasks = remember(tasks) { tasks.filter { it.phase == Downloader.Phase.Done } }
    // 快速连点时只保留一项删除请求，授权返回时按保存的任务和 URI 核对。
    var confirmRemoveSaved by rememberSaveable(stateSaver = StringListSaver) { mutableStateOf(emptyList()) }
    var deleteLocalFileChecked by rememberSaveable { mutableStateOf(false) }
    var pendingFileDeleteSaved by rememberSaveable(stateSaver = StringListSaver) { mutableStateOf(emptyList()) }
    var confirmClearDone by rememberSaveable { mutableStateOf(false) }
    val confirmRemoveTarget = remember(confirmRemoveSaved) { DownloadDeleteFlow.restorePending(confirmRemoveSaved) }
    val pendingFileDelete = remember(pendingFileDeleteSaved) { DownloadDeleteFlow.restorePending(pendingFileDeleteSaved) }
    val deleteBusy = !DownloadDeleteFlow.canStartNewDelete(confirmRemoveTarget, pendingFileDelete, confirmClearDone)

    fun showDeleteHint(hint: DownloadDeleteHint, title: String = "") {
        val message = when (hint) {
            DownloadDeleteHint.RecordRemoved -> "${dc.recordRemoved} · $title"
            DownloadDeleteHint.RecordNotRemoved -> dc.recordNotRemoved
            DownloadDeleteHint.RecordAndFileDeleted -> "${dc.recordAndFileDeleted} · $title"
            DownloadDeleteHint.LocalFileDeletedOnly -> "${dc.localFileDeletedOnly} · $title"
            DownloadDeleteHint.FileDeleteCancelledKept -> dc.fileDeleteCancelledKept
            DownloadDeleteHint.CompletedCleared -> dc.completedCleared
            DownloadDeleteHint.NoCompletedToClear -> dc.noCompletedToClear
            DownloadDeleteHint.None -> return
        }
        val tone = when (hint) {
            DownloadDeleteHint.RecordNotRemoved, DownloadDeleteHint.LocalFileDeletedOnly -> HintTone.Error
            else -> HintTone.Info
        }
        Hints.show(message, tone = tone)
    }

    fun requestRemove(record: DownloadTaskRecord) {
        if (confirmRemoveSaved.isNotEmpty() || pendingFileDeleteSaved.isNotEmpty() || confirmClearDone) return
        deleteLocalFileChecked = false
        confirmRemoveSaved = DownloadDeleteFlow.savePending(DownloadDeleteFlow.toPending(record))
    }

    fun playCompleted(record: DownloadTaskRecord) {
        val local = catalog.tracks.orEmpty()
        val matched = record.targetUri?.let { uri -> local.firstOrNull { it.uri == uri } }
            ?: local.firstOrNull { it.title == record.track.title && it.artist == record.track.artist }
            ?: record.targetUri?.let { uri ->
                record.track.copy(uri = uri, source = TrackSource.Local)
            }
            ?: record.track
        val queue = if (matched in local) local else listOf(matched)
        onPlayTrack(matched, queue)
    }

    ScrollableList(palette) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(Lucide.ChevronLeft, palette, s.back, onClick = onBack)
                Text(
                    text = dc.downloadManager,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = AppTypography.displayMedium,
                    color = palette.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (doneTasks.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            if (DownloadDeleteFlow.canStartNewDelete(confirmRemoveTarget, pendingFileDelete, confirmClearDone)) {
                                confirmClearDone = true
                            }
                        },
                        enabled = !deleteBusy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            dc.clearCompleted,
                            color = if (deleteBusy) palette.onBackgroundMuted else palette.accent,
                        )
                    }
                }
            }
            Hairline(palette)
        }

        if (tasks.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp, vertical = 56.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Lucide.Download, null, tint = palette.onBackgroundMuted, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(dc.noDownloadTasks, style = AppTypography.titleMedium, color = palette.onBackground)
                    Spacer(Modifier.height(6.dp))
                    Text(dc.noDownloadTasksHint, style = AppTypography.bodyMedium, color = palette.onBackgroundMuted)
                }
            }
            return@ScrollableList
        }

        if (activeTasks.isNotEmpty()) {
            item {
                DownloadSectionHeader(
                    title = "${dc.activeSection} · ${activeTasks.size}",
                    palette = palette,
                    actionLabel = if (activeTasks.size > 1) dc.cancelAll else null,
                    onAction = {
                        val cancelled = Downloader.cancelAllActive()
                        if (cancelled > 0) Hints.show("${actions.downloadCancelled} · ${s.songCount(cancelled)}")
                    },
                )
            }
            items(activeTasks, key = { "active:${it.taskId}" }) { rec ->
                DownloadTaskRow(
                    record = rec,
                    palette = palette,
                    onClick = null,
                    onPause = { Downloader.pause(rec.taskId) },
                    onCancel = {
                        if (Downloader.cancel(rec.taskId)) {
                            Hints.show("${actions.downloadCancelled} · ${rec.track.title}")
                        }
                    },
                    onRetry = null,
                    onRemove = null,
                )
                Hairline(palette)
            }
        }

        if (pausedTasks.isNotEmpty()) {
            item {
                DownloadSectionHeader(
                    title = "${dc.pausedSection} · ${pausedTasks.size}",
                    palette = palette,
                    actionLabel = if (pausedTasks.size > 1) dc.resumeAll else null,
                    onAction = { Downloader.resumeAllPaused(context) },
                )
            }
            items(pausedTasks, key = { "paused:${it.taskId}" }) { rec ->
                DownloadTaskRow(
                    record = rec,
                    palette = palette,
                    onClick = { Downloader.resume(context, rec.taskId) },
                    onPause = null,
                    onCancel = null,
                    onRetry = { Downloader.resume(context, rec.taskId) },
                    onRemove = { requestRemove(rec) },
                )
                Hairline(palette)
            }
        }

        if (failedTasks.isNotEmpty()) {
            item {
                DownloadSectionHeader(
                    title = "${dc.failedSection} · ${failedTasks.size}",
                    palette = palette,
                    actionLabel = if (failedTasks.size > 1) dc.retryAll else null,
                    onAction = { Downloader.retryAllFailed(context) },
                )
            }
            items(failedTasks, key = { "failed:${it.taskId}" }) { rec ->
                DownloadTaskRow(
                    record = rec,
                    palette = palette,
                    onClick = { Downloader.retry(context, rec.taskId) },
                    onPause = null,
                    onCancel = null,
                    onRetry = { Downloader.retry(context, rec.taskId) },
                    onRemove = { requestRemove(rec) },
                )
                Hairline(palette)
            }
        }

        if (doneTasks.isNotEmpty()) {
            item {
                DownloadSectionHeader(title = "${dc.completedSection} · ${doneTasks.size}", palette = palette)
            }
            items(doneTasks, key = { "done:${it.taskId}" }) { rec ->
                DownloadTaskRow(
                    record = rec,
                    palette = palette,
                    onClick = { playCompleted(rec) },
                    onPause = null,
                    onCancel = null,
                    onRetry = null,
                    onRemove = { requestRemove(rec) },
                )
                Hairline(palette)
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    confirmRemoveTarget?.let { target ->
        AlertDialog(
            onDismissRequest = {
                confirmRemoveSaved = emptyList()
                deleteLocalFileChecked = false
            },
            containerColor = palette.background,
            titleContentColor = palette.onBackground,
            textContentColor = palette.onBackground,
            title = { Text(dc.removeRecordTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = target.title,
                        style = AppTypography.titleMedium,
                        color = palette.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = dc.removeRecordOnlyHint,
                        style = AppTypography.bodyMedium,
                        color = palette.onBackgroundMuted,
                    )
                    if (target.canDeleteFile) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .toggleable(
                                    value = deleteLocalFileChecked,
                                    role = Role.Checkbox,
                                    onValueChange = { deleteLocalFileChecked = it },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = deleteLocalFileChecked,
                                onCheckedChange = null,
                                colors = CheckboxDefaults.colors(
                                    checkedColor = palette.accent,
                                    uncheckedColor = palette.onBackgroundMuted,
                                    checkmarkColor = palette.onAccent,
                                ),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = dc.alsoDeleteLocalFile,
                                style = AppTypography.bodyMedium,
                                color = palette.onBackground,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (DownloadDeleteFlow.restorePending(confirmRemoveSaved)?.taskId != target.taskId) return@TextButton
                        val removeFile = target.canDeleteFile && deleteLocalFileChecked
                        confirmRemoveSaved = emptyList()
                        deleteLocalFileChecked = false
                        if (removeFile) {
                            if (DownloadDeleteFlow.restorePending(pendingFileDeleteSaved) == null) {
                                pendingFileDeleteSaved = DownloadDeleteFlow.savePending(target)
                            }
                        } else {
                            val removed = Downloader.removeRecord(context, target.taskId)
                            showDeleteHint(DownloadDeleteFlow.resolveRecordOnlyHint(removed), target.title)
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(dc.removeRecord, color = palette.accent)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        confirmRemoveSaved = emptyList()
                        deleteLocalFileChecked = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(s.cancel, color = palette.onBackground)
                }
            },
        )
    }

    pendingFileDelete?.let { pending ->
        val uri = pending.targetUri
        if (uri.isNullOrBlank()) {
            pendingFileDeleteSaved = emptyList()
        } else {
            key(pending.taskId, uri) {
                LocalDeleteDialog(
                    uris = listOf(uri),
                    label = pending.title,
                    palette = palette,
                    skipConfirm = true,
                    onOutcome = { outcome ->
                        val active = DownloadDeleteFlow.restorePending(pendingFileDeleteSaved)
                        if (active?.taskId != pending.taskId || active.targetUri != uri) return@LocalDeleteDialog
                        pendingFileDeleteSaved = emptyList()
                        val post = DownloadDeleteFlow.resolveFileDeletePostAction(
                            outcome = outcome,
                            removeRecord = { Downloader.removeRecord(context, pending.taskId) },
                        )
                        if (post.shouldCleanupRecordAndLibrary) {
                            AppPrefs.unmarkDownloaded(context, pending.taskId)
                            AppPrefs.unmarkDownloadedByUris(context, outcome.deletedUris)
                            catalog.removeUris(outcome.deletedUris)
                            onFilesDeleted(outcome.deletedUris)
                        }
                        showDeleteHint(post.hint, pending.title)
                    },
                ) {}
            }
        }
    }

    if (confirmClearDone) {
        AlertDialog(
            onDismissRequest = { confirmClearDone = false },
            containerColor = palette.background,
            titleContentColor = palette.onBackground,
            textContentColor = palette.onBackground,
            title = { Text(dc.clearCompletedTitle) },
            text = { Text(dc.clearCompletedConfirmBody, color = palette.onBackgroundMuted) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!confirmClearDone || pendingFileDelete != null) return@TextButton
                        confirmClearDone = false
                        val cleared = Downloader.clearDone(context)
                        showDeleteHint(DownloadDeleteFlow.resolveClearDoneHint(cleared))
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(dc.clearCompleted, color = palette.accent)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmClearDone = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(s.cancel, color = palette.onBackground)
                }
            },
        )
    }
}

@Composable
private fun DownloadSectionHeader(
    title: String,
    palette: Palette,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = if (actionLabel != null && onAction != null) 8.dp else 20.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = AppTypography.titleMedium,
            color = palette.onBackgroundMuted,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(actionLabel, color = palette.accent)
            }
        }
    }
}

@Composable
private fun DownloadTaskRow(
    record: DownloadTaskRecord,
    palette: Palette,
    onClick: (() -> Unit)?,
    onPause: (() -> Unit)?,
    onCancel: (() -> Unit)?,
    onRetry: (() -> Unit)?,
    onRemove: (() -> Unit)?,
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    val context = LocalContext.current
    val metaLine = when (record.phase) {
        Downloader.Phase.Queued -> s.downloading
        Downloader.Phase.Downloading -> {
            val pct = (record.progress * 100).toInt().coerceIn(0, 99)
            val bytes = if (record.totalBytes > 0L) {
                "${Formatter.formatShortFileSize(context, record.writtenBytes)} / ${Formatter.formatShortFileSize(context, record.totalBytes)}"
            } else if (record.writtenBytes > 0L) {
                Formatter.formatShortFileSize(context, record.writtenBytes)
            } else null
            listOfNotNull(if (pct > 0) "$pct%" else s.downloading, bytes).joinToString(" · ")
        }
        Downloader.Phase.Paused -> {
            val pct = (record.progress * 100).toInt().coerceIn(0, 99)
            listOfNotNull(
                dc.errorLabel(record.errorCode),
                if (pct > 0) "$pct%" else null,
            ).joinToString(" · ")
        }
        Downloader.Phase.Tagging, Downloader.Phase.Importing -> s.downloading
        Downloader.Phase.Done -> listOfNotNull(
            record.track.artist.takeIf(String::isNotBlank),
            record.container?.label,
            record.actualBitrateKbps?.let { "${it}kbps" },
        ).joinToString(" · ")
        Downloader.Phase.Failed -> dc.errorLabel(record.errorCode)
    }

    val isPaused = record.phase == Downloader.Phase.Paused
    val showPause = onPause != null && (record.phase == Downloader.Phase.Queued || record.phase == Downloader.Phase.Downloading)
    val showCancel = onCancel != null && (record.phase == Downloader.Phase.Queued || record.phase == Downloader.Phase.Downloading)
    val hasTrailingButtons = showPause || showCancel || onRetry != null || onRemove != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            // 无右侧操作按钮（如写标签/入库阶段）时留 20dp 右边距，避开细滚动条不遮挡进度条与文案。
            .padding(start = 16.dp, end = if (hasTrailingButtons) 4.dp else 20.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArtwork(record.track, size = 44)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = record.track.title,
                style = AppTypography.bodyLarge,
                color = palette.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = metaLine,
                style = AppTypography.bodySmall,
                color = if (record.phase == Downloader.Phase.Failed) palette.accent else palette.onBackgroundMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (record.isActive || (isPaused && record.progress > 0f)) {
                Spacer(Modifier.height(2.dp))
                if ((record.phase == Downloader.Phase.Downloading || isPaused) && record.progress > 0f) {
                    LinearProgressIndicator(
                        progress = { record.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = if (isPaused) palette.onBackgroundMuted else palette.accent,
                        trackColor = palette.divider,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.accent,
                        trackColor = palette.divider,
                    )
                }
            }
        }
        if (showPause) {
            IconAction(Lucide.Pause, palette, dc.pauseDownload, onClick = onPause!!)
        }
        if (showCancel) {
            IconAction(Lucide.X, palette, s.cancelDownload, onClick = onCancel!!)
        }
        if (onRetry != null) {
            IconAction(
                icon = if (isPaused) Lucide.Play else Lucide.RotateCw,
                palette = palette,
                contentDescription = if (isPaused) dc.resumeDownload else s.retry,
                onClick = onRetry,
            )
        }
        if (onRemove != null) {
            IconAction(Lucide.Trash2, palette, dc.removeRecord, onClick = onRemove)
        }
    }
}
